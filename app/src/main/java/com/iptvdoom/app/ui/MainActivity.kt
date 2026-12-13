package com.iptvdoom.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.iptvdoom.app.data.settings.AppSettings
import com.iptvdoom.app.ui.navigation.AppRoot
import com.iptvdoom.app.ui.theme.IptvDoomTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by vm.settings.collectAsState()
            val s = settings ?: AppSettings()
            IptvDoomTheme(theme = s.theme, animations = s.animations) {
                AppRoot(vm)
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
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
}
