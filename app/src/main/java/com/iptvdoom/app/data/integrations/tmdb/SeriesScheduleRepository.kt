package com.iptvdoom.app.data.integrations.tmdb

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

data class ScheduledEpisode(val season: Int, val episode: Int, val name: String?, val airDate: String?)

data class SeriesSchedule(
    val status: String?,
    val firstAirDate: String?,
    val lastEpisode: ScheduledEpisode?,
    val nextEpisode: ScheduledEpisode?,
    /** Episodios de las temporadas pedidas (y la del próximo episodio). */
    val episodes: List<ScheduledEpisode>,
) {
    fun airDate(season: Int, episode: Int): String? = episodes.firstOrNull { it.season == season && it.episode == episode }?.airDate
}

/** Calendario de una serie en TMDb: estado, último y próximo episodio, fechas por episodio. */
@Singleton
class SeriesScheduleRepository @Inject constructor(private val tmdb: TmdbProvider) {
    private val cache = HashMap<Int, Pair<Long, SeriesSchedule>>()

    suspend fun schedule(tmdbId: Int, seasons: Set<Int>): SeriesSchedule? {
        if (!tmdb.isConfigured()) return null
        cache[tmdbId]?.let { (t, s) -> if (System.currentTimeMillis() - t < 3600_000) return s }
        val d = tmdb.request("/tv/$tmdbId", mapOf("language" to "es-ES"))
        val next = ep(d.optJSONObject("next_episode_to_air"))
        val last = ep(d.optJSONObject("last_episode_to_air"))
        val wanted = (seasons + listOfNotNull(next?.season, last?.season)).filter { it >= 0 }.sorted().takeLast(15)
        val eps = coroutineScope {
            wanted.map { n ->
                async {
                    runCatching {
                        val s = tmdb.request("/tv/$tmdbId/season/$n", mapOf("language" to "es-ES"))
                        val arr = s.optJSONArray("episodes")
                        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { ep(arr.optJSONObject(it)) }
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        val result = SeriesSchedule(
            status = d.optString("status").takeIf { it.isNotBlank() },
            firstAirDate = d.optString("first_air_date").takeIf { it.isNotBlank() },
            lastEpisode = last, nextEpisode = next, episodes = eps,
        )
        cache[tmdbId] = System.currentTimeMillis() to result
        return result
    }

    private fun ep(o: JSONObject?): ScheduledEpisode? {
        o ?: return null
        val s = o.optInt("season_number", -1)
        val e = o.optInt("episode_number", -1)
        if (s < 0 || e < 0) return null
        return ScheduledEpisode(s, e, o.optString("name").takeIf { it.isNotBlank() }, o.optString("air_date").takeIf { it.isNotBlank() })
    }
}
