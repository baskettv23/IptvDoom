package com.iptvdoom.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Temas disponibles. */
enum class AppTheme(val label: String) {
    CINE("Cine (dorado)"),
    DOOM("Doom (rojo fuego)"),
    TOXIC("Tóxico (verde)"),
    OCEAN("Océano (azul)"),
    AMOLED("AMOLED (negro puro)"),
}

/** Límite de calidad de vídeo (altura en píxeles; 0 = sin límite). */
enum class QualityCap(val label: String, val height: Int) {
    AUTO("Automática", 0),
    P2160("4K (2160p)", 2160),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480),
    P360("360p", 360),
}

/** Idioma que se pone primero en la lista de streams de los addons. */
enum class StreamLanguage(val label: String) {
    LATINO("Español latino"),
    CASTELLANO("Español de España"),
    ENGLISH("Inglés"),
    NONE("Sin preferencia"),
}

/** Servicio debrid que usan Torrentio, Comet y la resolución de torrents. */
enum class AddonDebrid(val label: String) {
    /** Torrents directos, reproducidos dentro de la app (P2P). */
    NONE("Ninguno: torrents dentro de la app"),
    BOTH("TorBox y Real-Debrid"),
    TORBOX("TorBox"),
    REAL_DEBRID("Real-Debrid"),
    AUTO("Automático (el que esté configurado)"),
}

enum class DecoderMode(val label: String) {
    HARDWARE("Hardware (recomendado)"),
    SOFTWARE("Software (compatibilidad)"),
    AUTO("Automático"),
}

/** Formato de salida de los directos Xtream. */
enum class XtreamFormat(val ext: String) { TS("ts"), HLS("m3u8") }

