package com.iptvdoom.app.ui.intro

import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iptvdoom.app.R
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Fracción 0..1 del tramo [a, b] dentro del progreso total. */
private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

private val easeOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val easeInOut = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
/** Rebote al final: el logo se pasa un poco y vuelve (golpe de impacto). */
private val overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

private val Gold = Color(0xFFE8C26A)
private val GoldLight = Color(0xFFFFF1C1)
private val GoldDark = Color(0xFF8A6420)
private val Amber = Color(0xFFFFB547)

/** Partícula de polvo dorado (posiciones deterministas). */
private data class Dust(val angle: Float, val dist: Float, val size: Float, val speed: Float, val tw: Float)

/**
 * Intro de arranque estilo estreno de cine (~14 s, pausada), con sonido.
 *
 * 1. Cuenta regresiva de película (3-2-1) con grano y parpadeo de proyector.
 * 2. Reflectores que barren el cielo y polvo dorado que se concentra.
 * 3. Impacto: la insignia del logo cae con onda expansiva y destello anamórfico.
 * 4. "IPTV DOOM" en letras doradas que golpean una a una, barrido de brillo
 *    y el lema "LUCES · CÁMARA · ACCIÓN" entre tiras de película.
 * 5. Destello final y fundido a la app.
 *
 * Se dibuja encima mientras la app carga por debajo. Se salta con un toque,
 * cualquier tecla del mando o Atrás.
 */
