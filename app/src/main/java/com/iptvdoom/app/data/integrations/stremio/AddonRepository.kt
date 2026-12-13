package com.iptvdoom.app.data.integrations.stremio

import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.AddonEntity
import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.ContentSourceProvider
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


/**
 * Gestión de addons (instalar, ordenar, activar) y consultas agregadas a
 * todas las fuentes activas: catálogos, búsqueda, ficha y streams.
 * Un addon que falla o tarda no bloquea a los demás.
 */
@Singleton
class AddonRepository @Inject constructor(
    db: AppDatabase,
    private val client: StremioClient,
) : ContentSourceProvider {
    private val dao = db.addonDao()

    override val priority = 1
    override suspend fun sources(): List<ContentSource> = activeSources()

    /** Addons sugeridos: solo metadatos oficiales (sin contenido). */
    val suggested = listOf(
        "Cinemeta (catálogo y fichas oficiales de Stremio)" to "https://v3-cinemeta.strem.io/manifest.json",
    )

    val installed: Flow<List<InstalledAddon>> = dao.observeAll().map { list -> list.map(::wrap) }

    private fun wrap(e: AddonEntity): InstalledAddon {
        val manifest = runCatching { AddonManifest.parse(e.manifestJson) }.getOrNull()
        // El nombre guardado (p. ej. "Comet · RD") sustituye al del manifiesto
        return InstalledAddon(e, manifest, manifest?.let { StremioAddonSource(e.transportUrl, it.copy(name = e.name), client) })
    }

    /** Fuentes activas, en el orden elegido por el usuario. */
    suspend fun activeSources(): List<ContentSource> =
        dao.getAll().filter { it.enabled }.mapNotNull { wrap(it).source }

    /** @param displayName nombre a mostrar (p. ej. "Torrentio · TB" cuando hay varias instancias). */
    suspend fun install(input: String, displayName: String? = null): AddonManifest {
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
                transportUrl = base, name = displayName ?: manifest.name, manifestJson = manifest.raw,
                enabled = existing?.enabled ?: true,
                position = existing?.position ?: (dao.maxPosition() + 1),
                installedAt = existing?.installedAt ?: System.currentTimeMillis(),
            )
        )
        return manifest
    }

    suspend fun remove(url: String) = dao.delete(url)

    suspend fun installedNow(): List<AddonEntity> = dao.getAll()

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
                .onSuccess { m -> dao.upsert(a.copy(manifestJson = m.raw)) }
                .onFailure { errors += "${a.name}: ${it.toUserMessage()}" }
        }
        return errors
    }
}
