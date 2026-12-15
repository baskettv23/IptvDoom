package com.iptvdoom.app.data.profiles

import android.content.Context
import com.iptvdoom.app.domain.integrations.TrackedItem
import com.iptvdoom.app.domain.model.PlaybackRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Perfil de usuario: cada uno tiene su "Continuar viendo" y su "Mi lista". */
data class Profile(
    val id: String,
    val name: String,
    /** Emoji del avatar. */
    val avatar: String,
    /** Color del avatar (ARGB). */
    val color: Long,
    /** Perfil infantil: inicio con animación y familia, sin contenido adulto. */
    val kids: Boolean,
)

/** Algo a medio ver: se puede reanudar al momento. */
data class ContinueItem(
    val key: String,
    val title: String,
    val image: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updated: Long,
    val request: PlaybackRequest,
) {
    val percent: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/** Título guardado en "Mi lista" (ficha de TMDb o addon). */
data class MyListItem(val type: String, val id: String, val name: String, val poster: String?, val added: Long)

/** Avatares y colores disponibles al crear un perfil. */
val AVATARS = listOf("🦁", "🐯", "🐺", "🦊", "🐼", "🐸", "🦄", "🐲", "👽", "🤖", "🎬", "⭐", "🦖", "🐙", "🦅", "🐶")
val AVATAR_COLORS = listOf(0xFFE8C26A, 0xFFE53935, 0xFF2979FF, 0xFF00BFA5, 0xFFAB47BC, 0xFFFF7043, 0xFF66BB6A, 0xFFEC407A)

/**
 * Perfiles y sus datos (JSON en el almacenamiento interno). El perfil
 * activo decide qué "Continuar viendo" y "Mi lista" se muestran y se escriben.
 */
@Singleton
class ProfileRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val dir get() = File(context.filesDir, "profiles").apply { mkdirs() }

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()
    private val _active = MutableStateFlow<Profile?>(null)
    val active: StateFlow<Profile?> = _active.asStateFlow()
    private val _continue = MutableStateFlow<List<ContinueItem>>(emptyList())
    val continueWatching: StateFlow<List<ContinueItem>> = _continue.asStateFlow()
    private val _myList = MutableStateFlow<List<MyListItem>>(emptyList())
    val myList: StateFlow<List<MyListItem>> = _myList.asStateFlow()
    /** true cuando ya se leyó el disco. */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    init { scope.launch { load() } }

    private suspend fun load() = lock.withLock {
        val root = readJson(File(dir, "profiles.json"))
        var list = root?.optJSONArray("profiles")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::toProfile) } }.orEmpty()
        if (list.isEmpty()) {
            list = listOf(Profile("p1", "Principal", "🎬", AVATAR_COLORS[0], kids = false))
            writeProfiles(list, "p1")
        }
        _profiles.value = list
        val activeId = root?.optString("active")?.takeIf { id -> list.any { it.id == id } } ?: list.first().id
        activate(list.first { it.id == activeId })
        _ready.value = true
    }

    private suspend fun activate(p: Profile) {
        _active.value = p
        _continue.value = readContinue(p.id)
        _myList.value = readMyList(p.id)
    }

    suspend fun select(id: String) = lock.withLock {
        val p = _profiles.value.firstOrNull { it.id == id } ?: return@withLock
        writeProfiles(_profiles.value, id)
        activate(p)
    }

    suspend fun save(profile: Profile) = lock.withLock {
        val list = _profiles.value.toMutableList()
        val i = list.indexOfFirst { it.id == profile.id }
        if (i >= 0) list[i] = profile else list += profile
        _profiles.value = list
        writeProfiles(list, _active.value?.id ?: profile.id)
        if (_active.value?.id == profile.id) _active.value = profile
    }

    fun newId() = "p" + System.currentTimeMillis().toString(36)

    suspend fun delete(id: String) = lock.withLock {
        val list = _profiles.value.filter { it.id != id }
        if (list.isEmpty()) return@withLock
        _profiles.value = list
        withContext(Dispatchers.IO) {
            File(dir, "continue_$id.json").delete(); File(dir, "mylist_$id.json").delete()
        }
        val activeId = _active.value?.id?.takeIf { it != id } ?: list.first().id
        writeProfiles(list, activeId)
        if (_active.value?.id == id) activate(list.first())
    }

    // ---------------- Continuar viendo ----------------

    /** Guarda la posición; se quita al pasar del 95 %. */
    fun progress(req: PlaybackRequest, positionMs: Long, durationMs: Long) {
        if (req.isLive || durationMs <= 0 || req.key.contains(":catchup:")) return
        scope.launch {
            lock.withLock {
                val pid = _active.value?.id ?: return@withLock
                val done = positionMs >= durationMs * 0.95 || durationMs - positionMs < 90_000
                val tooEarly = positionMs < 60_000
                // Una serie ocupa un solo hueco: el episodio nuevo sustituye al anterior
                val group = seriesGroup(req)
                var list = _continue.value.filter { it.key != req.key && (group == null || seriesGroup(it.request) != group) }
                if (!done && !tooEarly) {
                    list = listOf(ContinueItem(req.key, req.title, req.logo, positionMs, durationMs, System.currentTimeMillis(), req)) + list
                } else if (tooEarly) {
                    // Se conserva lo que hubiera (no borrar por haberlo abierto un momento)
                    _continue.value.firstOrNull { it.key == req.key }?.let { list = listOf(it) + list }
                }
                list = list.take(30)
                _continue.value = list
                writeContinue(pid, list)
            }
        }
    }

    fun finished(req: PlaybackRequest) = progress(req, Long.MAX_VALUE / 2, Long.MAX_VALUE / 2 + 1)

    fun removeContinue(key: String) {
        scope.launch {
            lock.withLock {
                val pid = _active.value?.id ?: return@withLock
                val list = _continue.value.filter { it.key != key }
                _continue.value = list
                writeContinue(pid, list)
            }
        }
    }

    private fun seriesGroup(r: PlaybackRequest): String? = when {
        r.detailId != null && r.detailType == "series" -> "d:${r.detailId}"
        r.key.contains(":E:") -> r.key.substringBefore(":E:")
        (r.tracking as? TrackedItem.Episode)?.let { it.showTmdbId != null || it.showImdbId != null } == true ->
            (r.tracking as TrackedItem.Episode).let { "t:${it.showTmdbId ?: it.showImdbId}" }
        else -> null
    }

    // ---------------- Mi lista ----------------

    fun inMyList(type: String, id: String) = _myList.value.any { it.type == type && it.id == id }

    fun toggleMyList(item: MyListItem) {
        scope.launch {
            lock.withLock {
                val pid = _active.value?.id ?: return@withLock
                val exists = _myList.value.any { it.type == item.type && it.id == item.id }
                val list = if (exists) _myList.value.filterNot { it.type == item.type && it.id == item.id }
                else listOf(item.copy(added = System.currentTimeMillis())) + _myList.value
                _myList.value = list
                writeMyList(pid, list)
            }
        }
    }

    // ---------------- JSON ----------------

    private suspend fun readJson(f: File): JSONObject? = withContext(Dispatchers.IO) {
        runCatching { JSONObject(f.readText()) }.getOrNull()
    }

    private suspend fun write(f: File, text: String) = withContext(Dispatchers.IO) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text); tmp.renameTo(f)
    }

    private suspend fun writeProfiles(list: List<Profile>, active: String) {
        val a = JSONArray()
        list.forEach { p ->
            a.put(JSONObject().put("id", p.id).put("name", p.name).put("avatar", p.avatar).put("color", p.color).put("kids", p.kids))
        }
        write(File(dir, "profiles.json"), JSONObject().put("active", active).put("profiles", a).toString())
    }

    private fun toProfile(o: JSONObject) = Profile(
        o.optString("id"), o.optString("name", "Perfil"), o.optString("avatar", "🎬"),
        o.optLong("color", AVATAR_COLORS[0]), o.optBoolean("kids"),
    )

    private suspend fun readContinue(pid: String): List<ContinueItem> {
        val a = readJson(File(dir, "continue_$pid.json"))?.optJSONArray("items") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            val r = o.optJSONObject("request")?.let(::toRequest) ?: return@mapNotNull null
            ContinueItem(o.optString("key"), o.optString("title"), o.optString("image").takeIf { it.isNotBlank() },
                o.optLong("pos"), o.optLong("dur"), o.optLong("updated"), r)
        }
    }

    private suspend fun writeContinue(pid: String, list: List<ContinueItem>) {
        val a = JSONArray()
        list.forEach { c ->
            a.put(JSONObject().put("key", c.key).put("title", c.title).put("image", c.image ?: "")
                .put("pos", c.positionMs).put("dur", c.durationMs).put("updated", c.updated).put("request", fromRequest(c.request)))
        }
        write(File(dir, "continue_$pid.json"), JSONObject().put("items", a).toString())
    }

    private suspend fun readMyList(pid: String): List<MyListItem> {
        val a = readJson(File(dir, "mylist_$pid.json"))?.optJSONArray("items") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            MyListItem(o.optString("type"), o.optString("id"), o.optString("name"), o.optString("poster").takeIf { it.isNotBlank() }, o.optLong("added"))
        }
    }

    private suspend fun writeMyList(pid: String, list: List<MyListItem>) {
        val a = JSONArray()
        list.forEach { m -> a.put(JSONObject().put("type", m.type).put("id", m.id).put("name", m.name).put("poster", m.poster ?: "").put("added", m.added)) }
        write(File(dir, "mylist_$pid.json"), JSONObject().put("items", a).toString())
    }

    companion object {
        /** PlaybackRequest ⇄ JSON (también lo usa "Enviar a la TV"). */
        fun fromRequest(r: PlaybackRequest): JSONObject = JSONObject()
            .put("key", r.key).put("title", r.title).put("url", r.url).put("logo", r.logo ?: "")
            .put("isLive", r.isLive).put("ua", r.userAgent ?: "").put("ref", r.referrer ?: "")
            .put("playlistId", r.playlistId).put("group", r.group ?: "").put("subtitle", r.subtitle ?: "")
            .put("detailType", r.detailType ?: "").put("detailId", r.detailId ?: "")
            .apply {
                when (val t = r.tracking) {
                    is TrackedItem.Movie -> put("tr", JSONObject().put("k", "m").put("tmdb", t.tmdbId ?: 0).put("imdb", t.imdbId ?: "").put("title", t.title))
                    is TrackedItem.Episode -> put("tr", JSONObject().put("k", "e").put("tmdb", t.showTmdbId ?: 0).put("imdb", t.showImdbId ?: "")
                        .put("s", t.season).put("e", t.number).put("title", t.title))
                    null -> Unit
                }
            }

        fun toRequest(o: JSONObject): PlaybackRequest? {
            val url = o.optString("url").takeIf { it.isNotBlank() } ?: return null
            fun s(k: String) = o.optString(k).takeIf { it.isNotBlank() }
            val tr = o.optJSONObject("tr")?.let { t ->
                val tmdb = t.optInt("tmdb").takeIf { it > 0 }
                val imdb = t.optString("imdb").takeIf { it.isNotBlank() }
                if (t.optString("k") == "e") TrackedItem.Episode(tmdb, imdb, t.optInt("s"), t.optInt("e"), t.optString("title"))
                else TrackedItem.Movie(tmdb, imdb, t.optString("title"))
            }
            return PlaybackRequest(
                key = o.optString("key").ifBlank { url }, title = o.optString("title"), url = url, logo = s("logo"),
                isLive = o.optBoolean("isLive"), userAgent = s("ua"), referrer = s("ref"),
                playlistId = o.optLong("playlistId", -1), group = s("group"), subtitle = s("subtitle"),
                tracking = tr, detailType = s("detailType"), detailId = s("detailId"),
            )
        }
    }
}
