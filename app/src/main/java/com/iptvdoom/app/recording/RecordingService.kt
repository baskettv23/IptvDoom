package com.iptvdoom.app.recording

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.iptvdoom.app.IptvDoomApp
import com.iptvdoom.app.R
import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.RecordingEntity
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.util.AppException
import com.iptvdoom.app.util.HttpStatusException
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Estado de la grabación en curso, compartido con la interfaz. */
@Singleton
class RecordingManager @Inject constructor(@ApplicationContext private val context: Context) {
    private val _activeUrl = MutableStateFlow<String?>(null)
    val activeUrl: StateFlow<String?> = _activeUrl.asStateFlow()

    internal fun setActive(url: String?) { _activeUrl.value = url }

    fun start(url: String, title: String, userAgent: String?, referrer: String?) {
        val i = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
            putExtra(RecordingService.EXTRA_URL, url)
            putExtra(RecordingService.EXTRA_TITLE, title)
            putExtra(RecordingService.EXTRA_UA, userAgent)
            putExtra(RecordingService.EXTRA_REF, referrer)
        }
        ContextCompat.startForegroundService(context, i)
    }

    fun stop() {
        context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
    }

    fun recordingsDir(): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "IptvDoom")
            .apply { mkdirs() }
}

/**
 * Graba un directo a archivo. Soporta:
 *  - Flujos directos (MPEG-TS/progresivos): copia de bytes.
 *  - HLS sin cifrar: descarga los segmentos nuevos en bucle y los concatena.
 * Los HLS cifrados (DRM/AES) no se graban: es una limitación intencionada.
 */
@AndroidEntryPoint
class RecordingService : LifecycleService() {

    @Inject lateinit var okHttp: OkHttpClient
    @Inject lateinit var db: AppDatabase
    @Inject lateinit var manager: RecordingManager
    @Inject lateinit var settings: SettingsRepository

    private var job: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                job?.cancel()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Grabación"
                val ua = intent.getStringExtra(EXTRA_UA)
                val ref = intent.getStringExtra(EXTRA_REF)
                startForegroundCompat(title)
                if (job?.isActive == true) job?.cancel() // una grabación a la vez
                job = lifecycleScope.launch { record(url, title, ua, ref) }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat(title: String) {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, IptvDoomApp.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Grabando: $title")
            .setContentText("Toca Detener para finalizar")
            .setOngoing(true)
            .addAction(0, "Detener", stop)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
    }

    private suspend fun record(url: String, title: String, ua: String?, ref: String?) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val safe = title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifBlank { "grabacion" }.take(60)
        val isHls = url.lowercase().substringBefore('?').endsWith(".m3u8")
        val file = File(manager.recordingsDir(), "${safe}_$stamp.ts")
        val dao = db.recordingDao()
        var rec = RecordingEntity(
            channelName = title, filePath = file.absolutePath,
            startedAt = System.currentTimeMillis(), status = "RECORDING"
        )
        rec = rec.copy(id = dao.insert(rec))
        manager.setActive(url)
        val agent = ua ?: settings.current().userAgent