@Composable
fun CinematicIntro(onFinished: () -> Unit, durationMs: Int = 14000) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var done by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val context = LocalContext.current

    // Banda sonora (si el dispositivo no puede reproducirla, la intro sigue muda)
    val player = remember {
        runCatching { MediaPlayer.create(context, R.raw.intro_sound)?.apply { setVolume(0.85f, 0.85f) } }.getOrNull()
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { player?.stop() }; runCatching { player?.release() } }
    }

    fun finish() {
        if (!done) { done = true; onFinished() }
    }

    fun skip() {
        if (done) return
        scope.launch {
            runCatching { player?.setVolume(0f, 0f) }
            if (progress.value < 0.9f) progress.snapTo(0.9f)
            progress.animateTo(1f, tween(700, easing = LinearEasing))
            finish()
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        runCatching { player?.start() }
        progress.animateTo(1f, tween(durationMs, easing = LinearEasing))
        finish()
    }
    BackHandler { skip() }

    val dust = remember {
        val r = Random(21)
        List(160) { Dust(r.nextFloat() * 2f * PI.toFloat(), 0.25f + r.nextFloat() * 0.9f, 1f + r.nextFloat() * 3.5f, 0.6f + r.nextFloat(), r.nextFloat() * 10f) }
    }

    val t = progress.value
    // Salida lenta: el título se queda y se desvanece suave (≈1,4 s)
    val exit = easeInOut.transform(seg(t, 0.9f, 1f))

    Box(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "Intro de IptvDoom. Pulsa para saltar." }
            .onKeyEvent { if (it.type == KeyEventType.KeyDown) skip(); true }
            .focusRequester(focus)
            .focusable()
            .pointerInput(Unit) { detectTapGestures { skip() } }
            .graphicsLayer {
                alpha = 1f - exit
                val s = 1f + exit * 0.06f
                scaleX = s; scaleY = s
            }
            .background(Color.Black),
    ) {
        // ---------------- Fondo, luces y partículas ----------------
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h * 0.42f
            val minDim = minOf(w, h)

            // Fondo: negro con un resplandor ámbar que crece tras el impacto
            val warm = seg(t, 0.15f, 0.5f) * 0.5f + seg(t, 0.5f, 0.56f) * 0.5f
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0xFF2A1A06).copy(alpha = warm), Color(0xFF0A0703).copy(alpha = warm), Color.Black),
                    center = Offset(cx, cy), radius = maxOf(w, h) * 0.75f,
                )
            )

            // 1) Cuenta regresiva de película (0 – 0.16)
            val cd = seg(t, 0f, 0.16f)
            if (t < 0.17f) {
                val fadeCd = 1f - seg(t, 0.15f, 0.17f)
                val r = minDim * 0.3f
                val lineC = Color(0xFFBFB5A0).copy(alpha = 0.75f * fadeCd)
                drawLine(lineC, Offset(cx - r * 1.3f, cy), Offset(cx + r * 1.3f, cy), 2f)
                drawLine(lineC, Offset(cx, cy - r * 1.3f), Offset(cx, cy + r * 1.3f), 2f)
                drawCircle(lineC, r, Offset(cx, cy), style = Stroke(3f))
                drawCircle(lineC, r * 0.82f, Offset(cx, cy), style = Stroke(2f))
                // barrido del reloj de la cuenta
                val sweep = ((cd * 3f) % 1f) * 360f
                drawArc(
                    Color(0xFF6B5D45).copy(alpha = 0.55f * fadeCd), -90f, sweep, true,
                    topLeft = Offset(cx - r * 0.82f, cy - r * 0.82f), size = Size(r * 1.64f, r * 1.64f),
                )
            }

            // 2) Reflectores que barren (0.14 – 0.93)
            val beams = seg(t, 0.14f, 0.3f) * (1f - seg(t, 0.86f, 0.97f))
            if (beams > 0f) {
                for (k in 0 until 4) {
                    val left = k % 2 == 0
                    val baseX = if (left) w * (0.08f + k * 0.08f) else w * (0.92f - (k - 1) * 0.08f)
                    val swing = sin((t * 6f + k * 1.7f).toDouble()).toFloat() * 22f
                    val angle = (if (left) 18f else -18f) + swing
                    rotate(angle, pivot = Offset(baseX, h)) {
                        val beamW = minDim * 0.09f
                        val p = Path().apply {
                            moveTo(baseX - 6f, h); lineTo(baseX - beamW, -h * 0.2f)
                            lineTo(baseX + beamW, -h * 0.2f); lineTo(baseX + 6f, h); close()
                        }
                        drawPath(
                            p, Brush.verticalGradient(
                                listOf(Color.Transparent, Amber.copy(alpha = 0.10f * beams), GoldLight.copy(alpha = 0.28f * beams)),
                                startY = -h * 0.2f, endY = h,
                            ),
                            blendMode = BlendMode.Plus,
                        )
                    }
                }
            }

            // 3) Polvo dorado: se concentra (0.28–0.5) y explota con el impacto (0.5–0.8)
            val gather = easeInOut.transform(seg(t, 0.26f, 0.5f))
            val burst = easeOut.transform(seg(t, 0.5f, 0.85f))
            if (t > 0.24f) {
                dust.forEach { d ->
                    val far = maxOf(w, h) * 0.75f * d.dist
                    val dist = if (t < 0.5f) far * (1f - gather * 0.92f) else far * (0.08f + burst * 1.4f * d.speed)
                    val a = d.angle + t * 1.2f * d.speed
                    val x = cx + cos(a.toDouble()).toFloat() * dist
                    val y = cy + sin(a.toDouble()).toFloat() * dist * 0.8f
                    val twinkle = 0.55f + 0.45f * sin((t * 60f + d.tw).toDouble()).toFloat()
                    val alpha = (if (t < 0.5f) seg(t, 0.24f, 0.32f) else 1f - seg(t, 0.75f, 0.95f)) * twinkle
                    drawCircle(GoldLight.copy(alpha = alpha.coerceIn(0f, 1f)), d.size, Offset(x, y), blendMode = BlendMode.Plus)
                }
            }

            // Onda expansiva del impacto (0.5 – 0.66)
            val shock = seg(t, 0.5f, 0.66f)
            if (shock in 0.001f..0.999f) {
                val sr = minDim * (0.15f + easeOut.transform(shock) * 1.1f)
                drawCircle(GoldLight.copy(alpha = 0.7f * (1f - shock)), sr, Offset(cx, cy), style = Stroke(10f * (1f - shock) + 2f))
                drawCircle(Amber.copy(alpha = 0.35f * (1f - shock)), sr * 0.8f, Offset(cx, cy), style = Stroke(26f * (1f - shock)))
            }

            // Destello anamórfico horizontal (0.48 – 0.62)
            val flare = seg(t, 0.48f, 0.51f) * (1f - seg(t, 0.53f, 0.64f))
            if (flare > 0f) {
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF9FD3FF).copy(alpha = 0.55f * flare), Color.White.copy(alpha = 0.9f * flare), Color(0xFF9FD3FF).copy(alpha = 0.55f * flare), Color.Transparent)),
                    topLeft = Offset(0f, cy - 5f), size = Size(w, 10f), blendMode = BlendMode.Plus,
                )
                drawCircle(
                    Brush.radialGradient(listOf(Color.White.copy(alpha = 0.9f * flare), Amber.copy(alpha = 0.4f * flare), Color.Transparent), center = Offset(cx, cy), radius = minDim * 0.35f),
                    minDim * 0.35f, Offset(cx, cy), blendMode = BlendMode.Plus,
                )
            }

            // Tiras de película arriba y abajo (0.6 – 1)
            val strips = easeOut.transform(seg(t, 0.6f, 0.72f))
            if (strips > 0f) {
                val sh = h * 0.085f
                val shift = (t * w * 0.6f) % (sh * 0.9f)
                for (top in listOf(true, false)) {
                    val y0 = if (top) -sh + sh * strips else h - sh * strips
                    drawRect(Color(0xFF14100A), Offset(0f, y0), Size(w, sh))
                    drawLine(GoldDark, Offset(0f, if (top) y0 + sh else y0), Offset(w, if (top) y0 + sh else y0), 2f)
                    var x = -shift * (if (top) 1f else -1f) - sh
                    while (x < w + sh) {
                        drawRect(Color(0xFF3A2E1C), Offset(x, y0 + sh * 0.22f), Size(sh * 0.45f, sh * 0.56f))
                        x += sh * 0.9f
                    }
                }
            }

            // Grano y parpadeo de proyector (todo el tiempo, más fuerte al inicio)
            val grainAmt = 0.25f + 0.5f * (1f - seg(t, 0.1f, 0.3f))
            val gr = Random((t * 2000f).toInt())
            repeat(260) {
                drawCircle(
                    Color.White.copy(alpha = gr.nextFloat() * 0.12f * grainAmt),
                    gr.nextFloat() * 1.8f + 0.4f, Offset(gr.nextFloat() * w, gr.nextFloat() * h),
                )
            }
            val flicker = (1f - seg(t, 0.1f, 0.3f)) * (gr.nextFloat() * 0.12f)
            drawRect(Color.Black.copy(alpha = flicker))

            // Rayas verticales de película vieja durante la cuenta
            if (t < 0.18f) {
                repeat(3) {
                    val x = gr.nextFloat() * w
                    drawLine(Color.White.copy(alpha = 0.08f), Offset(x, 0f), Offset(x + gr.nextFloat() * 6f, h), 1.5f)
                }
            }

            // Bandas negras de cine (letterbox) siempre
            val bars = h * 0.06f
            drawRect(Color.Black, Offset.Zero, Size(w, bars * (1f - strips)))
            drawRect(Color.Black, Offset(0f, h - bars * (1f - strips)), Size(w, bars * (1f - strips)))

            // Viñeta
            drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)), center = Offset(cx, h / 2), radius = maxOf(w, h) * 0.75f))

            // Destello final antes de entrar a la app
            val endFlash = seg(t, 0.88f, 0.91f) * (1f - seg(t, 0.91f, 0.99f))
            if (endFlash > 0f) drawRect(GoldLight.copy(alpha = 0.35f * endFlash))
        }

        // ---------------- Textos e insignia ----------------
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val minDim = minOf(maxWidth.value, maxHeight.value)
            val boxW = maxWidth.value
            val boxH = maxHeight.value

            // Número de la cuenta regresiva
            if (t < 0.165f) {
                val n = 3 - (seg(t, 0f, 0.16f) * 3f).toInt().coerceAtMost(2)
                Text(
                    n.toString(),
                    style = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, fontSize = (minDim * 0.28f).sp),
                    color = Color(0xFFE6DDC8).copy(alpha = 0.9f * (1f - seg(t, 0.15f, 0.165f))),
                    modifier = Modifier.graphicsLayer { translationY = -boxH * 0.08f * density },
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                // Insignia: cae desde lejos con rebote en el impacto
                val logoIn = seg(t, 0.4f, 0.52f)
                val badge = (minDim * 0.46f).coerceAtMost(boxW * 0.5f)
                Box(Modifier.size(badge.dp), contentAlignment = Alignment.Center) {
                    if (logoIn > 0f) {
                        // halo detrás de la insignia
                        Canvas(Modifier.size((badge * 1.5f).dp)) {
                            val glow = seg(t, 0.5f, 0.6f) * (0.75f + 0.25f * sin((t * 30f).toDouble()).toFloat())
                            drawCircle(
                                Brush.radialGradient(listOf(Amber.copy(alpha = 0.45f * glow), Color.Transparent)),
                                size.minDimension / 2f,
                            )
                        }
                        Image(
                            painterResource(R.drawable.intro_logo), contentDescription = null,
                            modifier = Modifier.size(badge.dp).graphicsLayer {
                                val p = overshoot.transform(logoIn)
                                val s = 3.2f - 2.2f * p
                                scaleX = s; scaleY = s
                                alpha = easeOut.transform(seg(t, 0.4f, 0.47f))
                                rotationZ = (1f - easeOut.transform(logoIn)) * -18f
                                // Sacudida de cámara breve al impactar
                                val shake = (1f - seg(t, 0.5f, 0.58f)) * seg(t, 0.495f, 0.5f)
                                translationX = sin((t * 900f).toDouble()).toFloat() * 14f * shake
                                translationY = cos((t * 1100f).toDouble()).toFloat() * 10f * shake
                            },
                        )
                    }
                }

                Spacer(Modifier.height((minDim * 0.03f).dp))

                // Título dorado letra por letra (0.58 – 0.72) con barrido de brillo (0.72 – 0.84)
                val title = "IPTV DOOM"
                val fs = (minDim * 0.12f).coerceIn(34f, 120f)
                val shine = seg(t, 0.72f, 0.84f)
                Row(
                    Modifier
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            if (shine in 0.001f..0.999f) {
                                val x = -size.width * 0.3f + shine * size.width * 1.6f
                                drawRect(
                                    Brush.linearGradient(
                                        listOf(Color.Transparent, Color.White.copy(alpha = 0.95f), Color.Transparent),
                                        start = Offset(x - size.width * 0.12f, 0f), end = Offset(x + size.width * 0.12f, size.height),
                                    ),
                                    blendMode = BlendMode.SrcAtop,
                                )
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    title.forEachIndexed { i, ch ->
                        if (ch == ' ') {
                            Spacer(Modifier.width((fs * 0.35f).dp))
                        } else {
                            val start = 0.58f + i * 0.015f
                            val p = seg(t, start, start + 0.05f)
                            Text(
                                ch.toString(),
                                style = TextStyle(
                                    brush = Brush.verticalGradient(listOf(GoldLight, Gold, GoldDark, Gold)),
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Black,
                                    fontSize = fs.sp,
                                    letterSpacing = (fs * 0.04f).sp,
                                ),
                                modifier = Modifier.graphicsLayer {
                                    alpha = easeOut.transform(p)
                                    // Golpe: llega enorme y se clava en su sitio
                                    val s = 2.6f - 1.6f * overshoot.transform(p)
                                    scaleX = s; scaleY = s
                                },
                            )
                        }
                    }
                }

                // Línea dorada y lema
                val line = easeOut.transform(seg(t, 0.7f, 0.8f))
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.width((fs * 5.5f * line).dp).height(2.dp)
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, Gold, GoldLight, Gold, Color.Transparent)))
                )
                val tag = easeOut.transform(seg(t, 0.74f, 0.86f))
                Spacer(Modifier.height(10.dp))
                Text(
                    "LUCES · CÁMARA · ACCIÓN",
                    style = TextStyle(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = (fs * 0.22f).coerceAtLeast(12f).sp,
                        letterSpacing = (fs * 0.09f * (1.8f - 0.8f * tag)).sp,
                    ),
                    color = Gold.copy(alpha = 0.9f),
                    modifier = Modifier.graphicsLayer { alpha = tag; translationY = (1f - tag) * 20f },
                )
            }
        }
    }
}
