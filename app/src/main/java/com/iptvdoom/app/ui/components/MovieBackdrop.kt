package com.iptvdoom.app.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.iptvdoom.app.data.integrations.tmdb.BackdropRepository
import com.iptvdoom.app.ui.theme.LocalAnimations
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.random.Random

@HiltViewModel
class BackdropViewModel @Inject constructor(private val repo: BackdropRepository) : ViewModel() {
    private val _urls = MutableStateFlow<List<String>>(emptyList())
    val urls: StateFlow<List<String>> = _urls.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            // Reintenta un par de veces: al primer arranque puede no haber lista ni red aún
            repeat(3) {
                val l = runCatching { repo.urls() }.getOrDefault(emptyList())
                if (l.isNotEmpty()) { _urls.value = l; return@launch }
                delay(20_000)
            }
        }
    }
}

/**
 * Fondo de películas que cambia solo cada [intervalMs] con un fundido y un
 * zoom lento (si las animaciones están activadas). Lleva un velo oscuro para
 * que los textos se lean bien encima.
 */
@Composable
fun MovieBackdrop(intervalMs: Long = 15_000) {
    val vm: BackdropViewModel = hiltViewModel()
    val urls by vm.urls.collectAsState()
    val context = LocalContext.current
    val animations = LocalAnimations.current
    val bg = MaterialTheme.colorScheme.background
    var current by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(urls) {
        if (urls.isEmpty()) return@LaunchedEffect
        var index = Random.nextInt(urls.size)
        while (true) {
            val url = urls[index]
            // Descargar antes de mostrar: el fundido nunca pasa por una imagen vacía
            val ok = runCatching {
                context.imageLoader.execute(ImageRequest.Builder(context).data(url).build()) is SuccessResult
            }.getOrDefault(false)
            if (ok) {
                current = url
                delay(intervalMs)
            } else delay(1_000)
            index = if (urls.size > 1) (index + 1 + Random.nextInt(urls.size - 1)) % urls.size else 0
        }
    }

    Box(Modifier.fillMaxSize().background(bg)) {
        Crossfade(targetState = current, animationSpec = tween(1600), label = "backdrop") { url ->
            if (url != null) {
                val scale = remember(url) { Animatable(1f) }
                LaunchedEffect(url) {
                    if (animations) scale.animateTo(1.12f, tween((intervalMs + 2_000).toInt(), easing = LinearEasing))
                }
                AsyncImage(
                    model = url, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale.value; scaleY = scale.value },
                )
            }
        }
        // Velo: más oscuro a la izquierda (menú y categorías) y abajo
        // Velo negro (no del color del tema) para que el texto blanco siempre se lea
        val veil = Color.Black
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(veil.copy(alpha = 0.62f), veil.copy(alpha = 0.82f)))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(veil.copy(alpha = 0.70f), veil.copy(alpha = 0.15f)))))
    }
}
