package com.iptvdoom.app.data.sports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Sitio web de deportes o TV en vivo (de las listas FREE-MEDIA que usa FMHYPlay). */
data class SportsSite(val name: String, val url: String, val mirrors: List<String>, val tags: List<String>, val pick: Boolean) {
    val host: String get() = runCatching { java.net.URI(url).host.removePrefix("www.") }.getOrDefault(url)
    val icon: String get() = "https://www.google.com/s2/favicons?domain=$host&sz=64"
}

/** Partido o evento con los sitios que lo emiten. */
data class SportsEvent(
    val title: String, val league: String, val sport: String,
    val start: Long, val end: Long, val popularity: Int,
    val links: List<Pair<String, String>>,
) {
    val live: Boolean get() = System.currentTimeMillis() / 1000 in start..end
}

data class SportsData(val sports: List<SportsSite>, val live: List<SportsSite>, val events: List<SportsEvent>)

/**
 * Lee las listas públicas de AnantPlay (las mismas de FMHYPlay): sitios
 * de deportes, TV en vivo y eventos. Se actualizan solas en GitHub
 * (sitios cada 12 h, eventos cada 30 min), así que la app siempre ve las nuevas.
 */
@Singleton
class SportsSitesRepository @Inject constructor(client: OkHttpClient) {
    private val http = client.newBuilder().callTimeout(25, TimeUnit.SECONDS).build()
    private val lock = Mutex()
    private var cache: Pair<Long, SportsData>? = null

    suspend fun load(force: Boolean = false): SportsData = lock.withLock {
        cache?.let { (at, d) -> if (!force && System.currentTimeMillis() - at < 20 * 60_000) return@withLock d }
        val d = coroutineScope {
            val sites = async { get(SITES) }
            val events = async { runCatching { get(EVENTS) }.getOrNull() }
            val rows = JSONObject(sites.await()).optJSONObject("rows") ?: JSONObject()
            SportsData(
                sports = parseSites(rows.optJSONArray("sports")),
                live = parseSites(rows.optJSONArray("live")),
                events = events.await()?.let { parseEvents(JSONObject(it).optJSONArray("events")) }.orEmpty(),
            )
        }
        cache = System.currentTimeMillis() to d
        d
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
    }

    private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optString(it).takeIf { s -> s.isNotBlank() } }

    private fun parseSites(a: JSONArray?): List<SportsSite> =
        (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.mapNotNull { o ->
            val url = o.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            SportsSite(o.optString("name").ifBlank { url }, url, strings(o.optJSONArray("mirrors")), strings(o.optJSONArray("tags")), o.optBoolean("pick"))
        }.distinctBy { it.url }

    private fun parseEvents(a: JSONArray?): List<SportsEvent> {
        val now = System.currentTimeMillis() / 1000
        return (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.mapNotNull { o ->
            val links = o.optJSONArray("links")?.let { l ->
                (0 until l.length()).mapNotNull { l.optJSONObject(it) }
                    .mapNotNull { x -> x.optString("url").takeIf { it.startsWith("http") }?.let { u -> x.optString("name").ifBlank { u } to u } }
            }.orEmpty()
            if (links.isEmpty()) return@mapNotNull null
            SportsEvent(o.optString("title"), o.optString("league"), o.optString("sport"),
                o.optLong("start"), o.optLong("end", o.optLong("start") + 3 * 3600), o.optInt("popularity"), links)
        }
            // En vivo ahora o empieza en las próximas 12 h
            .filter { it.end >= now && it.start <= now + 12 * 3600 }
            .sortedWith(compareByDescending<SportsEvent> { it.live }.thenBy { it.start }.thenByDescending { it.popularity })
    }

    companion object {
        const val SITES = "https://raw.githubusercontent.com/AnantPlay/scraper/main/sites.json"
        const val EVENTS = "https://raw.githubusercontent.com/AnantPlay/scraper/main/events.json"
    }
}
