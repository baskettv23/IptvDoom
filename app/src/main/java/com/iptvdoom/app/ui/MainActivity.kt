package com.iptvdoom.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.iptvdoom.app.ui.intro.CinematicIntro
import com.iptvdoom.app.data.settings.AppSettings
import com.iptvdoom.app.ui.navigation.AppRoot
import com.iptvdoom.app.ui.theme.IptvDoomTheme
import dagger.hilt.android.AndroidEntryPoint
import com.iptvdoom.app.ui.components.isTv

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showLastCrash()
        if (isTv()) vm.cast.startReceiver()
        enableEdgeToEdge()
        setContent {
            val settings by vm.settings.collectAsState()
            val s = settings ?: AppSettings()
            // La intro se muestra una vez por arranque (no al girar la pantalla)
            var introPending by rememberSaveable { mutableStateOf(savedInstanceState == null) }
            IptvDoomTheme(theme = s.theme, animations = s.animations) {
                Box(Modifier.fillMaxSize()) {
                    // La app se compone y carga por debajo: la intro no bloquea el inicio
                    AppRoot(vm)
                    // "¿Quién está viendo?" al abrir, si hay más de un perfil
                    val profileList by vm.profiles.profiles.collectAsState()
                    val profilesReady by vm.profiles.ready.collectAsState()
                    var profileAsked by rememberSaveable { mutableStateOf(savedInstanceState != null) }
                    if (!introPending && profilesReady && !profileAsked && profileList.size > 1) {
                        com.iptvdoom.app.ui.screens.home.ProfilesScreen(vm.profiles, onDone = { profileAsked = true })
                    }
                    when {
                        !introPending -> Unit
                        // Ajustes aún cargando (milisegundos): negro para no mostrar un parpadeo
                        settings == null -> Box(Modifier.fillMaxSize().background(Color.Black))
                        settings?.showIntro == true -> CinematicIntro(onFinished = { introPending = false })
                        else -> LaunchedEffect(Unit) { introPending = false }
                    }
                }
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    // En la TV, mientras la app está abierta (también reproduciendo) se puede recibir del celular
    override fun onDestroy() {
        if (isFinishing) vm.cast.stopReceiver()
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_PLAY_KEY)?.let { vm.openByKey(it); return }
        if (intent.action == Intent.ACTION_VIEW) {
            intent.data?.let { vm.importFile(it); return }
        }
        vm.handleStartup()
    }

    companion object {
        const val EXTRA_PLAY_KEY = "play_key"
    }

    /** Muestra el error que cerró la app la última vez, con opción de compartirlo. */
    private fun showLastCrash() {
        val f = java.io.File(filesDir, com.iptvdoom.app.CRASH_FILE)
        if (!f.exists()) return
        val text = runCatching { f.readText() }.getOrDefault("")
        f.delete()
        if (text.isBlank()) return
        runCatching {
            android.app.AlertDialog.Builder(this)
                .setTitle("La app se cerró la última vez")
                .setMessage("Comparte este error para poder arreglarlo:\n\n" + text.take(1500))
                .setPositiveButton("Compartir") { _, _ ->
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
                    startActivity(android.content.Intent.createChooser(send, "Compartir error"))
                }
                .setNegativeButton("Cerrar", null)
                .show()
        }
    }
}
