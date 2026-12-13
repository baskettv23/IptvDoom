package com.iptvdoom.app.data.integrations.stremio

import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.AddonEntity
import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.MetaDetail
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.domain.integrations.ServiceId
import com.iptvdoom.app.domain.integrations.StreamOption
import com.iptvdoom.app.util.toUserMessage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Addon instalado con su manifiesto interpretado. */
data class InstalledAddon(val entity: AddonEntity, val manifest: AddonManifest?, val source: StremioAddonSource?)

/** Resultados de streams de varios addons, con los fallos por addon. */
data class StreamResults(val streams: List<StreamOption>, val errors: List<String>)

/**
 * Gestión de addons (instalar, ordenar, activar) y consultas agregadas a
 * todas las fuentes activas: catálogos, búsqueda, ficha y streams.
 * Un addon que falla o tarda no bloquea a los demás.
 */
@Singleton
class AddonRepository @Inject constructor(
    db: AppDatabase,
    private val client: StremioClient,
) {
    private val dao = db.addonDao()
    private val perAddonTimeoutMs = 20_000L

    /** Addons sugeridos: solo metadatos oficiales (sin contenido). */
    val suggested = listOf(
        "Cinemeta (catálogo y fichas oficiales de Stremio)" to "https://v3-cinemeta.strem.io/manifest.json",
    )

    val installed: Flow<List<InstalledAddon>> = dao.observeAll().map { list -> list.map(::wrap) }

    private fun wrap(e: AddonEntity): InstalledAddon {
        val manifest = runCatching { AddonManifest.parse(e.manifestJson) }.getOrNull()
        return InstalledAddon(e, manifest, manifest?.let { StremioAddonSource(e.transportUrl, it, client) })
    }

    /** Fuentes activas, en el orden elegido por el usuario. */
    suspend fun activeSources(): List<ContentSource> =
        dao.getAll().filter { it.enabled }.mapNotNull { wrap(it).source }

    suspend fun install(input: String): AddonManifest {
        val base = client.baseUrl(input)
        val manifest = client.fetchManifest(base)
        if (manifest.configurationRequired) {
            throw IntegrationException(
                ServiceId.STREMIO_ADDON, ErrorKind.REJECTED,
                "${manifest.name} necesita configurarse primero en su página /configure; pega la URL que te dé al terminar",
            )
        }
        val existing = dao.getAll().firstOrNull { it.transportUrl == base }
        dao.upsert(
            AddonEntity(
                transportUrl = base, name = manifest.name, manifestJson = manifest.raw,
                enabled = existing?.enabled ?: true,
                position = existing?.position ?: (dao.maxPosition() + 1),
                installedAt = existing?.installedAt ?: System.currentTimeMillis(),
            )
        )
        return manifest
    }

    suspend fun remove(url: String) = dao.delete(url)

    suspend fun setEnabled(e: AddonEntity, enabled: Boolean) = dao.upsert(e.copy(enabled = enabled))

    /** Mueve un addon arriba (-1) o abajo (+1): el orden decide la prioridad. */
    suspend fun move(e: AddonEntity, delta: Int) {
        val list = dao.getAll().toMutableList()
        val i = list.indexOfFirst { it.transportUrl == e.transportUrl }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        val item = list.removeAt(i)
        list.add(j, item)
        list.forEachIndexed { pos, a -> dao.upsert(a.copy(position = pos)) }
    }

    /** Vuelve a descargar los manifiestos (cambian al actualizar el addon). */
    suspend fun refreshManifests(): List<String> {
        val errors = ArrayList<String>()
        dao.getAll().forEach { a ->
            runCatching { client.fetchManifest(a.transportUrl) }
                .onSuccess { m -> dao.upsert(a.copy(name = m.name, manifestJson = m.raw)) }
                .onFailure { errors += "${a.name}: ${it.toUserMessage()}" }
        }
        return errors
    }

    // ------------------------------------------------------------------
    // Consultas agregadas
    // ------------------------------------------------------------------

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
    suspend fun streams(type: String, id: String): StreamResults = coroutineScope {
        val sources = activeSources().filter { it.supportsStreams(type, id) }
        val results = sources.map { s ->
            async {
                val r = withTimeoutOrNull(perAddonTimeoutMs) { runCatching { s.streams(type, id) } }
                when {
                    r == null -> emptyList<StreamOption>() to "${s.name}: tardó demasiado"
                    r.isFailure -> emptyList<StreamOption>() to r.exceptionOrNull()!!.toUserMessage()
                    else -> r.getOrThrow() to null
                }
            }
        }.awaitAll()
        StreamResults(results.flatMap { it.first }, results.mapNotNull { it.second }) .let { res ->
            if (sources.isEmpty()) res.copy(errors = listOf("Ningún addon activo ofrece streams para este contenido"))
            else res
        }
    }
}
