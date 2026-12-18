package com.iptvdoom.app.data.torrent

import android.content.Context
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.ServiceId
import dagger.hilt.android.qualifiers.ApplicationContext
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Torrents dentro de la app (sin Real-Debrid ni TorBox): descarga el vídeo
 * en orden con libtorrent y lo sirve en http://127.0.0.1 para el reproductor
 * de la app, que lo ve mientras baja. Solo hay un torrent activo a la vez y
 * sus archivos se borran al abrir otro o al reiniciar la app.
 */
/** Estado del torrent mientras se prepara (para la barra de progreso). */
data class TorrentProgress(
    val searching: Boolean,
    val peers: Int = 0,
    val seeds: Int = 0,
    val speedKb: Int = 0,
    /** 0..1 del búfer inicial. */
    val buffer: Float = 0f,
    val startedAt: Long = System.currentTimeMillis(),
)

@Singleton
class TorrentStreamer @Inject constructor(@ApplicationContext private val context: Context) {
    private val videoExt = setOf("mkv", "mp4", "avi", "m4v", "mov", "webm", "ts", "wmv", "mpg", "mpeg", "flv")
    private val dir get() = File(context.cacheDir, "torrents").apply { mkdirs() }

    private var session: SessionManager? = null
    private var server: Server? = null
    @Volatile private var current: Active? = null

    private val _progress = kotlinx.coroutines.flow.MutableStateFlow<TorrentProgress?>(null)
    /** Progreso del torrent que se está preparando (null si ninguno). */
    val progress: kotlinx.coroutines.flow.StateFlow<TorrentProgress?> = _progress

    private class Active(val handle: TorrentHandle, val info: TorrentInfo, val fileIndex: Int, val file: File, val size: Long, val name: String)

    @Synchronized
    private fun ensureStarted(): SessionManager {
        session?.let { if (it.isRunning) return it }
        // Restos de una sesión anterior
        dir.listFiles()?.forEach { it.deleteRecursively() }
        val sp = SettingsPack()
            .connectionsLimit(200)
            .activeDownloads(2)
        sp.setEnableDht(true)
        val sm = SessionManager(false)
        sm.start(SessionParams(sp))
        sm.startDht()
        session = sm
        return sm
    }

    private fun ensureServer(): Server {
        server?.let { return it }
        val s = Server()
        s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
        server = s
        return s
    }

    /**
     * Prepara el torrent y devuelve la URL local para reproducir.
     * Espera a tener el principio (y el final, donde suelen estar los índices) del vídeo.
     */
    suspend fun prepare(
        infoHash: String, trackers: List<String>, fileIdx: Int?, filename: String?,
        onProgress: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        _progress.value = TorrentProgress(searching = true, startedAt = started)
        var ok = false
        try {
            prepareInner(infoHash, trackers, fileIdx, filename, onProgress, started).also { ok = true }
        } finally {
            _progress.value = null
            // Cancelado o con error: no dejar el torrent descargando
            if (!ok) stopCurrent()
        }
    }

