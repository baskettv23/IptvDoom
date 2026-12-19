package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.data.settings.AddonDebrid
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.integrations.DebridFile
import com.iptvdoom.app.domain.integrations.DebridService
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.ServiceId
import com.iptvdoom.app.domain.integrations.StreamOption
import com.iptvdoom.app.domain.integrations.StreamTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** Resultado de resolver una opción de stream. */
sealed interface ResolvedStream {
    data class Playable(val url: String, val userAgent: String?, val referrer: String?, val via: String?) : ResolvedStream
    data class OpenExternally(val url: String) : ResolvedStream
}

/**
 * Convierte un StreamOption en algo reproducible:
 *  - URL HTTP → directa (con User-Agent/Referer si el addon los pide).
 *  - Torrent (infoHash) → se envía al primer servicio debrid configurado y se
 *    espera a que esté listo. La app no hace P2P: sin debrid no se reproduce.
 *  - YouTube/web → se abre fuera.
 * Solo usa la interfaz DebridService, así sirve para cualquier debrid futuro.
 */
@Singleton
class StreamResolver @Inject constructor(
    private val debrid: Set<@JvmSuppressWildcards DebridService>,
    private val settings: SettingsRepository,
    private val torrent: com.iptvdoom.app.data.torrent.TorrentStreamer,
) {
    /** Tiempo máximo esperando a que el debrid tenga el torrent listo. */
    private val maxWaitMs = 90_000L

    suspend fun resolve(option: StreamOption, onProgress: (String) -> Unit = {}): ResolvedStream =
        when (val t = option.target) {
            is StreamTarget.Url -> ResolvedStream.Playable(
                url = t.url,
                userAgent = t.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value,
                referrer = t.headers.entries.firstOrNull { it.key.equals("Referer", true) || it.key.equals("Referrer", true) }?.value,
                via = null,
            )
            is StreamTarget.External -> ResolvedStream.OpenExternally(t.url)
            is StreamTarget.Torrent -> resolveTorrent(t, option.filename, onProgress)
        }

    private suspend fun resolveTorrent(t: StreamTarget.Torrent, filename: String?, onProgress: (String) -> Unit): ResolvedStream {
        // Primero el debrid elegido en Ajustes › Streams (TorBox por defecto)
        val mode = settings.current().addonDebrid
        val preferred = when (mode) {
            AddonDebrid.TORBOX -> ServiceId.TORBOX
            AddonDebrid.REAL_DEBRID -> ServiceId.REAL_DEBRID
            AddonDebrid.AUTO, AddonDebrid.BOTH, AddonDebrid.NONE -> null
        }
        val services = if (mode == AddonDebrid.NONE) emptyList()
        else debrid.sortedWith(compareBy({ it.id != preferred }, { it.id.ordinal })).filter { it.isConfigured() }
        if (services.isEmpty()) {
            // Sin debrid: el torrent se descarga y se ve dentro de la app
            val url = try {
                torrent.prepare(t.infoHash, t.trackers, t.fileIdx, filename, onProgress)
            } catch (e: IntegrationException) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Fallos del motor nativo: mensaje entendible en vez del nombre de una clase
                throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.UNKNOWN,
                    "No se pudo iniciar el motor de torrents (${e.javaClass.simpleName})")
            }
            return ResolvedStream.Playable(url, null, null, "Torrent")
        }
        val magnet = buildString {
            append("magnet:?xt=urn:btih:").append(t.infoHash)
            t.trackers.take(10).forEach { append("&tr=").append(URLEncoder.encode(it, "UTF-8")) }
        }
        if (services.size == 1) {
            val s = services.first()
            return ResolvedStream.Playable(resolveWith(s, magnet, t.infoHash, t.fileIdx, filename, onProgress), null, null, s.id.label)
        }
        // Varios debrid (TorBox y Real-Debrid): se piden a la vez y gana el primero
        // que tenga el vídeo listo; así no se espera 90 s a uno que no lo tiene en caché.
        val status = java.util.concurrent.ConcurrentHashMap<ServiceId, String>()
        val (url, winner) = kotlinx.coroutines.coroutineScope {
            val done = kotlinx.coroutines.CompletableDeferred<Pair<String, DebridService>>()
            val errors = java.util.Collections.synchronizedList(mutableListOf<IntegrationException>())
            val jobs = services.map { s ->
                launch {
                    try {
                        val u = resolveWith(s, magnet, t.infoHash, t.fileIdx, filename) { msg ->
                            status[s.id] = msg
                            onProgress(services.mapNotNull { status[it.id] }.joinToString("\n"))
                        }
                        done.complete(u to s)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val ie = e as? IntegrationException ?: IntegrationException(s.id, ErrorKind.UNKNOWN, e.message ?: "error")
                        errors += ie
                        status[s.id] = "${s.id.label}: ✘ ${ie.message ?: "error"}"
                        if (errors.size == services.size) done.completeExceptionally(errors.first())
                    }
                }
            }
            try { done.await() } finally { jobs.forEach { it.cancel() } }
        }
        return ResolvedStream.Playable(url, null, null, winner.id.label)
    }

    private suspend fun resolveWith(
        s: DebridService, magnet: String, hash: String, fileIdx: Int?, filename: String?, onProgress: (String) -> Unit,
    ): String {
        onProgress("Enviando a ${s.id.label}…")
        val id = s.addMagnet(magnet)
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val item = s.list().firstOrNull { it.id == id || it.name.contains(hash, ignoreCase = true) }
            if (item != null && item.ready) {
                val files = s.files(item)
                val file = pickFile(files, fileIdx, filename)
                    ?: throw IntegrationException(s.id, ErrorKind.NOT_FOUND, "No hay archivo de vídeo en el torrent")
                onProgress("Obteniendo enlace…")
                return s.streamUrl(item, file)
            }
            onProgress(if (item != null) "${s.id.label}: ${item.status} ${item.progress}%" else "${s.id.label}: preparando…")
            delay(3000)
        }
        throw IntegrationException(
            s.id, ErrorKind.REJECTED,
            "no estaba en caché y sigue descargándose; revisa la sección Nube en unos minutos",
        )
    }

    /** Elige el archivo: por nombre sugerido, por índice o el vídeo más grande. */
    private fun pickFile(files: List<DebridFile>, fileIdx: Int?, filename: String?): DebridFile? {
        if (files.isEmpty()) return null
        filename?.let { name -> files.firstOrNull { it.name.equals(name, true) || name.endsWith(it.name, true) }?.let { return it } }
        val videos = files.filter { it.isVideo }
        if (fileIdx != null) files.getOrNull(fileIdx)?.takeIf { it.isVideo }?.let { return it }
        return (videos.ifEmpty { files }).maxByOrNull { it.size }
    }
}
