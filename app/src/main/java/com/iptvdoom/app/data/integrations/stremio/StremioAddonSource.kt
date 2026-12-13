package com.iptvdoom.app.data.integrations.stremio

import com.iptvdoom.app.domain.integrations.CatalogFilter
import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.MetaDetail
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.domain.integrations.MetaVideo
import com.iptvdoom.app.domain.integrations.StreamOption
import com.iptvdoom.app.domain.integrations.StreamTarget
import org.json.JSONObject

/** Un addon instalado, expuesto como ContentSource. */
class StremioAddonSource(
    private val base: String,
    val manifest: AddonManifest,
    private val client: StremioClient,
) : ContentSource {

    override val sourceId: String = base
    override val name: String = manifest.name
    override val logo: String? = manifest.logo

    override fun catalogs(): List<CatalogRef> =
        if (manifest.resources.none { it.name == "catalog" } && manifest.catalogs.isEmpty()) emptyList()
        else manifest.catalogs.map { c ->
            CatalogRef(
                sourceId = base, sourceName = manifest.name, type = c.type, id = c.id,
                name = c.name,
                searchable = c.extras.any { it.name == "search" },
                requiresExtra = c.extras.any { it.isRequired },
                filters = c.extras.filter { it.options.isNotEmpty() && it.name != "search" }.map { e ->
                    CatalogFilter(e.name, if (e.name == "genre") "Género" else e.name.replaceFirstChar { it.uppercase() }, e.options.map { it to it })
                },
            )
        }

    override suspend fun catalog(ref: CatalogRef, search: String?, filters: Map<String, String>, skip: Int): List<MetaPreview> {
        val extra = buildMap {
            if (!search.isNullOrBlank()) put("search", search)
            filters.forEach { (k, v) -> if (v.isNotBlank()) put(k, v) }
            if (skip > 0) put("skip", skip.toString())
        }
        val json = try {
            client.getJson(name, client.resourceUrl(base, "catalog", ref.type, ref.id, extra))
        } catch (e: IntegrationException) {
            if (e.kind == ErrorKind.NOT_FOUND) return emptyList() else throw e
        }
        val arr = json.optJSONArray("metas") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { m ->
            val id = m.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            MetaPreview(
                id = id,
                type = m.optString("type").ifBlank { ref.type },
                name = m.optString("name"),
                poster = m.optString("poster").takeIf { it.startsWith("http") },
                landscape = m.optString("posterShape") == "landscape",
                description = m.optString("description").takeIf { it.isNotBlank() },
                releaseInfo = m.optString("releaseInfo").takeIf { it.isNotBlank() },
                rating = m.optString("imdbRating").takeIf { it.isNotBlank() },
            )
        }
    }

    override fun supportsMeta(type: String, id: String) = manifest.handles("meta", type, id)

    override suspend fun meta(type: String, id: String): MetaDetail? {
        val json = try {
            client.getJson(name, client.resourceUrl(base, "meta", type, id))
        } catch (e: IntegrationException) {
            if (e.kind == ErrorKind.NOT_FOUND) return null else throw e
        }
        val m = json.optJSONObject("meta") ?: return null
        val videos = m.optJSONArray("videos")
        return MetaDetail(
            id = m.optString("id").ifBlank { id },
            type = m.optString("type").ifBlank { type },
            name = m.optString("name"),
            poster = m.optString("poster").takeIf { it.startsWith("http") },
            background = m.optString("background").takeIf { it.startsWith("http") },
            logo = m.optString("logo").takeIf { it.startsWith("http") },
            description = m.optString("description").takeIf { it.isNotBlank() },
            releaseInfo = m.optString("releaseInfo").takeIf { it.isNotBlank() },
            rating = m.optString("imdbRating").takeIf { it.isNotBlank() },
            genres = m.optJSONArray("genres").strings(),
            runtime = m.optString("runtime").takeIf { it.isNotBlank() },
            videos = if (videos == null) emptyList() else (0 until videos.length()).mapNotNull { videos.optJSONObject(it) }.map { v ->
                MetaVideo(
                    id = v.optString("id"),
                    title = v.optString("title").ifBlank { v.optString("name") },
                    season = v.optInt("season", -1).takeIf { it >= 0 },
                    episode = (if (v.has("episode")) v.optInt("episode", -1) else v.optInt("number", -1)).takeIf { it >= 0 },
                    released = v.optString("released").takeIf { it.isNotBlank() },
                    thumbnail = v.optString("thumbnail").takeIf { it.startsWith("http") },
                    overview = v.optString("overview").ifBlank { v.optString("description") }.takeIf { it.isNotBlank() },
                )
            }.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 })),
            sourceName = name,
        )
    }

    override fun supportsStreams(type: String, id: String) = manifest.handles("stream", type, id)

    override suspend fun streams(type: String, id: String): List<StreamOption> {
        val json = try {
            client.getJson(name, client.resourceUrl(base, "stream", type, id))
        } catch (e: IntegrationException) {
            if (e.kind == ErrorKind.NOT_FOUND) return emptyList() else throw e
        }
        val arr = json.optJSONArray("streams") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { s -> parseStream(s) }
    }

    /** Convierte un objeto Stream del protocolo en una opción reproducible. */
    private fun parseStream(s: JSONObject): StreamOption? {
        val hints = s.optJSONObject("behaviorHints")
        val headers = HashMap<String, String>()
        hints?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { h ->
            h.keys().forEach { k -> headers[k] = h.optString(k) }
        }
        val target: StreamTarget = when {
            s.optString("url").startsWith("http") -> StreamTarget.Url(s.optString("url"), headers)
            s.optString("infoHash").length >= 32 -> StreamTarget.Torrent(
                infoHash = s.optString("infoHash").lowercase(),
                fileIdx = if (s.has("fileIdx") && !s.isNull("fileIdx")) s.optInt("fileIdx") else null,
                trackers = s.optJSONArray("sources").strings()
                    .filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") },
            )
            s.optString("ytId").isNotBlank() -> StreamTarget.External("https://www.youtube.com/watch?v=${s.optString("ytId")}")
            s.optString("externalUrl").startsWith("http") -> StreamTarget.External(s.optString("externalUrl"))
            else -> return null
        }
        val title = s.optString("name").ifBlank { name }
        val desc = s.optString("description").ifBlank { s.optString("title") }.takeIf { it.isNotBlank() }
        return StreamOption(
            sourceName = name,
            title = title,
            description = desc,
            target = target,
            filename = hints?.optString("filename")?.takeIf { it.isNotBlank() },
            notWebReady = hints?.optBoolean("notWebReady") == true,
        )
    }
}
