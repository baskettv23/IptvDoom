package com.iptvdoom.app.data.integrations.nuvio

import android.content.Context
import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.NuvioPluginEntity
import com.iptvdoom.app.data.db.entity.NuvioRepoEntity
import com.iptvdoom.app.data.integrations.IntegrationHttp
import com.iptvdoom.app.data.integrations.httpErrorKind
import com.iptvdoom.app.data.integrations.tmdb.TmdbProvider
import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.ContentSourceProvider
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.MetaDetail
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.domain.integrations.ServiceId
import com.iptvdoom.app.domain.integrations.StreamOption
import com.iptvdoom.app.domain.integrations.StreamTarget
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Área de plugins de Nuvio: repositorios (manifest.json con la lista de
 * plugins), descarga del código JS de cada plugin y su exposición como
 * fuentes de streams. Los plugins reciben el id de TMDb, así que hace falta
 * la clave de TMDb para traducir los ids IMDb ("tt…") de las fichas.
 */
@Singleton
class NuvioRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    db: AppDatabase,
    private val http: IntegrationHttp,
    private val runtime: NuvioRuntime,
    private val tmdb: TmdbProvider,
) : ContentSourceProvider {

    private val dao = db.nuvioDao()
    private val dir = File(context.filesDir, "nuvio").apply { mkdirs() }
    private val svc = ServiceId.NUVIO_PLUGIN

    override val priority = 2
    val repos = dao.observeRepos()
    val plugins = dao.observePlugins()

    override suspend fun sources(): List<ContentSource> =
        dao.enabledPlugins().map { NuvioPluginSource(it, this) }

    private suspend fun getText(url: String): String {
        val resp = http.execute(svc, Request.Builder().url(url).build())
        if (!resp.ok) throw IntegrationException(svc, httpErrorKind(resp.code), "HTTP ${resp.code} en $url")
        return resp.body
    }

    /** Añade (o actualiza) un repositorio y descarga todos sus plugins. */
    suspend fun addRepo(input: String): String {
        val url = input.trim().let { if (it.endsWith(".json")) it else it.trimEnd('/') + "/manifest.json" }
        if (!url.startsWith("http")) throw IntegrationException(svc, ErrorKind.REJECTED, "La URL debe empezar por https://")
        val text = getText(url)
        val json = runCatching { JSONObject(text) }.getOrNull()
        val list: JSONArray = when {
            json == null -> runCatching { JSONArray(text) }.getOrNull()
            else -> json.optJSONArray("scrapers") ?: json.optJSONArray("providers") ?: json.optJSONArray("plugins")
        } ?: throw IntegrationException(svc, ErrorKind.REJECTED, "El manifiesto no contiene una lista de plugins")
        val repoName = json?.optString("name")?.takeIf { it.isNotBlank() } ?: URI(url).host ?: "Repositorio"

        val previous = dao.pluginsOf(url).associateBy { it.pluginId }
        var ok = 0
        val errors = ArrayList<String>()
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val id = p.optString("id").ifBlank { p.optString("name") }
            val filename = p.optString("filename").ifBlank { p.optString("file") }
            if (id.isBlank() || filename.isBlank()) continue
            // Plugins marcados solo para otras plataformas (p. ej. iOS) se respetan
            val platforms = p.optJSONArray("disabledPlatforms")
            if (platforms != null && (0 until platforms.length()).any { platforms.optString(it).equals("android", true) }) continue
            try {
                val codeUrl = URI(url).resolve(filename).toString()
                val code = getText(codeUrl)
                val key = "$url#$id"
                val file = File(dir, sha1(key) + ".js").apply { writeText(code) }
                runtime.forget(key)
                val types = p.optJSONArray("supportedTypes")?.let { a -> (0 until a.length()).joinToString(",") { a.optString(it) } }
                    ?: "movie,tv"
                dao.upsertPlugin(
                    NuvioPluginEntity(
                        key = key, repoUrl = url, pluginId = id,
                        name = p.optString("name").ifBlank { id },
                        version = p.optString("version"),
                        description = p.optString("description").takeIf { it.isNotBlank() },
                        logo = p.optString("logo").takeIf { it.startsWith("http") },
                        types = types,
                        codePath = file.absolutePath,
                        // Conserva la elección del usuario; si es nuevo, el valor del manifiesto
                        enabled = previous[id]?.enabled ?: p.optBoolean("enabled", true),
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                ok++
            } catch (e: Exception) {
                errors += "${p.optString("name").ifBlank { id }}: ${e.toUserMessage()}"
            }
        }
        dao.upsertRepo(NuvioRepoEntity(url, repoName, System.currentTimeMillis()))
        return "$repoName: $ok plugins" + if (errors.isEmpty()) "" else " · ${errors.size} con error (${errors.first()})"
    }

    suspend fun refreshAll(): List<String> = dao.repos().map { r ->
        runCatching { addRepo(r.url) }.getOrElse { "${r.name}: ${it.toUserMessage()}" }
    }

    suspend fun removeRepo(url: String) {
        dao.pluginsOf(url).forEach { p -> runtime.forget(p.key); File(p.codePath).delete() }
        dao.deletePluginsOf(url)
        dao.deleteRepo(url)
    }

    suspend fun setEnabled(p: NuvioPluginEntity, enabled: Boolean) = dao.upsertPlugin(p.copy(enabled = enabled))

    /**
     * Asegura el repositorio de plugins latinos (Cinecalidad, SoloLatino,
     * Embed69, PelisPlus…) y deja activado Cinecalidad.
     */
    suspend fun ensureLatinoPlugins(): String {
        val have = dao.repos().firstOrNull { it.url.equals(LATINO_REPO, true) }
        val msg = if (have == null) addRepo(LATINO_REPO) else "${have.name}: ya instalado"
        val cine = dao.pluginsOf(LATINO_REPO).filter { it.pluginId.contains("cinecalidad", true) || it.name.contains("cinecalidad", true) }
        cine.filter { !it.enabled }.forEach { dao.upsertPlugin(it.copy(enabled = true)) }
        return msg + if (cine.isNotEmpty()) " · Cinecalidad activado" else " · (el repositorio no trae Cinecalidad ahora mismo)"
    }

    companion object {
        const val LATINO_REPO = "https://raw.githubusercontent.com/adrianjael/pluggin-latino/refs/heads/main/manifest.json"
    }

    /** Traduce un id de ficha a (tmdbId, temporada, episodio). */
    suspend fun resolveIds(type: String, id: String): Triple<String, Int?, Int?> {
        val parts = id.split(':')
        if (id.startsWith("tmdb:")) {
            return Triple(parts.getOrElse(1) { "" }, parts.getOrNull(2)?.toIntOrNull(), parts.getOrNull(3)?.toIntOrNull())
        }
        val base = parts[0]
        val season = parts.getOrNull(1)?.toIntOrNull()
        val episode = parts.getOrNull(2)?.toIntOrNull()
        if (!tmdb.isConfigured()) {
            throw IntegrationException(svc, ErrorKind.NOT_CONFIGURED, "Los plugins de Nuvio necesitan la clave de TMDb (Servicios)")
        }
        val found = tmdb.request("/find/$base", mapOf("external_source" to "imdb_id"))
        val tmdbId = found.optJSONArray(if (type == "series") "tv_results" else "movie_results")?.optJSONObject(0)?.optInt("id")
            ?: throw IntegrationException(svc, ErrorKind.NOT_FOUND, "TMDb no conoce $base")
        return Triple(tmdbId.toString(), season, episode)
    }

    suspend fun runPlugin(p: NuvioPluginEntity, tmdbId: String, mediaType: String, season: Int?, episode: Int?): JSONArray {
        val code = File(p.codePath).takeIf { it.exists() }?.readText()
            ?: throw IntegrationException(svc, ErrorKind.NOT_FOUND, "Falta el código del plugin: actualiza el repositorio")
        return runtime.run("${p.key}@${p.version}@${p.updatedAt}", code, tmdbId, mediaType, season, episode)
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Un plugin de Nuvio como fuente de streams (no da catálogos ni fichas). */
class NuvioPluginSource(private val p: NuvioPluginEntity, private val repo: NuvioRepository) : ContentSource {
    override val sourceId = "nuvio:" + p.key
    override val name = "Nuvio · " + p.name
    override val logo = p.logo

    override fun catalogs(): List<CatalogRef> = emptyList()
    override suspend fun catalog(ref: CatalogRef, search: String?, filters: Map<String, String>, skip: Int): List<MetaPreview> = emptyList()
    override fun supportsMeta(type: String, id: String) = false
    override suspend fun meta(type: String, id: String): MetaDetail? = null

    private val types = p.types.split(',').map { it.trim() }

    override fun supportsStreams(type: String, id: String): Boolean {
        val mediaType = if (type == "series") "tv" else type
        return mediaType in types && (id.startsWith("tt") || id.startsWith("tmdb:"))
    }

    override suspend fun streams(type: String, id: String): List<StreamOption> {
        val (tmdbId, season, episode) = repo.resolveIds(type, id)
        val arr = try {
            repo.runPlugin(p, tmdbId, if (type == "series") "tv" else "movie", season, episode)
        } catch (e: IntegrationException) {
            // Mensaje con el nombre del plugin para saber cuál falla
            throw IntegrationException(e.service, e.kind, "${p.name}: ${e.detail ?: ""}".trimEnd(' ', ':'), e.retryAfterSeconds, e)
        }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { s ->
            val url = s.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val headers = HashMap<String, String>()
            s.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.optString(k) } }
            val label = s.optString("title").ifBlank { s.optString("name") }
            StreamOption(
                sourceName = name,
                title = s.optString("name").ifBlank { p.name },
                // Calidad y tamaño en el texto para que el filtro (idioma/4K/tamaño) los lea
                description = listOf(label, s.optString("quality"), s.optString("size"))
                    .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null },
                target = StreamTarget.Url(url, headers),
                filename = null,
                notWebReady = false,
            )
        }
    }
}
