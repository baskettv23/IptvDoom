package com.iptvdoom.app.data.transfer

import android.content.Context
import android.net.Uri
import android.os.Build
import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.data.integrations.nuvio.NuvioRepository
import com.iptvdoom.app.data.integrations.stremio.AddonRepository
import com.iptvdoom.app.data.repository.PlaylistRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.PlaylistType
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Copia completa de la configuración para pasarla de un equipo a otro:
 * listas (URL, Xtream y archivos locales con su contenido), EPG, claves de
 * servicios, addons con su orden, repositorios y plugins de Nuvio y ajustes.
 * No incluye el PIN parental.
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val playlists: PlaylistRepository,
    private val addons: AddonRepository,
    private val nuvio: NuvioRepository,
    private val secrets: SecretStore,
    private val settings: SettingsRepository,
) {
    private val secretNames = listOf(
        SecretKeys.RD_TOKEN, SecretKeys.TORBOX_KEY, SecretKeys.TMDB_KEY, SecretKeys.OMDB_KEY,
        SecretKeys.TRAKT_CLIENT_ID, SecretKeys.TRAKT_CLIENT_SECRET, SecretKeys.TRAKT_ACCESS,
        SecretKeys.TRAKT_REFRESH, SecretKeys.TRAKT_EXPIRES, SecretKeys.TRAKT_USER,
    )

    /** Resumen de lo que se va a enviar (para mostrarlo antes). */
    data class Summary(val playlists: Int, val addons: Int, val nuvioRepos: Int, val keys: Int)

    suspend fun summary(): Summary = Summary(
        playlists = db.playlistDao().getAll().size,
        addons = db.addonDao().getAll().size,
        nuvioRepos = db.nuvioDao().repos().size,
        keys = secretNames.count { secrets.get(it) != null },
    )

    suspend fun export(): JSONObject {
        val out = JSONObject().put("format", "iptvdoom-backup").put("version", 1).put("from", Build.MODEL)

        val lists = JSONArray()
        db.playlistDao().getAll().forEach { p ->
            val o = JSONObject()
                .put("name", p.name).put("type", p.type).put("url", p.url)
                .put("username", p.username).put("password", p.password)
                .put("epgUrl", p.epgUrl).put("userAgent", p.userAgent)
            if (p.type == PlaylistType.M3U_FILE.name) {
                // El archivo vive en este equipo: se envía su contenido (máx. 8 MB)
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(p.url))?.use { input ->
                        val bytes = input.readBytes()
                        if (bytes.size <= 8 * 1024 * 1024) o.put("content", String(bytes, Charsets.UTF_8))
                    }
                }
            }
            lists.put(o)
        }
        out.put("playlists", lists)

        val keys = JSONObject()
        secretNames.forEach { n -> secrets.get(n)?.let { keys.put(n, it) } }
        out.put("secrets", keys)

        val addonArr = JSONArray()
        db.addonDao().getAll().forEach { a ->
            addonArr.put(JSONObject().put("url", a.transportUrl).put("name", a.name).put("enabled", a.enabled))
        }
        out.put("addons", addonArr)

        val nuvioArr = JSONArray()
        val plugins = db.nuvioDao().allPlugins()
        db.nuvioDao().repos().forEach { r ->
            val states = JSONObject()
            plugins.filter { it.repoUrl == r.url }.forEach { states.put(it.pluginId, it.enabled) }
            nuvioArr.put(JSONObject().put("url", r.url).put("plugins", states))
        }
        out.put("nuvio", nuvioArr)

        out.put("settings", settings.exportRaw())
        return out
    }

    /**
     * Aplica una copia recibida. Lo que ya existe en este equipo se respeta
     * (no se duplican listas ni addons). [onProgress] informa paso a paso.
     */
    suspend fun import(json: JSONObject, onProgress: (String) -> Unit): List<String> {
        if (json.optString("format") != "iptvdoom-backup") throw IllegalArgumentException("No es una copia de IptvDoom")
        val results = ArrayList<String>()
        fun log(s: String) { results += s; onProgress(s) }

        // 1) Ajustes y claves primero (las listas y addons pueden necesitarlos)
        json.optJSONObject("settings")?.let { runCatching { settings.importRaw(it); log("✔ Ajustes") } }
        json.optJSONObject("secrets")?.let { k ->
            var n = 0
            k.keys().forEach { name -> if (name in secretNames) { secrets.set(name, k.optString(name)); n++ } }
            if (n > 0) log("✔ $n claves de servicios")
        }

        // 2) Listas
        val existing = db.playlistDao().getAll().map { it.url }.toSet()
        val lists = json.optJSONArray("playlists") ?: JSONArray()
        for (i in 0 until lists.length()) {
            val p = lists.optJSONObject(i) ?: continue
            val name = p.optString("name")
            val url = p.optString("url")
            val type = p.optString("type")
            if (type != PlaylistType.M3U_FILE.name && url in existing) { log("• $name ya estaba"); continue }
            onProgress("Cargando lista «$name»…")
            val r = runCatching {
                when (type) {
                    PlaylistType.XTREAM.name -> playlists.addXtream(name, url, p.optString("username"), p.optString("password")) {}
                    PlaylistType.M3U_FILE.name -> {
                        val content = p.optString("content").takeIf { it.isNotBlank() }
                            ?: throw IllegalStateException("el archivo local era demasiado grande o no se pudo leer")
                        val dir = File(context.filesDir, "imported").apply { mkdirs() }
                        val file = File(dir, name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "lista" } + ".m3u")
                        file.writeText(content)
                        playlists.addM3uFile(name, Uri.fromFile(file)) {}
                    }
                    else -> playlists.addM3uUrl(
                        name, url, p.optString("epgUrl").takeIf { it.isNotBlank() && it != "null" },
                        p.optString("userAgent").takeIf { it.isNotBlank() && it != "null" },
                    ) {}
                }
            }
            log(r.fold({ "✔ Lista «$name»" }, { "✘ Lista «$name»: ${it.toUserMessage()}" }))
        }

        // 3) Addons (con su nombre, p. ej. "Torrentio · TB", y su estado)
        val installed = db.addonDao().getAll().map { it.transportUrl }.toSet()
        val addonArr = json.optJSONArray("addons") ?: JSONArray()
        for (i in 0 until addonArr.length()) {
            val a = addonArr.optJSONObject(i) ?: continue
            val url = a.optString("url")
            val name = a.optString("name")
            if (url in installed) { log("• $name ya estaba"); continue }
            val r = runCatching {
                addons.install(url, name)
                if (!a.optBoolean("enabled", true)) {
                    db.addonDao().getAll().firstOrNull { it.transportUrl == url }?.let { addons.setEnabled(it, false) }
                }
            }
            log(r.fold({ "✔ Addon $name" }, { "✘ Addon $name: ${it.toUserMessage()}" }))
        }

        // 4) Repositorios de Nuvio con el estado de cada plugin
        val nuvioArr = json.optJSONArray("nuvio") ?: JSONArray()
        for (i in 0 until nuvioArr.length()) {
            val n = nuvioArr.optJSONObject(i) ?: continue
            val url = n.optString("url")
            onProgress("Descargando plugins de Nuvio…")
            val r = runCatching {
                val msg = nuvio.addRepo(url)
                val states = n.optJSONObject("plugins")
                if (states != null) db.nuvioDao().pluginsOf(url).forEach { p ->
                    if (states.has(p.pluginId)) nuvio.setEnabled(p, states.optBoolean(p.pluginId))
                }
                msg
            }
            log(r.fold({ "✔ Nuvio: $it" }, { "✘ Nuvio $url: ${it.toUserMessage()}" }))
        }
        return results
    }
}