data class AppSettings(
    val activePlaylistId: Long = -1,
    val theme: AppTheme = AppTheme.CINE,
    val animations: Boolean = true,
    /** Intro cinematográfica al abrir la app. */
    val showIntro: Boolean = true,
    /** Fondo de películas que cambia solo detrás de las pantallas. */
    val movieBackdrop: Boolean = true,
    // Reproductor
    val minBufferMs: Int = 15_000,
    val maxBufferMs: Int = 50_000,
    val playbackBufferMs: Int = 2_500,
    val rebufferMs: Int = 5_000,
    val cacheSizeMb: Int = 200,
    val decoderMode: DecoderMode = DecoderMode.HARDWARE,
    val maxQuality: QualityCap = QualityCap.AUTO,
    val minQuality: QualityCap = QualityCap.AUTO,
    val autoRetries: Int = 5,
    val backgroundPlayback: Boolean = true,
    val autoPip: Boolean = true,
    val resumeVod: Boolean = true,
    /** Buscar subtítulos en español por internet si el vídeo no trae. */
    val autoSubtitles: Boolean = true,
    /** Pasar solo al siguiente episodio al terminar. */
    val autoNextEpisode: Boolean = true,
    /** Botón "Saltar intro" en los primeros minutos de un episodio. */
    val skipIntroButton: Boolean = true,
    /** Reproducir tráileres (sin sonido) en la portada de Inicio. */
    val homeTrailers: Boolean = true,
    val xtreamFormat: XtreamFormat = XtreamFormat.TS,
    val userAgent: String = DEFAULT_USER_AGENT,
    val preferredAudioLang: String = "",
    val preferredSubtitleLang: String = "",
    // Arranque y EPG
    val openLastChannel: Boolean = false,
    val epgOffsetMinutes: Int = 0,
    val autoRefreshHours: Int = 12,
    // Control parental
    val pinHash: String? = null,
    val protectSettings: Boolean = false,
    val hideLockedGroups: Boolean = false,
    /** Con PIN: bloquea solas las categorías y canales de adultos. */
    val blockAdult: Boolean = true,
    // Streams de addons
    val streamLanguage: StreamLanguage = StreamLanguage.LATINO,
    /** Tamaño máximo para streams 4K en GB (0 = sin límite). */
    val max4kSizeGb: Int = 20,
    /** Ocultar los que no cumplen (si no, solo se mandan al final). */
    val hideOversized: Boolean = true,
    val addonDebrid: AddonDebrid = AddonDebrid.BOTH,
) {
    val parentalEnabled get() = pinHash != null

    companion object {
        const val DEFAULT_USER_AGENT = "IptvDoom/1.0 (Linux; Android) ExoPlayer"
    }
}

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object K {
        val activePlaylist = longPreferencesKey("active_playlist")
        val theme = stringPreferencesKey("theme")
        val animations = booleanPreferencesKey("animations")
        val showIntro = booleanPreferencesKey("show_intro")
        val movieBackdrop = booleanPreferencesKey("movie_backdrop")
        val minBuffer = intPreferencesKey("min_buffer")
        val maxBuffer = intPreferencesKey("max_buffer")
        val playbackBuffer = intPreferencesKey("playback_buffer")
        val rebuffer = intPreferencesKey("rebuffer")
        val cacheSize = intPreferencesKey("cache_size")
        val decoder = stringPreferencesKey("decoder")
        val maxQuality = stringPreferencesKey("max_quality")
        val minQuality = stringPreferencesKey("min_quality")
        val retries = intPreferencesKey("retries")
        val background = booleanPreferencesKey("background")
        val autoPip = booleanPreferencesKey("auto_pip")
        val resumeVod = booleanPreferencesKey("resume_vod")
        val autoSubtitles = booleanPreferencesKey("auto_subtitles")
        val autoNextEpisode = booleanPreferencesKey("auto_next_episode")
        val skipIntroButton = booleanPreferencesKey("skip_intro_button")
        val homeTrailers = booleanPreferencesKey("home_trailers")
        val xtreamFormat = stringPreferencesKey("xtream_format")
        val userAgent = stringPreferencesKey("user_agent")
        val audioLang = stringPreferencesKey("audio_lang")
        val subLang = stringPreferencesKey("sub_lang")
        val openLast = booleanPreferencesKey("open_last")
        val epgOffset = intPreferencesKey("epg_offset")
        val autoRefresh = intPreferencesKey("auto_refresh")
        val pinHash = stringPreferencesKey("pin_hash")
        val protectSettings = booleanPreferencesKey("protect_settings")
        val hideLocked = booleanPreferencesKey("hide_locked")
        val blockAdult = booleanPreferencesKey("block_adult")
        val streamLang = stringPreferencesKey("stream_lang")
        val max4k = intPreferencesKey("max_4k_gb")
        val hideOversized = booleanPreferencesKey("hide_oversized")
        val addonDebrid = stringPreferencesKey("addon_debrid")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
            activePlaylistId = p[K.activePlaylist] ?: d.activePlaylistId,
            theme = enumOr(p[K.theme], d.theme),
            animations = p[K.animations] ?: d.animations,
            showIntro = p[K.showIntro] ?: d.showIntro,
            movieBackdrop = p[K.movieBackdrop] ?: d.movieBackdrop,
            minBufferMs = p[K.minBuffer] ?: d.minBufferMs,
            maxBufferMs = p[K.maxBuffer] ?: d.maxBufferMs,
            playbackBufferMs = p[K.playbackBuffer] ?: d.playbackBufferMs,
            rebufferMs = p[K.rebuffer] ?: d.rebufferMs,
            cacheSizeMb = p[K.cacheSize] ?: d.cacheSizeMb,
            decoderMode = enumOr(p[K.decoder], d.decoderMode),
            maxQuality = enumOr(p[K.maxQuality], d.maxQuality),
            minQuality = enumOr(p[K.minQuality], d.minQuality),
            autoRetries = p[K.retries] ?: d.autoRetries,
            backgroundPlayback = p[K.background] ?: d.backgroundPlayback,
            autoPip = p[K.autoPip] ?: d.autoPip,
            resumeVod = p[K.resumeVod] ?: d.resumeVod,
            autoSubtitles = p[K.autoSubtitles] ?: d.autoSubtitles,
            autoNextEpisode = p[K.autoNextEpisode] ?: d.autoNextEpisode,
            skipIntroButton = p[K.skipIntroButton] ?: d.skipIntroButton,
            homeTrailers = p[K.homeTrailers] ?: d.homeTrailers,
            xtreamFormat = enumOr(p[K.xtreamFormat], d.xtreamFormat),
            userAgent = p[K.userAgent] ?: d.userAgent,
            preferredAudioLang = p[K.audioLang] ?: d.preferredAudioLang,
            preferredSubtitleLang = p[K.subLang] ?: d.preferredSubtitleLang,
            openLastChannel = p[K.openLast] ?: d.openLastChannel,
            epgOffsetMinutes = p[K.epgOffset] ?: d.epgOffsetMinutes,
            autoRefreshHours = p[K.autoRefresh] ?: d.autoRefreshHours,
            pinHash = p[K.pinHash],
            protectSettings = p[K.protectSettings] ?: d.protectSettings,
            hideLockedGroups = p[K.hideLocked] ?: d.hideLockedGroups,
            blockAdult = p[K.blockAdult] ?: d.blockAdult,
            streamLanguage = enumOr(p[K.streamLang], d.streamLanguage),
            max4kSizeGb = p[K.max4k] ?: d.max4kSizeGb,
            hideOversized = p[K.hideOversized] ?: d.hideOversized,
            addonDebrid = enumOr(p[K.addonDebrid], d.addonDebrid),
        )
    }

    suspend fun current(): AppSettings = settings.first()

    // Badges de los enlaces (se guardan como JSON en una sola clave; también pasan a la TV con los demás ajustes)
    private val badgeKey = stringPreferencesKey("badge_style")
    val badges: Flow<BadgeSettings> = context.dataStore.data.map { BadgeSettings.fromJson(it[badgeKey]) }
    suspend fun setBadges(b: BadgeSettings) = context.dataStore.edit { it[badgeKey] = b.toJson() }
    suspend fun updateBadges(f: (BadgeSettings) -> BadgeSettings) = context.dataStore.edit {
        it[badgeKey] = f(BadgeSettings.fromJson(it[badgeKey])).toJson()
    }

    /** Claves que no se copian a otro equipo (PIN, lista activa y protección). */
    private val notTransferable = setOf("active_playlist", "pin_hash", "protect_settings", "hide_locked", "block_adult")

    /** Todos los ajustes como JSON con su tipo, para pasarlos a otro equipo. */
    suspend fun exportRaw(): org.json.JSONObject {
        val out = org.json.JSONObject()
        context.dataStore.data.first().asMap().forEach { (k, v) ->
            if (k.name in notTransferable) return@forEach
            val type = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> null }
            if (type != null) out.put(k.name, org.json.JSONObject().put("t", type).put("v", v))
        }
        return out
    }

    suspend fun importRaw(json: org.json.JSONObject) {
        context.dataStore.edit { p ->
            json.keys().forEach { name ->
                if (name in notTransferable) return@forEach
                val o = json.optJSONObject(name) ?: return@forEach
                when (o.optString("t")) {
                    "b" -> p[booleanPreferencesKey(name)] = o.optBoolean("v")
                    "i" -> p[intPreferencesKey(name)] = o.optInt("v")
                    "l" -> p[longPreferencesKey(name)] = o.optLong("v")
                    "f" -> p[androidx.datastore.preferences.core.floatPreferencesKey(name)] = o.optDouble("v").toFloat()
                    "s" -> p[stringPreferencesKey(name)] = o.optString("v")
                }
            }
        }
    }

    private inline fun <reified E : Enum<E>> enumOr(value: String?, default: E): E =
        value?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default

    suspend fun setActivePlaylist(id: Long) = context.dataStore.edit { it[K.activePlaylist] = id }
    suspend fun setTheme(t: AppTheme) = context.dataStore.edit { it[K.theme] = t.name }
    suspend fun setAnimations(v: Boolean) = context.dataStore.edit { it[K.animations] = v }
    suspend fun setShowIntro(v: Boolean) = context.dataStore.edit { it[K.showIntro] = v }
    suspend fun setMovieBackdrop(v: Boolean) = context.dataStore.edit { it[K.movieBackdrop] = v }
    suspend fun setBuffers(min: Int, max: Int, playback: Int, rebuffer: Int) = context.dataStore.edit {
        // ExoPlayer exige: playback <= min, rebuffer <= min, min <= max
        val safeMin = min.coerceAtLeast(maxOf(playback, rebuffer))
        it[K.minBuffer] = safeMin
        it[K.maxBuffer] = max.coerceAtLeast(safeMin)
        it[K.playbackBuffer] = playback
        it[K.rebuffer] = rebuffer
    }
    suspend fun setCacheSize(mb: Int) = context.dataStore.edit { it[K.cacheSize] = mb }
    suspend fun setDecoder(m: DecoderMode) = context.dataStore.edit { it[K.decoder] = m.name }
    suspend fun setMaxQuality(q: QualityCap) = context.dataStore.edit { it[K.maxQuality] = q.name }
    suspend fun setMinQuality(q: QualityCap) = context.dataStore.edit { it[K.minQuality] = q.name }
    suspend fun setRetries(n: Int) = context.dataStore.edit { it[K.retries] = n }
    suspend fun setBackground(v: Boolean) = context.dataStore.edit { it[K.background] = v }
    suspend fun setAutoPip(v: Boolean) = context.dataStore.edit { it[K.autoPip] = v }
    suspend fun setResumeVod(v: Boolean) = context.dataStore.edit { it[K.resumeVod] = v }
    suspend fun setAutoSubtitles(v: Boolean) = context.dataStore.edit { it[K.autoSubtitles] = v }
    suspend fun setAutoNextEpisode(v: Boolean) = context.dataStore.edit { it[K.autoNextEpisode] = v }
    suspend fun setSkipIntroButton(v: Boolean) = context.dataStore.edit { it[K.skipIntroButton] = v }
    suspend fun setHomeTrailers(v: Boolean) = context.dataStore.edit { it[K.homeTrailers] = v }
    suspend fun setXtreamFormat(f: XtreamFormat) = context.dataStore.edit { it[K.xtreamFormat] = f.name }
    suspend fun setUserAgent(ua: String) = context.dataStore.edit { it[K.userAgent] = ua }
    suspend fun setAudioLang(l: String) = context.dataStore.edit { it[K.audioLang] = l }
    suspend fun setSubtitleLang(l: String) = context.dataStore.edit { it[K.subLang] = l }
    suspend fun setOpenLast(v: Boolean) = context.dataStore.edit { it[K.openLast] = v }
    suspend fun setEpgOffset(min: Int) = context.dataStore.edit { it[K.epgOffset] = min }
    suspend fun setAutoRefresh(hours: Int) = context.dataStore.edit { it[K.autoRefresh] = hours }
    suspend fun setPinHash(hash: String?) = context.dataStore.edit {
        if (hash == null) it.remove(K.pinHash) else it[K.pinHash] = hash
    }
    suspend fun setProtectSettings(v: Boolean) = context.dataStore.edit { it[K.protectSettings] = v }
    suspend fun setHideLocked(v: Boolean) = context.dataStore.edit { it[K.hideLocked] = v }
    suspend fun setBlockAdult(v: Boolean) = context.dataStore.edit { it[K.blockAdult] = v }
    suspend fun setStreamLanguage(l: StreamLanguage) = context.dataStore.edit { it[K.streamLang] = l.name }
    suspend fun setMax4kSize(gb: Int) = context.dataStore.edit { it[K.max4k] = gb }
    suspend fun setHideOversized(v: Boolean) = context.dataStore.edit { it[K.hideOversized] = v }
    suspend fun setAddonDebrid(d: AddonDebrid) = context.dataStore.edit { it[K.addonDebrid] = d.name }
}
