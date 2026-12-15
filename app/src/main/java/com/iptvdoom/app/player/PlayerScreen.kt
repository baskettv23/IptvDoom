package com.iptvdoom.app.player

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.iptvdoom.app.ui.components.ChannelLogo
import com.iptvdoom.app.ui.components.formatDuration
import com.iptvdoom.app.ui.components.formatTime
import com.iptvdoom.app.ui.components.tvFocus
import kotlinx.coroutines.delay

private enum class Sheet { NONE, AUDIO, SUBTITLES, QUALITY, SPEED, CHANNELS }

private val resizeModes = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT to "Ajustar",
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Zoom",
    AspectRatioFrameLayout.RESIZE_MODE_FILL to "Estirar",
)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    vm: PlayerViewModel,
    ui: PlayerUiController,
    pipSupported: Boolean,
    onEnterPip: () -> Unit,
    onExit: () -> Unit,
) {
    val player by vm.manager.playerFlow.collectAsState()
    val request by vm.request.collectAsState()
    val status by vm.status.collectAsState()
    val resumedFrom by vm.resumedFrom.collectAsState()
    val nowNext by vm.nowNext.collectAsState()
    val isFav by vm.isFavorite.collectAsState()
    val recording by vm.isRecording.collectAsState()

    var resizeIndex by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var resizeToast by remember { mutableStateOf<String?>(null) }

    // Atrás: cierra panel → oculta controles → sale del reproductor
    BackHandler {
        when {
            sheet != Sheet.NONE -> { sheet = Sheet.NONE; ui.overlayOpen = false }
            ui.controlsVisible -> ui.hide()
            else -> onExit()
        }
    }

    // Ocultar controles tras 5 s sin actividad
    LaunchedEffect(ui.controlsVisible, ui.lastInteraction, sheet) {
        if (ui.controlsVisible && sheet == Sheet.NONE) {
            delay(5000)
            ui.hide()
        }
    }
    LaunchedEffect(resizeToast) { if (resizeToast != null) { delay(1500); resizeToast = null } }

    fun openSheet(s: Sheet) { sheet = s; ui.overlayOpen = s != Sheet.NONE }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    if (ui.controlsVisible) ui.hide() else ui.show()
                })
            }
    ) {
        // Vista de vídeo (incluye subtítulos)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    keepScreenOn = true
                    isFocusable = false
                }
            },
            update = { view ->
                view.player = player
                view.resizeMode = resizeModes[resizeIndex].first
            },
        )

        // Estados de carga y error
        StatusOverlay(
            status = status,
            isLive = request?.isLive == true,
            hideSpinner = ui.inPip,
            onRetry = { vm.manager.retryNow() },
            onNext = { vm.manager.zap(+1) },
            onExit = onExit,
        )

        // Aviso de reanudación VOD
        if (resumedFrom != null && !ui.inPip) {
            ResumeChip(resumedFrom!!, onRestart = { vm.manager.restartFromBeginning() })
        }

        // Saltar intro / siguiente episodio
        if (!ui.inPip && request?.isLive == false) EpisodeAssist(vm, ui, player, request!!)

        resizeToast?.let {
            Surface(
                Modifier.align(Alignment.Center), shape = RoundedCornerShape(12.dp),
                color = Color.Black.copy(alpha = 0.7f)
            ) { Text(it, Modifier.padding(16.dp), color = Color.White) }
        }

        // Controles
        AnimatedVisibility(
            visible = ui.controlsVisible && !ui.inPip && sheet == Sheet.NONE,
            enter = fadeIn(), exit = fadeOut(),
        ) {
            val p = player
            if (p != null) {
                ControlsOverlay(
                    player = p,
                    title = request?.title.orEmpty(),
                    logo = request?.logo,
                    isLive = request?.isLive == true,
                    nowTitle = nowNext.now?.let { "${formatTime(it.start)}–${formatTime(it.end)}  ${it.title}" },
                    nowProgress = nowNext.now?.progress(),
                    nextTitle = nowNext.next?.let { "A continuación ${formatTime(it.start)}: ${it.title}" },
                    isFavorite = isFav,
                    isRecording = recording,
                    pipSupported = pipSupported,
                    onBack = onExit,
                    onFavorite = { vm.toggleFavorite(); ui.touch() },
                    onRecord = { vm.toggleRecording(); ui.touch() },
                    onZap = { vm.manager.zap(it); ui.touch() },
                    onGoLive = { vm.manager.goLive(); ui.touch() },
                    onSheet = { openSheet(it) },
                    onResize = {
                        resizeIndex = (resizeIndex + 1) % resizeModes.size
                        resizeToast = resizeModes[resizeIndex].second
                        ui.touch()
                    },
                    onPip = onEnterPip,
                    onInteraction = { ui.touch() },
                )
            }
        }

        // Panel lateral con la lista de canales (zapping visual)
        AnimatedVisibility(
            visible = sheet == Sheet.CHANNELS,
            enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it },
        ) {
            ChannelPanel(
                vm = vm,
                currentKey = request?.key,
                onPick = { c -> vm.manager.playChannel(c); openSheet(Sheet.NONE) },
            )
        }

        val p = player
        if (p != null) when (sheet) {
            Sheet.AUDIO -> TrackDialog("Audio", p, C.TRACK_TYPE_AUDIO, allowOff = false, autoLabel = null) { openSheet(Sheet.NONE) }
            Sheet.SUBTITLES -> TrackDialog("Subtítulos", p, C.TRACK_TYPE_TEXT, allowOff = true, autoLabel = null) { openSheet(Sheet.NONE) }
            Sheet.QUALITY -> TrackDialog("Calidad", p, C.TRACK_TYPE_VIDEO, allowOff = false, autoLabel = "Automática (adaptativa)") { openSheet(Sheet.NONE) }
            Sheet.SPEED -> SpeedDialog(p) { openSheet(Sheet.NONE) }
            else -> Unit
        }
    }
}

