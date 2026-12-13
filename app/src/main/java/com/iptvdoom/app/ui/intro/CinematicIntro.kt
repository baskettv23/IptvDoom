package com.iptvdoom.app.ui.intro

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Fracción 0..1 del tramo [a, b] dentro del progreso total. */
private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

private val easeOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)   // salida suave tipo "expo"
private val easeInOut = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

/** Brasa que asciende (posiciones deterministas para que no "salte"). */
private data class Ember(val x: Float, val speed: Float, val phase: Float, val size: Float, val drift: Float, val flicker: Float)

/**
 * Intro cinematográfica de arranque, independiente del resto de la app.
 *
 * Secuencia (~2,8 s): bandas de cine, destello anamórfico, resplandor,
 * letras del logo que se asientan con desenfoque de tracking, barrido de
 * brillo, lema y salida con zoom y fundido. Brasas de fondo todo el tiempo.
 *
 * No bloquea: se dibuja encima mientras la app ya se carga por debajo.
 * Se salta con un toque, cualquier tecla del mando o "atrás".
 */
@Composable
fun CinematicIntro(onFinished: () -> Unit, durationMs: Int = 2800) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var done by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    fun finish() {
        if (!done) { done = true; onFinished() }
    }

    fun skip() {
        if (done) return
        scope.launch {
            // Saltar = ir directo a la salida (fundido corto), sin corte brusco
            if (progress.value < 0.84f) progress.snapTo(0.84f)
            progress.animateTo(1f, tween(320, easing = LinearEasing))
            finish()
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        progress.animateTo(1f, tween(durationMs, easing = LinearEasing))
        finish()
    }
    BackHandler { skip() }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val embers = remember {
        val r = Random(7)
        List(70) { Ember(r.nextFloat(), 0.35f + r.nextFloat() * 0.9f, r.nextFloat(), 1.2f + r.nextFloat() * 3.2f, (r.nextFloat() - 0.5f) * 0.06f, r.nextFloat() * 6f) }
    }

    val t = progress.value

    // Salida: leve zoom + fundido
    val exit = easeInOut.transform(seg(t, 0.84f, 1f))

    Box(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "Intro de IptvDoom. Pulsa para saltar." }
            // onKeyEvent va antes de focusable para recibir las teclas del nodo enfocado
            .onKeyEvent { if (it.type == KeyEventType.KeyDown) skip(); true }
            .focusRequester(focus)
            .focusable()
            .pointerInput(Unit) { detectTapGestures { skip() } }
            .graphicsLayer {
                alpha = 1f - exit
                val s = 1f + 0.08f * exit
                scaleX = s; scaleY = s
            }
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        // --- Capa de luz y partículas ---
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val c = Offset(w / 2, h / 2)

            // Resplandor central que se expande
            val glow = easeOut.transform(seg(t, 0.04f, 0.5f))
            if (glow > 0f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(primary.copy(alpha = 0.55f * glow), secondary.copy(alpha = 0.18f * glow), Color.Transparent),
                        center = c, radius = (0.15f + 0.75f * glow) * maxOf(w, h),
                    ),
                    radius = maxOf(w, h), center = c,
                )
            }

            // Destello anamórfico horizontal (pico hacia el 25 %)
            val flareIn = easeOut.transform(seg(t, 0.08f, 0.3f))
            val flareOut = 1f - seg(t, 0.35f, 0.7f)
            val flare = flareIn * flareOut
            if (flare > 0f) {
                val halfW = w * 0.5f * flareIn
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, secondary.copy(alpha = 0.9f * flare), Color.White.copy(alpha = flare), secondary.copy(alpha = 0.9f * flare), Color.Transparent),
                        startX = c.x - halfW, endX = c.x + halfW,
                    ),
                    topLeft = Offset(c.x - halfW, c.y - 1.5f.dp.toPx()),
                    size = Size(halfW * 2, 3.dp.toPx()),
                )
            }

            // Brasas ascendentes
            val emberAlpha = seg(t, 0.02f, 0.2f)
            embers.forEach { e ->
                val y = 1f - ((t * e.speed + e.phase) % 1f)
                val x = (e.x + e.drift * sin((t * 6f + e.phase * 10f).toDouble()).toFloat())
                val flick = 0.55f + 0.45f * sin((t * 30f + e.flicker) * PI.toFloat() / 3f)
                val a = (emberAlpha * flick * (1f - (1f - y) * 0.6f)).coerceIn(0f, 1f)
                drawCircle(
                    color = if (e.phase > 0.5f) secondary else primary,
                    radius = e.size.dp.toPx() * (0.6f + 0.4f * y),
                    center = Offset(x * w, y * h),
                    alpha = a * 0.85f,
                )
            }

            // Viñeta para profundidad
            drawRect(
                Brush.radialGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)),
                    center = c, radius = maxOf(w, h) * 0.75f,
                )
            )

            // Bandas de cine (letterbox) que entran al principio
            val bars = easeOut.transform(seg(t, 0f, 0.14f)) * h * 0.1f
            drawRect(Color.Black, topLeft = Offset.Zero, size = Size(w, bars))
            drawRect(Color.Black, topLeft = Offset(0f, h - bars), size = Size(w, bars))

            // Destello blanco breve antes de salir
            val flash = seg(t, 0.82f, 0.87f) * (1f - seg(t, 0.87f, 0.95f))
            if (flash > 0f) drawRect(Color.White.copy(alpha = 0.35f * flash))
        }

        // --- Logo ---
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val fontSize = (maxWidth.value / 11f).coerceIn(38f, 110f)
            val word1 = "IPTV"
            val word2 = "DOOM"
            val letters = (word1 + " " + word2).toList()

            // Barrido de brillo sobre el logo
            val shine = seg(t, 0.46f, 0.78f)

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    Modifier
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            if (shine in 0.001f..0.999f) {
                                val x = -size.width * 0.4f + shine * size.width * 1.8f
                                drawRect(
                                    brush = Brush.linearGradient(
                                        listOf(Color.Transparent, Color.White.copy(alpha = 0.85f), Color.Transparent),
                                        start = Offset(x - size.width * 0.18f, 0f),
                                        end = Offset(x + size.width * 0.18f, size.height),
                                    ),
                                    blendMode = BlendMode.SrcAtop,
                                )
                            }
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    letters.forEachIndexed { i, ch ->
                        // Cada letra entra escalonada: grande, separada y transparente → en su sitio
                        val start = 0.14f + i * 0.028f
                        val p = easeOut.transform(seg(t, start, start + 0.3f))
                        val secondWord = i > word1.length
                        if (ch == ' ') {
                            Spacer(Modifier.width((fontSize * 0.35f).dp))
                        } else {
                            Text(
                                ch.toString(),
                                fontSize = fontSize.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = (fontSize * 0.02f).sp,
                                color = if (secondWord) primary else Color.White,
                                modifier = Modifier.graphicsLayer {
                                    alpha = p
                                    val s = 1.6f - 0.6f * p
                                    scaleX = s; scaleY = s
                                    // El tracking se cierra: cada letra viene desde fuera del centro
                                    translationX = (i - letters.size / 2f) * (1f - p) * fontSize * 0.9f
                                    translationY = (1f - p) * -fontSize * 0.15f
                                },
                            )
                        }
                    }
                }

                // Línea bajo el logo que se dibuja de izquierda a derecha
                val line = easeOut.transform(seg(t, 0.42f, 0.7f))
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .width((fontSize * 5.2f * line).dp)
                        .height(3.dp)
                        .background(
                            Brush.horizontalGradient(listOf(Color.Transparent, primary, secondary, primary, Color.Transparent))
                        )
                )

                // Lema
                val tag = easeOut.transform(seg(t, 0.52f, 0.8f))
                Spacer(Modifier.height(14.dp))
                Text(
                    "TU CINE · TU CONTROL",
                    fontSize = (fontSize * 0.2f).coerceAtLeast(12f).sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (fontSize * 0.08f * (1.6f - 0.6f * tag)).sp,
                    color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.graphicsLayer {
                        alpha = tag
                        translationY = (1f - tag) * 24f
                    },
                )
            }
        }
    }
}
