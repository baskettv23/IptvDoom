package com.iptvdoom.app.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.repository.EpgRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.NowNext
import com.iptvdoom.app.recording.RecordingManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    val manager: PlayerManager,
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val recordings: RecordingManager,
    settingsRepo: SettingsRepository,
) : ViewModel() {

    val request = manager.request
    val status = manager.status
    val resumedFrom = manager.resumedFrom
    val settings = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _nowNext = MutableStateFlow(NowNext(null, null))
    val nowNext: StateFlow<NowNext> = _nowNext.asStateFlow()

    private val _currentChannel = MutableStateFlow<Channel?>(null)
    val currentChannel: StateFlow<Channel?> = _currentChannel.asStateFlow()

    val isFavorite: StateFlow<Boolean> = combine(request, channels.favoriteKeys()) { r, keys ->
        r != null && r.key in keys
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val isRecording: StateFlow<Boolean> = combine(request, recordings.activeUrl) { r, url ->
        r != null && url == r.url
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val anyRecording = recordings.activeUrl

    init {
        // Al cambiar de canal, cargar su ficha y el programa actual/siguiente
        viewModelScope.launch {
            request.filterNotNull().collect { r ->
                val c = channels.get(r.key)
                _currentChannel.value = c
                _nowNext.value = if (c != null && r.isLive) epg.nowNext(c) else NowNext(null, null)
            }
        }
    }

    fun toggleFavorite() {
        val r = request.value ?: return
        viewModelScope.launch { channels.toggleFavorite(r.key) }
    }

    fun toggleRecording() {
        val r = request.value ?: return
        if (isRecording.value) recordings.stop()
        else recordings.start(r.url, r.title, r.userAgent, r.referrer)
    }

    fun zapList(): List<Channel> = manager.currentZapList()
}
