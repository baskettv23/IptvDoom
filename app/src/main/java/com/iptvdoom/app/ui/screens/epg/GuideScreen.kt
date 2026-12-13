package com.iptvdoom.app.ui.screens.epg

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.repository.EpgRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.Program
import com.iptvdoom.app.domain.usecase.BuildPlaybackRequestUseCase
import com.iptvdoom.app.reminders.ReminderScheduler
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.ChannelLogo
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.formatTime
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class GuideViewModel @Inject constructor(
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val reminders: ReminderScheduler,
    private val settings: SettingsRepository,
    val buildRequest: BuildPlaybackRequestUseCase,
) : ViewModel() {

    private val _channels = MutableStateFlow<List<Channel>?>(null)
    val channelList: StateFlow<List<Channel>?> = _channels.asStateFlow()

    private val _selected = MutableStateFlow<Channel?>(null)
    val selected: StateFlow<Channel?> = _selected.asStateFlow()

    private val _programs = MutableStateFlow<List<Program>?>(null)
    val programs: StateFlow<List<Program>?> = _programs.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    val programCount = epg.programCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /** Claves "canal|inicio" con recordatorio activo. */
    val reminderKeys: StateFlow<Set<String>> = reminders.observeAll()
        .map { l -> l.map { "${it.channelKey}|${it.startTime}" }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    init { loadChannels() }

    private fun loadChannels() {
        viewModelScope.launch {
            val pid = settings.settings.first().activePlaylistId
            // Las guías enormes se limitan a 1500 canales para mantener la fluidez
            val list = channels.livePage(pid, 1500, 0)
            _channels.value = list
            if (_selected.value == null) list.firstOrNull()?.let { select(it) }
        }
    }

    fun select(c: Channel) {
        _selected.value = c
        _programs.value = null
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            _programs.value = epg.programs(c, now - 24 * 3600_000L, now + 3 * 24 * 3600_000L)
        }
    }

    fun refreshEpg(onResult: (String) -> Unit) {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            runCatching { epg.refreshAll() }
                .onSuccess { onResult("Guía actualizada: $it programas") }
                .onFailure { onResult(it.toUserMessage()) }
            _refreshing.value = false
            _selected.value?.let { select(it) }
        }
    }

    fun toggleReminder(c: Channel, p: Program, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val added = reminders.toggle(c.key, c.name, p.title, p.start)
            onResult(if (added) "Te avisaremos antes de que empiece «${p.title}»" else "Recordatorio eliminado")
        }
    }
}

private val dayFormat = SimpleDateFormat("EEE d MMM", Locale.forLanguageTag("es"))

/**
 * Guía EPG en dos paneles: canales a la izquierda y su programación a la
 * derecha. Programa en curso → ver; pasado con catch-up → ver en diferido;
 * futuro → recordatorio.
 */
