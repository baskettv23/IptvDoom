package com.iptvdoom.app.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import com.iptvdoom.app.data.settings.AppSettings
import com.iptvdoom.app.ui.theme.IptvDoomTheme
import dagger.hilt.android.AndroidEntryPoint

/** Estado de la capa de controles, compartido entre la actividad (teclas) y Compose. */
class PlayerUiController {
    var controlsVisible by mutableStateOf(false)
    /** Hay un diálogo o panel abierto: las teclas las gestiona Compose. */
    var overlayOpen by mutableStateOf(false)
    var inPip by mutableStateOf(false)
    var lastInteraction by mutableLongStateOf(System.currentTimeMillis())
    /** Botón flotante activo ("Saltar intro", "Siguiente episodio"): OK lo pulsa. */
    var assist by mutableStateOf<(() -> Unit)?>(null)

    fun show() { controlsVisible = true; touch() }
    fun hide() { controlsVisible = false }
    fun touch() { lastInteraction = System.currentTimeMillis() }
}

/**
 * Actividad del reproductor. Separada de la principal para que el modo
 * picture-in-picture solo muestre el vídeo. Gestiona las teclas del mando:
 * arriba/abajo cambian de canal, izquierda/derecha buscan, OK muestra controles.
 */
@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {

    private val vm: PlayerViewModel by viewModels()
    private val ui = PlayerUiController()

    private val pipSupported by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    private val currentSettings: AppSettings get() = vm.settings.value ?: AppSettings()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (vm.manager.request.value == null) {
            // El proceso se recreó sin nada que reproducir
            finish(); return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        setContent {
            val settings by vm.settings.collectAsState()
            IptvDoomTheme(theme = settings?.theme ?: AppSettings().theme, animations = settings?.animations ?: true) {
                PlayerScreen(
                    vm = vm,
                    ui = ui,
                    pipSupported = pipSupported,
                    onEnterPip = { enterPip() },
                    onExit = { exitPlayer() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        updatePipParams()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun exitPlayer() {
        vm.manager.stop()
        finish()
    }

    // ------------------------------------------------------------------
    // Picture-in-picture
    // ------------------------------------------------------------------

    private fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= 31) {
            b.setAutoEnterEnabled(currentSettings.autoPip)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun updatePipParams() {
        if (pipSupported) runCatching { setPictureInPictureParams(pipParams()) }
    }

    fun enterPip() {
        if (!pipSupported) return
        ui.hide()
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // En Android 12+ lo hace el sistema con setAutoEnterEnabled
        if (Build.VERSION.SDK_INT < 31 && currentSettings.autoPip &&
            vm.manager.playerOrNull?.isPlaying == true
        ) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        ui.inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) ui.hide()
        // Si se cierra la ventana PiP (la actividad queda en segundo plano), detener
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            exitPlayer()
        }
    }

    override fun onStop() {
        super.onStop()
        val inPip = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode
        if (!inPip && !isFinishing && !currentSettings.backgroundPlayback) {
            vm.manager.playerOrNull?.pause()
        }
    }

    // ------------------------------------------------------------------
    // Mando a distancia
    // ------------------------------------------------------------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val player = vm.manager.playerOrNull
        val live = vm.request.value?.isLive == true

        // Teclas multimedia: siempre activas
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                player?.let { if (it.isPlaying) it.pause() else it.play() }; ui.show(); return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { player?.play(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { player?.pause(); ui.show(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { player?.seekForward(); ui.show(); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { player?.seekBack(); ui.show(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (vm.manager.nextUp.value != null) vm.manager.playNext() else vm.manager.zap(+1); return true
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                vm.manager.zap(+1); return true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                vm.manager.zap(-1); return true
            }
        }

        if (ui.controlsVisible || ui.overlayOpen) {
            ui.touch() // Compose gestiona la navegación por los controles
            return super.onKeyDown(keyCode, event)
        }

        // Controles ocultos: atajos de zapping y búsqueda
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { if (live) vm.manager.zap(+1) else ui.show(); true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (live) vm.manager.zap(-1) else ui.show(); true }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (player?.isCurrentMediaItemSeekable == true) player.seekBack() else ui.show(); true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (player?.isCurrentMediaItemSeekable == true) player.seekForward() else ui.show(); true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                ui.assist?.let { it(); true } ?: run { ui.show(); true }
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { ui.show(); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(
                Intent(context, PlayerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
    }
}