    private suspend fun prepareInner(
        infoHash: String, trackers: List<String>, fileIdx: Int?, filename: String?,
        onProgress: (String) -> Unit, started: Long,
    ): String {
        val sm = ensureStarted()
        stopCurrent()
        val magnet = buildString {
            append("magnet:?xt=urn:btih:").append(infoHash)
            (trackers + DEFAULT_TRACKERS).distinct().take(25).forEach { append("&tr=").append(URLEncoder.encode(it, "UTF-8")) }
        }
        onProgress("Buscando pares del torrent…")
        val meta = sm.fetchMagnet(magnet, 60, dir)
            ?: throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.NOT_FOUND, "Nadie comparte este torrent ahora mismo. Prueba otro enlace.")
        val ti = TorrentInfo.bdecode(meta)
        val fs = ti.files()
        fun isVideo(i: Int) = fs.fileName(i).substringAfterLast('.', "").lowercase() in videoExt
        val chosen = filename?.let { n -> (0 until fs.numFiles()).firstOrNull { fs.fileName(it).equals(n, true) || n.endsWith(fs.fileName(it), true) } }
            ?: fileIdx?.takeIf { it in 0 until fs.numFiles() && isVideo(it) }
            ?: (0 until fs.numFiles()).filter(::isVideo).maxByOrNull { fs.fileSize(it) }
            ?: throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.NOT_FOUND, "El torrent no tiene ningún vídeo")
        val prio = Array(fs.numFiles()) { if (it == chosen) Priority.TOP_PRIORITY else Priority.IGNORE }
        sm.download(ti, dir, null, prio, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        val th = sm.find(ti.infoHash())
            ?: throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.UNKNOWN, "No se pudo iniciar el torrent")
        th.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        th.resume()
        val size = fs.fileSize(chosen)
        val file = File(fs.filePath(chosen, dir.absolutePath))
        val active = Active(th, ti, chosen, file, size, fs.fileName(chosen))
        current = active

        // Búfer inicial: unos 12 MB del principio y el último trozo del archivo
        val first = ti.mapFile(chosen, 0, 1).piece()
        val last = ti.mapFile(chosen, size - 1, 1).piece()
        val need = ((12L * 1024 * 1024) / ti.pieceLength()).toInt().coerceIn(2, 40)
        val wanted = ((first until (first + need).coerceAtMost(last + 1)) + last).toSet()
        wanted.forEachIndexed { i, p -> th.setPieceDeadline(p, 1000 + i * 200) }
        val deadline = System.currentTimeMillis() + 180_000
        while (true) {
            val have = wanted.count { th.havePiece(it) }
            if (have == wanted.size) break
            val st = th.status()
            _progress.value = TorrentProgress(false, st.numPeers(), st.numSeeds(), st.downloadRate() / 1024, have.toFloat() / wanted.size, started)
            onProgress("Torrent: ${st.numPeers()} pares · ${st.downloadRate() / 1024} KB/s · búfer ${have * 100 / wanted.size}%")
            if (System.currentTimeMillis() > deadline) {
                stopCurrent()
                throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.NETWORK, "El torrent va demasiado lento (pocos pares). Prueba otro enlace.")
            }
            delay(700)
        }
        _progress.value = TorrentProgress(false, buffer = 1f, startedAt = started)
        val port = ensureServer().listeningPort
        return "http://127.0.0.1:$port/stream/${infoHash.lowercase()}/${URLEncoder.encode(active.name, "UTF-8")}"
    }

    /** Detiene y borra el torrent activo. */
    fun stopCurrent() {
        val a = current ?: return
        current = null
        runCatching { session?.remove(a.handle, org.libtorrent4j.SessionHandle.DELETE_FILES) }
    }

    /** Bloquea hasta tener la pieza de [pos] (y adelanta las siguientes). */
    private fun waitFor(a: Active, pos: Long): Boolean {
        val piece = a.info.mapFile(a.fileIndex, pos, 1).piece()
        if (a.handle.havePiece(piece)) {
            // Lectura adelantada: pedir con prisa lo que viene
            for (k in 1..8) if (piece + k < a.info.numPieces()) a.handle.setPieceDeadline(piece + k, 1500 + k * 300)
            return true
        }
        for (k in 0..8) if (piece + k < a.info.numPieces()) a.handle.setPieceDeadline(piece + k, 300 + k * 300)
        val until = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < until) {
            if (current !== a) return false
            if (a.handle.havePiece(piece)) return true
            Thread.sleep(80)
        }
        return false
    }

    /** Lee el archivo según va llegando del torrent. */
    private inner class TorrentStream(private val a: Active, private var pos: Long, private val end: Long) : InputStream() {
        private var raf: RandomAccessFile? = null
        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos > end) return -1
            if (!waitFor(a, pos)) return -1
            val f = raf ?: run {
                var tries = 0
                while (!a.file.exists() && tries++ < 50) Thread.sleep(100)
                RandomAccessFile(a.file, "r").also { raf = it }
            }
            // No leer más allá de la pieza disponible
            val pieceLen = a.info.pieceLength().toLong()
            val req = a.info.mapFile(a.fileIndex, pos, 1)
            val leftInPiece = pieceLen - req.start()
            val n = minOf(len.toLong(), leftInPiece, end - pos + 1).toInt()
            f.seek(pos)
            val r = f.read(b, off, n)
            if (r > 0) pos += r
            return r
        }

        override fun close() { runCatching { raf?.close() } }
    }

    private inner class Server : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
            val a = current ?: return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "text/plain", "sin torrent")
            val mime = when (a.name.substringAfterLast('.').lowercase()) {
                "mp4", "m4v" -> "video/mp4"; "webm" -> "video/webm"; "ts" -> "video/mp2t"; "avi" -> "video/x-msvideo"
                else -> "video/x-matroska"
            }
            val range = session.headers["range"]
            var start = 0L
            var end = a.size - 1
            if (range != null && range.startsWith("bytes=")) {
                val r = range.removePrefix("bytes=").substringBefore(',')
                start = r.substringBefore('-').toLongOrNull() ?: 0L
                end = r.substringAfter('-').toLongOrNull()?.coerceAtMost(a.size - 1) ?: (a.size - 1)
            }
            if (start >= a.size) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                    .apply { addHeader("Content-Range", "bytes */${a.size}") }
            }
            val len = end - start + 1
            val status = if (range != null) NanoHTTPD.Response.Status.PARTIAL_CONTENT else NanoHTTPD.Response.Status.OK
            return NanoHTTPD.newFixedLengthResponse(status, mime, TorrentStream(a, start, end), len).apply {
                addHeader("Accept-Ranges", "bytes")
                if (range != null) addHeader("Content-Range", "bytes $start-$end/${a.size}")
            }
        }
    }

    companion object {
        /** Trackers públicos para encontrar pares más rápido. */
        private val DEFAULT_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://open.demonii.com:1337/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://explodie.org:6969/announce",
            "udp://tracker.tiny-vps.com:6969/announce",
        )
    }
}
