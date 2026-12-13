package com.iptvdoom.app.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.iptvdoom.app.BuildConfig
import com.iptvdoom.app.util.AppException
import com.iptvdoom.app.util.HttpStatusException
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Versión publicada en GitHub Releases. */
data class ReleaseInfo(
    val tag: String,
    val versionCode: Int,
    val name: String,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val current: String) : UpdateState
    data class Available(val release: ReleaseInfo) : UpdateState
    data class Downloading(val release: ReleaseInfo, val progress: Float) : UpdateState
    /** Hay que permitir "instalar apps desconocidas" para IptvDoom. */
    data class NeedsPermission(val release: ReleaseInfo, val file: File) : UpdateState
    data class ReadyToInstall(val release: ReleaseInfo, val file: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Actualizador integrado. Consulta la última release del repositorio en
 * GitHub (BuildConfig.UPDATE_REPO), compara su número con versionCode,
 * descarga el APK y abre el instalador del sistema.
 * Para que Android acepte la actualización, la release debe estar firmada
 * con la misma clave que la app instalada.
 */
@Singleton
class AppUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: OkHttpClient,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val currentVersion: String get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    fun reset() { _state.value = UpdateState.Idle }

    /** @param silent si es true (comprobación al iniciar) no muestra errores ni "al día". */
    suspend fun check(silent: Boolean = false) {
        if (_state.value is UpdateState.Downloading) return
        if (!silent) _state.value = UpdateState.Checking
        try {
            val release = fetchLatest()
            _state.value = when {
                release.versionCode > BuildConfig.VERSION_CODE -> UpdateState.Available(release)
                silent -> UpdateState.Idle
                else -> UpdateState.UpToDate(currentVersion)
            }
        } catch (e: Exception) {
            _state.value = if (silent) UpdateState.Idle else UpdateState.Failed(message(e))
        }
    }

    private suspend fun fetchLatest(): ReleaseInfo = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 404) throw AppException("Todavía no hay versiones publicadas.")
            if (resp.code == 403 || resp.code == 429) throw AppException("GitHub limitó las consultas. Prueba en un rato.")
            if (!resp.isSuccessful) throw HttpStatusException(resp.code, "GitHub")
            val j = JSONObject(resp.body?.string().orEmpty())
            val tag = j.optString("tag_name")
            val assets = j.optJSONArray("assets")
            var apk: JSONObject? = null
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) { apk = a; break }
            }
            val asset = apk ?: throw AppException("La versión $tag no incluye un APK.")
            ReleaseInfo(
                tag = tag,
                // Etiquetas v1.0.N: N es el versionCode (número de compilación)
                versionCode = Regex("""(\d+)\s*$""").find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                name = j.optString("name").ifBlank { tag },
                notes = j.optString("body").take(1500),
                apkUrl = asset.optString("browser_download_url"),
                sizeBytes = asset.optLong("size"),
            )
        }
    }

    /** Descarga el APK mostrando progreso y deja listo el instalador. */
    suspend fun download(release: ReleaseInfo) {
        _state.value = UpdateState.Downloading(release, 0f)
        try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() } // limpiar descargas anteriores
            val file = File(dir, "IptvDoom-${release.tag}.apk")
            withContext(Dispatchers.IO) {
                client.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw HttpStatusException(resp.code, release.apkUrl)
                    val body = resp.body ?: throw AppException("Descarga vacía")
                    val total = body.contentLength().takeIf { it > 0 } ?: release.sizeBytes
                    body.byteStream().use { input ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastEmit = 0L
                            while (true) {
                                ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0 && done - lastEmit > 256 * 1024) {
                                    lastEmit = done
                                    _state.value = UpdateState.Downloading(release, done.toFloat() / total)
                                }
                            }
                        }
                    }
                }
            }
            _state.value = if (canInstall()) UpdateState.ReadyToInstall(release, file)
            else UpdateState.NeedsPermission(release, file)
        } catch (e: Exception) {
            _state.value = UpdateState.Failed(message(e))
        }
    }

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Abre el ajuste "Instalar apps desconocidas" para IptvDoom. */
    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Intent del instalador del sistema para el APK descargado. */
    fun installIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Tras volver del ajuste de permisos, pasar a "listo para instalar". */
    fun permissionGranted() {
        val s = _state.value
        if (s is UpdateState.NeedsPermission && canInstall()) _state.value = UpdateState.ReadyToInstall(s.release, s.file)
    }

    private fun message(e: Exception) = e.toUserMessage()
}