@Composable
private fun StatusOverlay(
    status: PlaybackStatus, isLive: Boolean, hideSpinner: Boolean,
    onRetry: () -> Unit, onNext: () -> Unit, onExit: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (status) {
            PlaybackStatus.Loading -> if (!hideSpinner) CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            is PlaybackStatus.Retrying -> MessageCard(
                icon = Icons.Default.Refresh,
                title = "Reintentando (${status.attempt}/${status.max})…",
                message = status.message,
            ) { CircularProgressIndicator(Modifier.size(24.dp)) }
            PlaybackStatus.Offline -> MessageCard(
                icon = Icons.Default.WifiOff,
                title = "Sin conexión",
                message = "Se reanudará automáticamente cuando vuelva la red.",
            ) {}
            is PlaybackStatus.Failed -> {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                MessageCard(
                    icon = Icons.Default.WifiOff,
                    title = "No se pudo reproducir",
                    message = status.message,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRetry, modifier = Modifier.focusRequester(focus)) { Text("Reintentar") }
                        if (isLive) OutlinedButton(onClick = onNext) { Text("Siguiente canal") }
                        TextButton(onClick = onExit) { Text("Salir") }
                    }
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun MessageCard(icon: ImageVector, title: String, message: String, actions: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        modifier = Modifier.padding(24.dp),
    ) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
            Text(
                message, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
            actions()
        }
    }
}