@Composable
fun GuideScreen(main: MainViewModel) {
    val vm: GuideViewModel = hiltViewModel()
    val channels by vm.channelList.collectAsState()
    val selected by vm.selected.collectAsState()
    val programs by vm.programs.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val count by vm.programCount.collectAsState()
    val reminders by vm.reminderKeys.collectAsState()
    val context = LocalContext.current
    // En teléfono: primero la lista de canales, luego la programación
    var showSchedule by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) main.message("Sin permiso de notificaciones no se pueden mostrar recordatorios")
    }
    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Guía", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            Text("$count programas", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
            OutlinedButton(onClick = { vm.refreshEpg(main::message) }, enabled = !refreshing, modifier = Modifier.tvFocus()) {
                Icon(Icons.Default.Refresh, null); Text(if (refreshing) " Actualizando…" else " Actualizar EPG")
            }
        }
        if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())

        when {
            channels == null -> LoadingBox()
            channels!!.isEmpty() -> EmptyState("Sin canales", "Añade una lista con canales en vivo para ver la guía.")
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 700.dp
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        ChannelColumn(channels!!, selected, vm::select, Modifier.width(300.dp).fillMaxHeight())
                        ScheduleColumn(selected, programs, reminders, count, vm, main, ::ensureNotificationPermission, Modifier.weight(1f))
                    }
                } else if (!showSchedule || selected == null) {
                    ChannelColumn(channels!!, null, { vm.select(it); showSchedule = true }, Modifier.fillMaxSize())
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showSchedule = false }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Canales")
                            }
                            Text(selected!!.name, style = MaterialTheme.typography.titleLarge)
                        }
                        ScheduleColumn(selected, programs, reminders, count, vm, main, ::ensureNotificationPermission, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelColumn(list: List<Channel>, selected: Channel?, onSelect: (Channel) -> Unit, modifier: Modifier) {
    LazyColumn(modifier, contentPadding = PaddingValues(8.dp)) {
        items(list, key = { it.key }) { c ->
            val isSel = c.key == selected?.key
            val shape = RoundedCornerShape(10.dp)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp).tvFocus(shape, 1.02f).clip(shape)
                    .background(if (isSel) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onSelect(c) }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChannelLogo(c.logo, c.name, 36.dp)
                Text(c.name, Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ScheduleColumn(
    channel: Channel?, programs: List<Program>?, reminders: Set<String>, epgCount: Int,
    vm: GuideViewModel, main: MainViewModel, ensurePermission: () -> Unit, modifier: Modifier,
) {
    Box(modifier) {
        when {
            channel == null -> Unit
            programs == null -> LoadingBox()
            programs.isEmpty() -> EmptyState(
                "Sin programación",
                if (epgCount == 0) "Todavía no hay guía descargada. Pulsa «Actualizar EPG»."
                else "No hay datos de guía para este canal (revisa su tvg-id)."
            ) {
                Button(onClick = { main.open(channel) }, modifier = Modifier.tvFocus()) { Text("Ver canal") }
            }
            else -> {
                val now = System.currentTimeMillis()
                val liveIndex = programs.indexOfFirst { it.isLive(now) }.coerceAtLeast(0)
                val state = rememberLazyListState(initialFirstVisibleItemIndex = liveIndex)
                LaunchedEffect(channel.key) { state.scrollToItem(liveIndex) }
                val catchup = vm.buildRequest.supportsCatchup(channel)
                LazyColumn(state = state, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(programs) { p ->
                        ProgramRow(
                            p = p, now = now,
                            hasReminder = "${channel.key}|${p.start}" in reminders,
                            catchup = catchup,
                            onClick = {
                                when {
                                    p.isLive(now) -> main.open(channel)
                                    p.end <= now && catchup -> main.viewModelScopeLaunchCatchup(vm, channel, p)
                                    p.start > now -> { ensurePermission(); vm.toggleReminder(channel, p, main::message) }
                                    else -> main.message("Este canal no ofrece catch-up")
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Lanza un catch-up usando el caso de uso del ViewModel de la guía. */
private fun MainViewModel.viewModelScopeLaunchCatchup(vm: GuideViewModel, c: Channel, p: Program) {
    vm.viewModelScope.launch {
        val req = vm.buildRequest.forCatchup(c, p)
        if (req != null) play(req) else message("No se pudo construir el catch-up")
    }
}

@Composable
private fun ProgramRow(p: Program, now: Long, hasReminder: Boolean, catchup: Boolean, onClick: () -> Unit) {
    val live = p.isLive(now)
    val past = p.end <= now
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
            .background(if (live) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(92.dp)) {
            Text(formatTime(p.start), fontWeight = FontWeight.Bold)
            Text(dayFormat.format(Date(p.start)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Text(
                p.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (past && !catchup) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            p.description?.let {
                Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (live) LinearProgressIndicator(progress = { p.progress(now) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        val icon = when {
            live -> Icons.Default.PlayArrow
            past && catchup -> Icons.Default.History
            !past -> if (hasReminder) Icons.Default.NotificationsActive else Icons.Default.Notifications
            else -> null
        }
        if (icon != null) Icon(
            icon, null, Modifier.size(24.dp),
            tint = if (live || hasReminder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
