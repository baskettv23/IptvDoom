package com.iptvdoom.app.ui.screens.recordings

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.RecordingEntity
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.recording.RecordingManager
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.formatDuration
import com.iptvdoom.app.ui.components.tvFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class RecordingsViewModel @Inject constructor(
    db: AppDatabase,
    val manager: RecordingManager,
) : ViewModel() {
    private val dao = db.recordingDao()
    val recordings = dao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun delete(r: RecordingEntity) {
        viewModelScope.launch {
            runCatching { File(r.filePath).delete() }
            dao.delete(r.id)
        }
    }
}

private val dateFmt = SimpleDateFormat("d MMM yyyy HH:mm", Locale.forLanguageTag("es"))

@Composable
fun RecordingsScreen(main: MainViewModel) {
    val vm: RecordingsViewModel = hiltViewModel()
    val list by vm.recordings.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Text("Grabaciones", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
        if (list.isEmpty()) {
            EmptyState("Sin grabaciones", "Durante un directo pulsa el botón ● para grabar (si la fuente lo permite).")
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { r ->
                val shape = RoundedCornerShape(12.dp)
                val recording = r.status == "RECORDING"
                Row(
                    Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable(enabled = r.status == "DONE") {
                            main.play(
                                PlaybackRequest(
                                    key = "rec:${r.id}", title = r.channelName,
                                    url = Uri.fromFile(File(r.filePath)).toString(), logo = null,
                                    isLive = false, userAgent = null, referrer = null,
                                    playlistId = -1, group = null, subtitle = "Grabación",
                                )
                            )
                        }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (recording) Icons.Default.FiberManualRecord else Icons.Default.PlayArrow, null,
                        tint = if (recording) Color.Red else MaterialTheme.colorScheme.primary,
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(r.channelName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val dur = (r.endedAt ?: System.currentTimeMillis()) - r.startedAt
                        Text(
                            "${dateFmt.format(Date(r.startedAt))} · ${formatDuration(dur)} · ${r.sizeBytes / (1024 * 1024)} MB" +
                                (r.error?.let { " · $it" } ?: ""),
                            color = if (r.status == "FAILED") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (recording) IconButton(onClick = { vm.manager.stop() }) { Icon(Icons.Default.Stop, "Detener") }
                    else IconButton(onClick = { vm.delete(r) }) { Icon(Icons.Default.Delete, "Borrar") }
                }
            }
        }
    }
}