@Composable
private fun ResumeChip(position: Long, onRestart: () -> Unit) {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(position) { delay(8000); visible = false }
    if (!visible) return
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.BottomStart) {
        Surface(shape = RoundedCornerShape(24.dp), color = Color.Black.copy(alpha = 0.75f)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Reanudado en ${formatDuration(position)}", color = Color.White)
                TextButton(onClick = { onRestart(); visible = false }) { Text("Empezar desde el inicio") }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ControlsOverlay(
    player: Player,
    title: String,
    logo: String?,
    isLive: Boolean,
    nowTitle: String?,
    nowProgress: Float?,
    nextTitle: String?,
    isFavorite: Boolean,
    isRecording: Boolean,
    pipSupported: Boolean,
    onBack: () -> Unit,
    onFavorite: () -> Unit,
    onRecord: () -> Unit,
    onZap: (Int) -> Unit,
    onGoLive: () -> Unit,
    onSheet: (Sheet) -> Unit,
    onResize: () -> Unit,
    onPip: () -> Unit,
    onInteraction: () -> Unit,
) {
    // Posición sondeada cada 500 ms (Player no expone un Flow)
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var seekable by remember { mutableStateOf(false) }
    var liveOffset by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            playing = player.isPlaying
            seekable = player.isCurrentMediaItemSeekable
            liveOffset = player.currentLiveOffset.takeIf { it != C.TIME_UNSET } ?: 0L
            delay(500)
        }
    }

    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { playFocus.requestFocus() } }

    Box(Modifier.fillMaxSize()) {
        // Degradados para legibilidad
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.35f).align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
        )
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.4f).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
        )

        // --- Barra superior ---
        Row(
            Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CtrlButton(Icons.AutoMirrored.Filled.ArrowBack, "Salir", onBack)
            Spacer(Modifier.width(8.dp))
            ChannelLogo(logo, title, size = 44.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (nowTitle != null) Text(nowTitle, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (nowProgress != null) LinearProgressIndicator(
                    progress = { nowProgress }, modifier = Modifier.width(220.dp).padding(top = 4.dp),
                    color = MaterialTheme.colorScheme.primary, trackColor = Color.White.copy(alpha = 0.2f),
                )
                if (nextTitle != null) Text(nextTitle, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CtrlButton(if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favorito", onFavorite,
                tint = if (isFavorite) MaterialTheme.colorScheme.primary else Color.White)
            if (isLive) {
                // Grabaciones quitadas del menú: solo se muestra para detener una grabación en curso
                if (isRecording) CtrlButton(Icons.Default.FiberManualRecord, "Detener grabación", onRecord, tint = Color.Red)
                CtrlButton(Icons.AutoMirrored.Filled.List, "Canales", { onSheet(Sheet.CHANNELS) })
            }
            CtrlButton(Icons.Default.Audiotrack, "Audio", { onSheet(Sheet.AUDIO) })
            CtrlButton(Icons.Default.Subtitles, "Subtítulos", { onSheet(Sheet.SUBTITLES) })
            CtrlButton(Icons.Default.HighQuality, "Calidad", { onSheet(Sheet.QUALITY) })
            if (!isLive) CtrlButton(Icons.Default.Speed, "Velocidad", { onSheet(Sheet.SPEED) })
            CtrlButton(Icons.Default.AspectRatio, "Formato", onResize)
            if (pipSupported) CtrlButton(Icons.Default.PictureInPictureAlt, "Imagen en imagen", onPip)
        }

        // --- Botones centrales ---
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isLive) CtrlButton(Icons.Default.SkipPrevious, "Canal anterior", { onZap(-1) }, big = true)
            else CtrlButton(Icons.Default.FastRewind, "Retroceder 10 s", { player.seekBack(); onInteraction() }, big = true)

            FilledIconButton(
                onClick = { if (player.isPlaying) player.pause() else player.play(); onInteraction() },
                modifier = Modifier.size(72.dp).focusRequester(playFocus).tvFocus(CircleShape),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir/Pausa", Modifier.size(40.dp))
            }

            if (isLive) CtrlButton(Icons.Default.SkipNext, "Canal siguiente", { onZap(+1) }, big = true)
            else CtrlButton(Icons.Default.FastForward, "Avanzar 10 s", { player.seekForward(); onInteraction() }, big = true)
        }

        // --- Barra inferior: progreso / timeshift ---
        Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 16.dp)) {
            if (seekable && duration > 0) {
                var dragging by remember { mutableStateOf(false) }
                var dragValue by remember { mutableFloatStateOf(0f) }
                Slider(
                    value = if (dragging) dragValue else (position.toFloat() / duration).coerceIn(0f, 1f),
                    onValueChange = { dragging = true; dragValue = it; onInteraction() },
                    onValueChangeFinished = {
                        player.seekTo((dragValue * duration).toLong()); dragging = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.tvFocus(RoundedCornerShape(8.dp), 1f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isLive) {
                    // En directo con ventana DVR se puede pausar y volver atrás (timeshift)
                    val behind = seekable && liveOffset > 15_000
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (behind) Color.Gray else Color.Red,
                    ) {
                        Text(
                            if (behind) "DIFERIDO -${formatDuration(liveOffset)}" else "EN VIVO",
                            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            color = Color.White, fontWeight = FontWeight.Bold,
                        )
                    }
                    if (behind) TextButton(onClick = onGoLive) { Text("Ir al directo") }
                } else {
                    Text("${formatDuration(position)} / ${formatDuration(duration)}", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun CtrlButton(
    icon: ImageVector, description: String, onClick: () -> Unit,
    tint: Color = Color.White, big: Boolean = false,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(if (big) 56.dp else 44.dp).tvFocus(CircleShape, 1.15f),
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(if (big) 36.dp else 24.dp))
    }
}

/** Diálogo para elegir pista de audio, subtítulos o calidad. */
@Composable
private fun TrackDialog(
    title: String, player: Player, type: Int, allowOff: Boolean, autoLabel: String?,
    onDismiss: () -> Unit,
) {
    val options = remember(player.currentTracks) { Tracks.options(player, type) }
    val disabled = Tracks.isDisabled(player, type)
    val hasOverride = player.trackSelectionParameters.overrides.keys.any { it.type == type }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn {
                if (autoLabel != null) item {
                    OptionRow(autoLabel, selected = !hasOverride && !disabled) { Tracks.auto(player, type); onDismiss() }
                }
                if (allowOff) item {
                    OptionRow("Desactivados", selected = disabled) { Tracks.disable(player, type); onDismiss() }
                }
                if (options.isEmpty()) item {
                    Text("No hay pistas disponibles para esta emisión.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                itemsIndexed(options) { _, o ->
                    OptionRow(o.label, selected = o.selected && !disabled && (autoLabel == null || hasOverride)) {
                        Tracks.select(player, o); onDismiss()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun SpeedDialog(player: Player, onDismiss: () -> Unit) {
    val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Velocidad") },
        text = {
            LazyColumn {
                itemsIndexed(speeds) { _, s ->
                    OptionRow(if (s == 1f) "Normal" else "${s}x", selected = player.playbackParameters.speed == s) {
                        player.setPlaybackSpeed(s); onDismiss()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(8.dp), 1.02f).clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 8.dp))
    }
}

/** Lista lateral de canales del grupo actual. */
@Composable
private fun ChannelPanel(vm: PlayerViewModel, currentKey: String?, onPick: (com.iptvdoom.app.domain.model.Channel) -> Unit) {
    val list = remember { vm.zapList() }
    val start = list.indexOfFirst { it.key == currentKey }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (start - 3).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
    Surface(
        Modifier.fillMaxHeight().width(340.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
    ) {
        LazyColumn(state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
            item { Text("Canales", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(8.dp)) }
            itemsIndexed(list, key = { _, c -> c.key }) { i, c ->
                val current = c.key == currentKey
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .then(if (i == start) Modifier.focusRequester(focus) else Modifier)
                        .tvFocus(RoundedCornerShape(10.dp), 1.02f)
                        .background(
                            if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent,
                            RoundedCornerShape(10.dp)
                        )
                        .clickable { onPick(c) }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${i + 1}", Modifier.width(36.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ChannelLogo(c.logo, c.name, size = 36.dp)
                    Text(c.name, Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * Botones flotantes de series: "Saltar intro" al principio de un episodio y
 * "Siguiente episodio" con cuenta regresiva al acercarse los créditos.
 * Con el mando, OK pulsa el botón visible.
 */
@Composable
private fun EpisodeAssist(vm: PlayerViewModel, ui: PlayerUiController, player: Player?, request: com.iptvdoom.app.domain.model.PlaybackRequest) {
    val settings by vm.settings.collectAsState()
    val next by vm.manager.nextUp.collectAsState()
    val s = settings ?: return
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var introDone by remember(request.key) { mutableStateOf(false) }
    var nextDismissed by remember(request.key) { mutableStateOf(false) }
    LaunchedEffect(player, request.key) {
        while (true) {
            player?.let { p -> pos = p.currentPosition; dur = p.duration.takeIf { it > 0 } ?: 0L }
            delay(500)
        }
    }
    val isEpisode = request.tracking is com.iptvdoom.app.domain.integrations.TrackedItem.Episode ||
        request.key.contains(":E:") || next != null
    val showIntro = s.skipIntroButton && isEpisode && !introDone && dur > 10 * 60_000L &&
        pos in 15_000L..minOf(6 * 60_000L, dur / 5)
    val remaining = dur - pos
    val creditsZone = dur > 0 && remaining in 1L..maxOf(45_000L, dur / 25)
    val showNext = next != null && creditsZone && !nextDismissed

    // Lo que hace OK del mando cuando los controles están ocultos
    DisposableEffect(showIntro, showNext) {
        ui.assist = when {
            showNext -> ({ vm.manager.playNext() })
            showIntro -> ({ player?.let { it.seekTo(it.currentPosition + 85_000L) }; introDone = true })
            else -> null
        }
        onDispose { ui.assist = null }
    }

    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 90.dp), contentAlignment = Alignment.BottomEnd) {
        when {
            showNext -> {
                // Cuenta regresiva de 10 s si el paso automático está activo
                var left by remember(request.key) { mutableIntStateOf(10) }
                if (s.autoNextEpisode) LaunchedEffect(request.key) {
                    while (left > 0) { delay(1000); left-- }
                    vm.manager.playNext()
                }
                Surface(shape = RoundedCornerShape(16.dp), color = Color.Black.copy(alpha = 0.82f)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Siguiente episodio", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge)
                        Text(next!!.label, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { vm.manager.playNext() }) {
                                Text(if (s.autoNextEpisode) "▶ Ver ahora ($left)" else "▶ Ver ahora  (OK)")
                            }
                            TextButton(onClick = { nextDismissed = true }) { Text("Ver créditos", color = Color.White) }
                        }
                    }
                }
            }
            showIntro -> Button(
                onClick = { player?.let { it.seekTo(it.currentPosition + 85_000L) }; introDone = true },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.92f), contentColor = Color.Black),
            ) { Text("⏭  Saltar intro  (OK)") }
        }
    }
}
