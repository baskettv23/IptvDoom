package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.ContentSourceProvider
import com.iptvdoom.app.domain.integrations.MetaDetail
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.domain.integrations.StreamOption
import com.iptvdoom.app.util.toUserMessage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Resultados de streams de varias fuentes, con los fallos por fuente. */
data class StreamResults(
    val streams: List<StreamOption>,
    val errors: List<String>,
    /** Fuentes que aún no han respondido (en la búsqueda progresiva). */
    val pending: Int = 0,
)

/**
 * Consultas agregadas sobre todas las fuentes registradas (TMDb, addons…):
 * catálogos, búsqueda, ficha y streams. Una fuente que falla o tarda no
 * bloquea a las demás.
 */
@Singleton
class ContentHub @Inject constructor(
    private val providers: Set<@JvmSuppressWildcards ContentSourceProvider>,
) {
    private val perAddonTimeoutMs = 20_000L

    suspend fun activeSources(): List<ContentSource> =
        providers.sortedBy { it.priority }.flatMap { runCatching { it.sources() }.getOrDefault(emptyList()) }

    suspend fun catalogs(): List<Pair<ContentSource, CatalogRef>> =
        activeSources().flatMap { s -> s.catalogs().map { s to it } }

    /** Busca en todos los catálogos con "search", en paralelo. */
    suspend fun search(query: String): List<Pair<CatalogRef, List<MetaPreview>>> = coroutineScope {
        catalogs().filter { it.second.searchable }.map { (s, ref) ->
            async {
                val r = withTimeoutOrNull(perAddonTimeoutMs) { runCatching { s.catalog(ref, search = query) }.getOrNull() }
                ref to r.orEmpty()
            }
        }.awaitAll().filter { it.second.isNotEmpty() }
    }

    /** Primera ficha disponible entre los addons que atienden ese id. */
    suspend fun meta(type: String, id: String): MetaDetail? {
        var lastError: Throwable? = null
        for (s in activeSources().filter { it.supportsMeta(type, id) }) {
            val r = withTimeoutOrNull(perAddonTimeoutMs) { runCatching { s.meta(type, id) } }
            r?.getOrNull()?.let { return it }
            lastError = r?.exceptionOrNull() ?: lastError
        }
        lastError?.let { throw it }
        return null
    }

    /** Streams de todos los addons compatibles, en paralelo. */
    suspend fun streams(
        type: String, id: String, only: ((ContentSource) -> Boolean)? = null,
    ): StreamResults = coroutineScope {
        val sources = activeSources().filter { it.supportsStreams(type, id) && (only == null || only(it)) }
        val results = sources.map { s ->
            async(Dispatchers.IO) {
                val r = withTimeoutOrNull(perAddonTimeoutMs) { runCatching { s.streams(type, id) } }
                when {
                    r == null -> emptyList<StreamOption>() to "${s.name}: tardó demasiado"
                    r.isFailure -> emptyList<StreamOption>() to r.exceptionOrNull()!!.toUserMessage()
                    else -> r.getOrThrow() to null
                }
            }
        }.awaitAll()
        StreamResults(results.flatMap { it.first }, results.mapNotNull { it.second }) .let { res ->
            if (sources.isEmpty() && only != null) res.copy(errors = listOf("No tienes Torrentio ni Comet activos. Configúralos en Addons › Configurar Torrentio / Configurar Comet."))
            else if (sources.isEmpty()) res.copy(errors = listOf("Ningún addon ni plugin activo ofrece streams para este contenido. TMDb solo aporta catálogos y fichas: instala un addon (Addons) o un plugin de Nuvio (Plugins Nuvio)."))
            else res
        }
    }

    /**
     * Igual que [streams] pero va entregando resultados según responde cada
     * fuente: los enlaces rápidos se ven enseguida y una fuente lenta no
     * congela la pantalla. Todo el trabajo (red y JSON) va fuera del hilo principal.
     */
    fun streamsProgressive(type: String, id: String): Flow<StreamResults> = channelFlow {
        val sources = activeSources().filter { it.supportsStreams(type, id) }
        if (sources.isEmpty()) {
            send(StreamResults(emptyList(), listOf("Ningún addon ni plugin activo ofrece streams para este contenido. TMDb solo aporta catálogos y fichas: instala un addon (Addons) o un plugin de Nuvio (Plugins Nuvio).")))
            return@channelFlow
        }
        val lock = Mutex()
        val all = ArrayList<StreamOption>()
        val errors = ArrayList<String>()
        var pending = sources.size
        send(StreamResults(emptyList(), emptyList(), pending))
        sources.forEach { s ->
            launch(Dispatchers.IO) {
                val r = withTimeoutOrNull(perAddonTimeoutMs) { runCatching { s.streams(type, id) } }
                val snapshot = lock.withLock {
                    when {
                        r == null -> errors += "${s.name}: tardó demasiado"
                        r.isFailure -> errors += r.exceptionOrNull()!!.toUserMessage()
                        else -> all += r.getOrThrow()
                    }
                    pending--
                    StreamResults(all.toList(), errors.toList(), pending)
                }
                send(snapshot)
            }
        }
    }
}
