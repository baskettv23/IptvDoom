package com.iptvdoom.app.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.iptvdoom.app.data.integrations.ScrobbleCoordinator
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.settings.AppSettings
import com.iptvdoom.app.data.settings.DecoderMode
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.domain.usecase.BuildPlaybackRequestUseCase
import com.iptvdoom.app.util.NetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject
import com.iptvdoom.app.data.profiles.ProfileRepository
import com.iptvdoom.app.data.integrations.SubtitleService
import javax.inject.Singleton

/** Estado del reproductor que observa la interfaz. */
sealed interface PlaybackStatus {
    data object Idle : PlaybackStatus
    data object Loading : PlaybackStatus
    data object Ready : PlaybackStatus
    data class Retrying(val message: String, val attempt: Int, val max: Int) : PlaybackStatus
    data class Failed(val message: String) : PlaybackStatus
    data object Offline : PlaybackStatus
}

/**
 * Dueño único del ExoPlayer. Es singleton para que la misma instancia la
 * compartan la pantalla del reproductor, el PiP y el servicio de sesión
 * (reproducción en segundo plano).
 *
 * Responsabilidades: crear el reproductor con los ajustes de buffer/decodificador,
 * construir la fuente con cabeceras y caché, reintentar con espera
 * exponencial, guardar la posición de VOD y gestionar el zapping.
 */
