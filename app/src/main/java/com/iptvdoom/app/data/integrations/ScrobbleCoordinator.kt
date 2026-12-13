package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.domain.integrations.ScrobbleAction
import com.iptvdoom.app.domain.integrations.TrackedItem
import com.iptvdoom.app.domain.integrations.TrackingService
import com.iptvdoom.app.util.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Puente entre el reproductor y el servicio de seguimiento. El reproductor
 * solo avisa de inicio/pausa/fin; aquí se decide si hay algo que registrar.
 * Los fallos nunca interrumpen la reproducción: quedan en [lastStatus].
 */
@Singleton
class ScrobbleCoordinator @Inject constructor(private val tracking: TrackingService) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex() // mantiene el orden start → pause → stop
    private var current: TrackedItem? = null

    private val _lastStatus = MutableStateFlow<String?>(null)
    val lastStatus: StateFlow<String?> = _lastStatus.asStateFlow()

    fun onPlay(item: TrackedItem?, progress: Float) {
        current = item
        if (item != null) send(ScrobbleAction.START, item, progress)
    }

    fun onPause(progress: Float) { current?.let { send(ScrobbleAction.PAUSE, it, progress) } }

    /** Con ≥80 % Trakt lo marca como visto; por debajo guarda el progreso. */
    fun onStop(progress: Float) {
        current?.let { send(ScrobbleAction.STOP, it, progress) }
        current = null
    }

    private fun send(action: ScrobbleAction, item: TrackedItem, progress: Float) {
        scope.launch {
            lock.withLock {
                if (!tracking.isConnected()) return@withLock
                runCatching { tracking.scrobble(action, item, progress) }
                    .onSuccess { _lastStatus.value = "${tracking.id.label}: ${action.name.lowercase()} «${titleOf(item)}»" }
                    .onFailure { _lastStatus.value = it.toUserMessage() }
            }
        }
    }

    private fun titleOf(i: TrackedItem) = when (i) {
        is TrackedItem.Movie -> i.title
        is TrackedItem.Episode -> "${i.title} ${i.season}x${i.number}"
    }
}