        var error: String? = null
        try {
            withContext(Dispatchers.IO) {
                FileOutputStream(file).use { out ->
                    if (isHls) recordHls(url, agent, ref, out) { size ->
                        dao.update(rec.copy(sizeBytes = size))
                    } else recordDirect(url, agent, ref, out) { size ->
                        dao.update(rec.copy(sizeBytes = size))
                    }
                }
            }
        } catch (e: CancellationException) {
            // Detenida por el usuario: no es error
        } catch (e: Exception) {
            error = e.toUserMessage()
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) {
                dao.update(
                    rec.copy(
                        endedAt = System.currentTimeMillis(), sizeBytes = file.length(),
                        status = if (error == null) "DONE" else "FAILED", error = error,
                    )
                )
                manager.setActive(null)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun request(url: String, ua: String, ref: String?) = Request.Builder().url(url)
        .header("User-Agent", ua)
        .apply { if (!ref.isNullOrBlank()) header("Referer", ref) }
        .build()

    /** Copia el flujo tal cual (MPEG-TS u otro progresivo). */
    private suspend fun recordDirect(
        url: String, ua: String, ref: String?, out: OutputStream, onSize: suspend (Long) -> Unit,
    ) {
        okHttp.newCall(request(url, ua, ref)).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpStatusException(resp.code, url)
            val body = resp.body ?: throw AppException("Respuesta vacía")
            val input = body.byteStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            var lastReport = 0L
            val ctx = kotlin.coroutines.coroutineContext
            while (ctx.isActive) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                total += n
                if (total - lastReport > 5 * 1024 * 1024) { lastReport = total; onSize(total) }
            }
        }
    }

    /** Descarga en bucle los segmentos nuevos de una lista HLS. */
    private suspend fun recordHls(
        url: String, ua: String, ref: String?, out: OutputStream, onSize: suspend (Long) -> Unit,
    ) {
        var mediaUrl = url
        var text = fetchText(mediaUrl, ua, ref)
        if (text.contains("#EXT-X-STREAM-INF")) {
            // Lista maestra: elegir la variante de mayor ancho de banda
            mediaUrl = pickBestVariant(mediaUrl, text)
            text = fetchText(mediaUrl, ua, ref)
        }
        val seen = HashSet<String>()
        var initWritten = false
        var total = 0L
        val ctx = kotlin.coroutines.coroutineContext
        while (ctx.isActive) {
            if (Regex("#EXT-X-KEY:.*METHOD=(?!NONE)").containsMatchIn(text)) {
                throw AppException("Este canal está cifrado y no se puede grabar.")
            }
            val target = Regex("#EXT-X-TARGETDURATION:(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 6
            val lines = text.lines()
            // Segmento de inicialización (fMP4)
            if (!initWritten) {
                lines.firstOrNull { it.startsWith("#EXT-X-MAP:") }?.let { map ->
                    Regex("URI=\"([^\"]+)\"").find(map)?.groupValues?.get(1)?.let { uri ->
                        total += download(resolve(mediaUrl, uri), ua, ref, out)
                    }
                }
                initWritten = true
            }
            for (line in lines) {
                if (!ctx.isActive) break
                val l = line.trim()
                if (l.isEmpty() || l.startsWith("#")) continue
                val segUrl = resolve(mediaUrl, l)
                if (seen.add(segUrl)) {
                    total += download(segUrl, ua, ref, out)
                    onSize(total)
                }
            }
            if (text.contains("#EXT-X-ENDLIST")) break
            // Evitar que el conjunto crezca sin límite en grabaciones largas
            if (seen.size > 5000) seen.clear()
            delay((target * 1000 / 2).coerceAtLeast(1000))
            text = fetchText(mediaUrl, ua, ref)
        }
    }

    private fun fetchText(url: String, ua: String, ref: String?): String =
        okHttp.newCall(request(url, ua, ref)).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpStatusException(resp.code, url)
            resp.body?.string().orEmpty()
        }

    private fun download(url: String, ua: String, ref: String?, out: OutputStream): Long =
        okHttp.newCall(request(url, ua, ref)).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpStatusException(resp.code, url)
            resp.body?.byteStream()?.copyTo(out) ?: 0L
        }

    private fun pickBestVariant(base: String, master: String): String {
        val lines = master.lines()
        var best: String? = null
        var bestBw = -1L
        lines.forEachIndexed { i, line ->
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val bw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0
                val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (uri != null && bw > bestBw) { bestBw = bw; best = uri.trim() }
            }
        }
        return resolve(base, best ?: throw AppException("Lista HLS sin variantes"))
    }

    private fun resolve(base: String, ref: String): String =
        if (ref.startsWith("http://") || ref.startsWith("https://")) ref else URI(base).resolve(ref).toString()

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_UA = "ua"
        const val EXTRA_REF = "ref"
        private const val NOTIFICATION_ID = 42
    }
}