@OptIn(UnstableApi::class)
@Singleton
class PlayerManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttp: OkHttpClient,
    private val settingsRepo: SettingsRepository,
    private val channels: ChannelRepository,
    private val network: NetworkMonitor,
    private val buildRequest: BuildPlaybackRequestUseCase,
    private val scrobbler: ScrobbleCoordinator,
    private val profiles: ProfileRepository,
    private val subtitles: SubtitleService,
    private val torrent: com.iptvdoom.app.data.torrent.TorrentStreamer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var _player: ExoPlayer? = null
    private var builtWith: AppSettings? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var cache: SimpleCache? = null

    /** Reproductor actual: la sesión y la vista se re-enlazan si se recrea. */
    private val _playerFlow = MutableStateFlow<ExoPlayer?>(null)
    val playerFlow: StateFlow<ExoPlayer?> = _playerFlow.asStateFlow()

    private val _request = MutableStateFlow<PlaybackRequest?>(null)
    val request: StateFlow<PlaybackRequest?> = _request.asStateFlow()

    private val _status = MutableStateFlow<PlaybackStatus>(PlaybackStatus.Idle)
    val status: StateFlow<PlaybackStatus> = _status.asStateFlow()

    /** Posición desde la que se reanudó (para ofrecer "empezar desde el inicio"). */
    private val _resumedFrom = MutableStateFlow<Long?>(null)
    val resumedFrom: StateFlow<Long?> = _resumedFrom.asStateFlow()

    /** Siguiente episodio del contenido actual (lo prepara la pantalla de la serie). */
    private val pendingNext = mutableMapOf<String, NextUp>()
    private val _nextUp = MutableStateFlow<NextUp?>(null)
    val nextUp: StateFlow<NextUp?> = _nextUp.asStateFlow()

    /** Subtítulo externo (URL) cargado para la petición actual. */
    private var externalSubs: Pair<String, Boolean>? = null
    private var subsTriedKey: String? = null

    private var zapList: List<Channel> = emptyList()
    private var attempt = 0
    private var forceHls = false
    private var retryJob: Job? = null
    private var progressJob: Job? = null
    private var settings: AppSettings = AppSettings()

    /** Escucha la red: al volver la conexión se reintenta solo. */
    init {
        scope.launch {
            network.online.collect { online ->
                if (!online && _request.value != null && _status.value !is PlaybackStatus.Ready) {
                    _status.value = PlaybackStatus.Offline
                } else if (online && _status.value is PlaybackStatus.Offline) {
                    attempt = 0
                    reload()
                }
            }
        }
    }

    val player: ExoPlayer
        get() = _player ?: createPlayer(runBlocking { settingsRepo.current() })

    val playerOrNull: ExoPlayer? get() = _player

    // ------------------------------------------------------------------
    // Creación del reproductor
    // ------------------------------------------------------------------

    private fun createPlayer(s: AppSettings): ExoPlayer {
        settings = s
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(s.minBufferMs, s.maxBufferMs, s.playbackBufferMs, s.rebufferMs)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Selección de decodificador: solo hardware, solo software o ambos
        val codecSelector = MediaCodecSelector { mime, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            val filtered = when (s.decoderMode) {
                DecoderMode.HARDWARE -> all.filter { it.hardwareAccelerated }
                DecoderMode.SOFTWARE -> all.filter { it.softwareOnly }
                DecoderMode.AUTO -> all
            }
            filtered.ifEmpty { all } // si no hay del tipo pedido, no dejar sin vídeo
        }
        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(codecSelector)

        val selector = DefaultTrackSelector(context).also { trackSelector = it }

        val p = ExoPlayer.Builder(context, renderers)
            .setTrackSelector(selector)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        applyTrackPreferences(p, s)
        p.addListener(listener)
        _player = p
        builtWith = s
        _playerFlow.value = p
        return p
    }

    /** Límites de calidad e idiomas preferidos. */
    private fun applyTrackPreferences(p: ExoPlayer, s: AppSettings) {
        val b = p.trackSelectionParameters.buildUpon()
        if (s.maxQuality.height > 0) b.setMaxVideoSize(Int.MAX_VALUE, s.maxQuality.height)
        else b.clearVideoSizeConstraints()
        if (s.minQuality.height > 0) b.setMinVideoSize(0, s.minQuality.height)
        if (s.preferredAudioLang.isNotBlank()) b.setPreferredAudioLanguage(s.preferredAudioLang)
        if (s.preferredSubtitleLang.isNotBlank()) b.setPreferredTextLanguage(s.preferredSubtitleLang)
        p.trackSelectionParameters = b.build()
    }

    private fun cache(s: AppSettings): SimpleCache? {
        if (s.cacheSizeMb <= 0) return null
        cache?.let { return it }
        return SimpleCache(
            File(context.cacheDir, "media"),
            LeastRecentlyUsedCacheEvictor(s.cacheSizeMb * 1024L * 1024L),
            StandaloneDatabaseProvider(context)
        ).also { cache = it }
    }

    private fun dataSourceFactory(req: PlaybackRequest, s: AppSettings): DataSource.Factory {
        val headers = buildMap {
            req.referrer?.takeIf { it.isNotBlank() }?.let {
                put("Referer", it); put("Origin", Uri.parse(it).let { u -> "${u.scheme}://${u.host}" })
            }
        }
        val okHttpFactory = OkHttpDataSource.Factory(okHttp)
            .setUserAgent(req.userAgent?.takeIf { it.isNotBlank() } ?: s.userAgent)
            .setDefaultRequestProperties(headers)
        // DefaultDataSource: http(s) vía OkHttp y además file:// y content:// (grabaciones)
        val http = DefaultDataSource.Factory(context, okHttpFactory)
        // Caché en disco solo para VOD: en directo no aporta y gasta almacenamiento
        val c = if (!req.isLive) cache(s) else null
        return if (c != null) {
            CacheDataSource.Factory()
                .setCache(c)
                .setUpstreamDataSourceFactory(http)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else http
    }

    private fun mediaSource(req: PlaybackRequest, s: AppSettings): MediaSource {
        val lower = req.url.lowercase().substringBefore('?')
        val item = MediaItem.Builder()
            .setUri(req.url)
            .setMediaId(req.key)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(req.title)
                    .setSubtitle(req.subtitle)
                    .setArtworkUri(req.logo?.let { Uri.parse(it) })
                    .build()
            )
            .apply {
                externalSubs?.let { (url, select) ->
                    val mime = if (url.lowercase().contains(".vtt")) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                    setSubtitleConfigurations(listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.parse(url))
                            .setMimeType(mime).setLanguage("es").setLabel("Español (internet)")
                            .setSelectionFlags(if (select) C.SELECTION_FLAG_DEFAULT else 0)
                            .build()
                    ))
                }
                when {
                    forceHls || lower.endsWith(".m3u8") || lower.contains("/hls/") ->
                        setMimeType(MimeTypes.APPLICATION_M3U8)
                    lower.endsWith(".mpd") -> setMimeType(MimeTypes.APPLICATION_MPD)
                }
            }
            .build()
        val dsf = dataSourceFactory(req, s)
        return if (forceHls) {
            HlsMediaSource.Factory(dsf).setAllowChunklessPreparation(true).createMediaSource(item)
        } else {
            DefaultMediaSourceFactory(dsf).createMediaSource(item)
        }
    }

    // ------------------------------------------------------------------
    // API pública
    // ------------------------------------------------------------------

    /** Empieza a reproducir. Si los ajustes cambiaron, recrea el reproductor. */
    private var playJob: Job? = null

    fun play(req: PlaybackRequest) {
        // Guardar la posición del contenido anterior antes de cambiar
        val prev = _request.value
        val prevPlayer = _player
        if (prev != null && prevPlayer != null && !prev.isLive && prevPlayer.duration > 0) {
            val pos = prevPlayer.currentPosition
            val dur = prevPlayer.duration
            scope.launch { channels.markWatched(prev.key, prev.title, pos, dur) }
            profiles.progress(prev, pos, dur)
        }
        if (prev?.tracking != null) scrobbler.onStop(progressPercent())
        scrobbleActive = false
        // El estado se publica ya, para que PlayerActivity lo encuentre al abrirse
        retryJob?.cancel()
        attempt = 0
        forceHls = false
        _resumedFrom.value = null
        externalSubs = null
        subsTriedKey = null
        _nextUp.value = pendingNext.remove(req.key)
        pendingNext.clear()
        _request.value = req
        _status.value = if (network.isOnline()) PlaybackStatus.Loading else PlaybackStatus.Offline

        playJob?.cancel() // zapping rápido: solo cuenta el último canal
        playJob = scope.launch {
            val s = settingsRepo.current()
            val old = builtWith
            if (old != null && needsRebuild(old, s)) {
                // Ajustes de buffer/decodificador nuevos: reconstruir el reproductor
                _player?.removeListener(listener)
                _player?.release()
                _player = null
            }
            val p = _player ?: createPlayer(s)
            applyTrackPreferences(p, s) // calidad e idiomas se aplican sin recrear
            settings = s

            p.setMediaSource(mediaSource(req, s))
            if (!req.isLive && s.resumeVod) {
                channels.resumePosition(req.key)?.let { pos ->
                    p.seekTo(pos); _resumedFrom.value = pos
                }
            }
            p.prepare()
            p.playWhenReady = true
            startProgressSaver()
            ensureService()

            if (req.isLive) {
                // En VOD el historial lo escribe el guardado periódico (con posición)
                channels.markWatched(req.key, req.title)
                zapList = channels.zapList(req.playlistId, req.group)
            }
        }
    }

    /** Solo buffer y decodificador obligan a recrear ExoPlayer. */
    private fun needsRebuild(a: AppSettings, b: AppSettings) =
        a.minBufferMs != b.minBufferMs || a.maxBufferMs != b.maxBufferMs ||
            a.playbackBufferMs != b.playbackBufferMs || a.rebufferMs != b.rebufferMs ||
            a.decoderMode != b.decoderMode

    fun playChannel(c: Channel) = play(buildRequest.forChannel(c))

    /** Zapping: siguiente/anterior canal del mismo grupo. */
    fun zap(delta: Int) {
        val req = _request.value ?: return
        if (!req.isLive || zapList.isEmpty()) return
        val idx = zapList.indexOfFirst { it.key == req.key }
        val next = zapList[((if (idx < 0) 0 else idx) + delta).mod(zapList.size)]
        playChannel(next)
    }

    fun currentZapList(): List<Channel> = zapList

    fun restartFromBeginning() {
        _player?.seekTo(0)
        _resumedFrom.value = null
    }

    fun goLive() {
        _player?.seekToDefaultPosition()
        _player?.play()
    }

    fun retryNow() {
        attempt = 0
        reload()
    }

    /** Para y libera la sesión (al salir del reproductor con "atrás"). */
    fun stop() {
        if (_request.value?.tracking != null) scrobbler.onStop(progressPercent())
        scrobbleActive = false
        // Capturar la posición antes de limpiar para la reanudación VOD
        val req = _request.value
        val p = _player
        if (req != null && p != null && !req.isLive && p.duration > 0) {
            val pos = p.currentPosition
            val dur = p.duration
            scope.launch { channels.markWatched(req.key, req.title, pos, dur) }
            profiles.progress(req, pos, dur)
        }
        _nextUp.value = null
        // Torrent dentro de la app: se para y se borra al salir del vídeo
        if (req?.url?.startsWith("http://127.0.0.1:") == true) torrent.stopCurrent()
        playJob?.cancel()
        retryJob?.cancel()
        progressJob?.cancel()
        _player?.stop()
        _player?.clearMediaItems()
        _request.value = null
        _status.value = PlaybackStatus.Idle
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    fun setSpeed(speed: Float) { _player?.setPlaybackSpeed(speed) }

    // ------------------------------------------------------------------
    // Errores y reintentos
    // ------------------------------------------------------------------

    private fun reload() {
        val req = _request.value ?: return
        val p = _player ?: return
        val pos = if (!req.isLive) p.currentPosition else C.TIME_UNSET
        p.setMediaSource(mediaSource(req, settings))
        if (pos != C.TIME_UNSET && pos > 0) p.seekTo(pos)
        p.prepare()
        p.playWhenReady = true
        _status.value = PlaybackStatus.Loading
    }

    /** Progreso del contenido actual en % (para Trakt). */
    private fun progressPercent(): Float {
        val p = _player ?: return 0f
        val d = p.duration
        return if (d == C.TIME_UNSET || d <= 0) 0f else (p.currentPosition * 100f / d).coerceIn(0f, 100f)
    }

    private var scrobbleActive = false

    private val listener = object : Player.Listener {
        /** Inicio/pausa para el seguimiento: solo pausas del usuario, no cortes de buffer. */
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val req = _request.value ?: return
            if (req.tracking == null) return
            val p = _player ?: return
            if (isPlaying && !scrobbleActive) {
                scrobbleActive = true
                scrobbler.onPlay(req.tracking, progressPercent())
            } else if (!isPlaying && scrobbleActive && !p.playWhenReady && p.playbackState == Player.STATE_READY) {
                scrobbleActive = false
                scrobbler.onPause(progressPercent())
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    attempt = 0
                    _status.value = PlaybackStatus.Ready
                    maybeAutoSubs()
                }
                Player.STATE_BUFFERING -> if (_status.value !is PlaybackStatus.Retrying) {
                    _status.value = PlaybackStatus.Loading
                }
                Player.STATE_ENDED -> {
                    if (_request.value?.tracking != null) { scrobbler.onStop(100f); scrobbleActive = false }
                    scope.launch {
                        // VOD terminado: se guarda como visto completo
                        _request.value?.let { r ->
                            if (!r.isLive) channels.markWatched(r.key, r.title, 0, 0)
                            if (!r.isLive) profiles.finished(r)
                        }
                    }
                    // Episodio terminado: pasar al siguiente
                    if (_request.value?.isLive == false && _nextUp.value != null && settings.autoNextEpisode) playNext()
                    // Un directo que "termina" suele ser un corte: reintentar
                    if (_request.value?.isLive == true) scheduleRetry("La emisión se interrumpió")
                }
                else -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = _player ?: return
            val req = _request.value
            when {
                // Un subtítulo de internet que falla no debe tumbar el vídeo: se quita y se sigue
                externalSubs != null -> {
                    externalSubs = null
                    reload()
                }
                error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    // Nos quedamos atrás de la ventana del directo: volver al borde
                    p.seekToDefaultPosition(); p.prepare()
                }
                !network.isOnline() -> _status.value = PlaybackStatus.Offline
                !forceHls && error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                    !(req != null && !req.isLive && Regex("\\.(mkv|mp4|avi|m4v|mov|webm|wmv|flv)$").containsMatchIn(req.url.lowercase().substringBefore('?'))) -> {
                    // Muchos directos son HLS sin extensión .m3u8: probar como HLS
                    forceHls = true
                    reload()
                }
                else -> scheduleRetry(describe(error))
            }
        }
    }

    private fun scheduleRetry(message: String) {
        val max = settings.autoRetries
        if (attempt >= max) {
            _status.value = PlaybackStatus.Failed(message)
            return
        }
        attempt++
        _status.value = PlaybackStatus.Retrying(message, attempt, max)
        retryJob?.cancel()
        retryJob = scope.launch {
            // Espera exponencial: 1, 2, 4, 8… hasta 30 s
            delay((1000L shl (attempt - 1)).coerceAtMost(30_000L))
            reload()
        }
    }

    /** Traduce el error de Media3 a un mensaje claro. */
    private fun describe(e: PlaybackException): String {
        val http = e.cause as? HttpDataSource.InvalidResponseCodeException
        if (http != null) {
            return when (http.responseCode) {
                401, 403 -> "Acceso denegado al canal (HTTP ${http.responseCode}). La cuenta puede estar caducada o con límite de conexiones."
                404, 410 -> "El canal está caído o ya no existe (HTTP ${http.responseCode})."
                in 500..599 -> "Error del servidor del canal (HTTP ${http.responseCode})."
                else -> "El servidor respondió HTTP ${http.responseCode}."
            }
        }
        return when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "No se pudo conectar con el servidor del canal."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "El canal no responde (tiempo de espera agotado)."
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "El archivo o canal no existe."
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> "El servidor devolvió contenido que no es vídeo."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "Formato de emisión no compatible o dañado."
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "El equipo no puede decodificar este vídeo. Prueba a cambiar el decodificador en Ajustes."
            else -> "Error de reproducción (${e.errorCodeName})."
        }
    }

    // ------------------------------------------------------------------
    // Reanudación VOD y servicio
    // ------------------------------------------------------------------

    private fun startProgressSaver() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                delay(10_000)
                saveProgress()
            }
        }
    }

    suspend fun saveProgress() {
        val req = _request.value ?: return
        val p = _player ?: return
        if (req.isLive) return
        val dur = p.duration
        if (dur == C.TIME_UNSET || dur <= 0) return
        channels.markWatched(req.key, req.title, p.currentPosition, dur)
        profiles.progress(req, p.currentPosition, dur)
    }

    // ------------------------------------------------------------------
    // Siguiente episodio
    // ------------------------------------------------------------------

    /** Deja preparado el siguiente episodio para cuando se reproduzca [forKey]. */
    fun queueNext(forKey: String, next: NextUp) {
        pendingNext.clear()
        pendingNext[forKey] = next
        if (_request.value?.key == forKey) _nextUp.value = next
    }

    private var nextJob: Job? = null

    /** Carga y reproduce el siguiente episodio. */
    fun playNext() {
        val n = _nextUp.value ?: return
        if (nextJob?.isActive == true) return
        nextJob = scope.launch {
            _status.value = PlaybackStatus.Loading
            val r = runCatching { n.load() }.getOrNull()
            if (r != null) play(r) else _status.value = PlaybackStatus.Failed("No se pudo cargar el siguiente episodio")
        }
    }

    // ------------------------------------------------------------------
    // Subtítulos automáticos en español
    // ------------------------------------------------------------------

    private fun maybeAutoSubs() {
        val req = _request.value ?: return
        val p = _player ?: return
        val tr = req.tracking ?: return
        if (req.isLive || !settings.autoSubtitles || subsTriedKey == req.key) return
        subsTriedKey = req.key
        fun isEs(l: String?) = l != null && (l.startsWith("es") || l.startsWith("spa"))
        val groups = p.currentTracks.groups
        val audioLangs = groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            .flatMap { g -> (0 until g.length).map { g.getTrackFormat(it).language } }
        val hasEsAudio = audioLangs.any(::isEs)
        val hasEsText = groups.filter { it.type == C.TRACK_TYPE_TEXT }
            .any { g -> (0 until g.length).any { isEs(g.getTrackFormat(it).language) } }
        if (hasEsAudio || hasEsText) return
        // Audio claramente en otro idioma: se activan. Si no se sabe el idioma, solo quedan disponibles.
        val select = audioLangs.isNotEmpty() && audioLangs.all { it != null && it != "und" && !isEs(it) }
        scope.launch {
            val url = subtitles.spanish(tr) ?: return@launch
            val cur = _player ?: return@launch
            if (_request.value?.key != req.key) return@launch
            externalSubs = url to select
            val pos = cur.currentPosition
            cur.setMediaSource(mediaSource(req, settings), pos)
            cur.prepare()
            if (select) {
                cur.trackSelectionParameters = cur.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage("es")
                    .build()
            }
        }
    }

    private fun ensureService() {
        // El servicio de sesión pasa a primer plano solo cuando hay reproducción
        runCatching { context.startService(Intent(context, PlaybackService::class.java)) }
    }

    fun updateStatus(block: (PlaybackStatus) -> PlaybackStatus) = _status.update(block)
}

/** Siguiente episodio: título para el botón y cómo conseguir su petición. */
class NextUp(val label: String, val load: suspend () -> PlaybackRequest?)
