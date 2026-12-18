package com.iptvdoom.app.ui

import com.iptvdoom.app.domain.model.AdultFilter

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.update.AppUpdater
import com.iptvdoom.app.data.update.ReleaseInfo
import com.iptvdoom.app.data.update.UpdateState
import com.iptvdoom.app.data.repository.ParentalRepository
import com.iptvdoom.app.data.repository.PlaylistRepository
import com.iptvdoom.app.data.settings.AppSettings
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.player.PlayerManager
import com.iptvdoom.app.util.NetworkMonitor
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel as KChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Eventos de un solo uso hacia la actividad. */
sealed interface UiEvent {
    data object OpenPlayer : UiEvent
    data class OpenSeries(val key: String) : UiEvent
    data class OpenMovie(val key: String) : UiEvent
    data class Message(val text: String) : UiEvent
}

/**
 * ViewModel a nivel de actividad: ajustes globales, red, mensajes y el
 * punto único para reproducir (que aplica el control parental).
 */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val settingsRepo: SettingsRepository,
    private val playlists: PlaylistRepository,
    private val channels: ChannelRepository,
    private val parental: ParentalRepository,
    private val player: PlayerManager,
    private val updater: AppUpdater,
    network: NetworkMonitor,
    val cast: com.iptvdoom.app.data.cast.CastService,
    val profiles: com.iptvdoom.app.data.profiles.ProfileRepository,
) : ViewModel() {

    /** Estado del actualizador (diálogo global). */
    val update: StateFlow<UpdateState> = updater.state

    init {
        // Comprobación silenciosa al abrir: solo avisa si hay versión nueva
        viewModelScope.launch { updater.check(silent = true) }
        // Lo que manda un celular con "Enviar a la TV" se reproduce aquí
        viewModelScope.launch {
            cast.incoming.collect { req ->
                message("📲 Recibido del celular: ${req.title}")
                play(req)
            }
        }
    }

    /** Envía la petición a una TV (lado celular). */
    fun sendToTv(target: com.iptvdoom.app.data.cast.CastTarget, req: PlaybackRequest) {
        viewModelScope.launch {
            runCatching { cast.send(target, req) }
                .onSuccess { message("Enviado a ${target.name} ▶") }
                .onFailure { message(it.toUserMessage()) }
        }
    }

    /** Reanuda algo de "Continuar viendo". */
    fun resume(item: com.iptvdoom.app.data.profiles.ContinueItem) = play(item.request)

    fun checkUpdate() { viewModelScope.launch { updater.check(silent = false) } }
    fun downloadUpdate(release: ReleaseInfo) { viewModelScope.launch { updater.download(release) } }
    fun dismissUpdate() = updater.reset()
    fun updatePermissionGranted() = updater.permissionGranted()
    fun installIntent(file: java.io.File) = updater.installIntent(file)
    fun permissionIntent() = updater.permissionIntent()


    val settings: StateFlow<AppSettings?> =
        settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val online: StateFlow<Boolean> = network.online.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val hasPlaylists: StateFlow<Boolean?> = playlists.observePlaylists()
        .map<List<com.iptvdoom.app.domain.model.Playlist>, Boolean?> { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _events = KChannel<UiEvent>(KChannel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** Reproducción pendiente de introducir el PIN. */
    private val _pinRequest = MutableStateFlow<(() -> Unit)?>(null)
    val pinRequest: StateFlow<(() -> Unit)?> = _pinRequest.asStateFlow()

    private var startupHandled = false

    fun message(text: String) { _events.trySend(UiEvent.Message(text)) }

    // ------------------------------------------------------------------
    // Reproducción con control parental
    // ------------------------------------------------------------------

    fun open(channel: Channel) {
        viewModelScope.launch {
            withParentalCheck(channel.playlistId, channel.group, channel.name) {
                if (channel.type == ContentType.SERIES && (channel.seriesId != null || com.iptvdoom.app.domain.usecase.M3uSeries.isGroupKey(channel.key))) {
                    _events.trySend(UiEvent.OpenSeries(channel.key))
                } else if (channel.type == ContentType.MOVIE) {
                    _events.trySend(UiEvent.OpenMovie(channel.key)) // ficha con TMDb/OMDb
                } else {
                    player.playChannel(channel)
                    _events.trySend(UiEvent.OpenPlayer)
                }
            }
        }
    }

    fun play(request: PlaybackRequest) {
        viewModelScope.launch {
            withParentalCheck(request.playlistId, request.group, request.title) {
                player.play(request)
                _events.trySend(UiEvent.OpenPlayer)
            }
        }
    }

    private suspend fun withParentalCheck(playlistId: Long, group: String?, name: String?, action: () -> Unit) {
        val s = settingsRepo.current()
        val adult = s.blockAdult && (AdultFilter.isAdult(group) || AdultFilter.isAdult(name))
        // Perfil infantil: lo adulto no se abre nunca, haya o no PIN
        if (profiles.active.value?.kids == true && (AdultFilter.isAdult(group) || AdultFilter.isAdult(name))) {
            message("🔒 No disponible en el perfil infantil")
            return
        }
        val locked = s.parentalEnabled && !parental.unlockedThisSession &&
            (adult || (group != null && channels.isGroupLocked(playlistId, group)))
        if (locked) _pinRequest.value = action else action()
    }

    /** Pide el PIN (si hay control parental y no se desbloqueó) antes de [action]. */
    fun requirePin(action: () -> Unit) {
        viewModelScope.launch {
            val s = settingsRepo.current()
            if (s.parentalEnabled && !parental.unlockedThisSession) _pinRequest.value = action else action()
        }
    }

    suspend fun verifyPin(pin: String) = parental.verify(pin)

    fun pinAccepted() {
        val action = _pinRequest.value
        _pinRequest.value = null
        action?.invoke()
    }

    fun pinDismissed() { _pinRequest.value = null }

    fun isUnlocked() = parental.unlockedThisSession

    // ------------------------------------------------------------------
    // Arranque e intents
    // ------------------------------------------------------------------

    /** Abrir el último canal al iniciar (si está activado). */
    fun handleStartup() {
        if (startupHandled) return
        startupHandled = true
        viewModelScope.launch {
            if (!settingsRepo.current().openLastChannel) return@launch
            val last = channels.lastWatched() ?: return@launch
            val c = channels.get(last.channelKey) ?: return@launch
            if (c.type == ContentType.LIVE) open(c)
        }
    }

    /** Abre un canal por su clave (desde una notificación de recordatorio). */
    fun openByKey(key: String) {
        viewModelScope.launch { channels.get(key)?.let { open(it) } }
    }

    /** Importa un .m3u abierto desde otra app. */
    fun importFile(uri: Uri) {
        viewModelScope.launch {
            message("Importando lista…")
            runCatching { playlists.addM3uFile("", uri) {} }
                .onSuccess { message("Lista importada") }
                .onFailure { message(it.toUserMessage()) }
        }
    }
}
