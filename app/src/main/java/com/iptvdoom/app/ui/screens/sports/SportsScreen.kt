package com.iptvdoom.app.ui.screens.sports

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.sports.SportsData
import com.iptvdoom.app.data.sports.SportsEvent
import com.iptvdoom.app.data.sports.SportsSite
import com.iptvdoom.app.data.sports.SportsSitesRepository
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class SportsViewModel @Inject constructor(private val repo: SportsSitesRepository) : ViewModel() {
    private val _data = MutableStateFlow<SportsData?>(null)
    val data: StateFlow<SportsData?> = _data.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    init { load(false) }

    fun load(force: Boolean) {
        _loading.value = true
        viewModelScope.launch {
            runCatching { repo.load(force) }
                .onSuccess { _data.value = it; _error.value = null }
                .onFailure { _error.value = it.toUserMessage() }
            _loading.value = false
        }
    }
}

/**
 * Deportes: partidos de hoy con sus enlaces, sitios de deportes y TV en
 * vivo (las listas de FMHYPlay / FREE-MEDIA). Cada sitio se abre dentro de la app.
 */
@Composable
fun SportsScreen(onOpenSite: (urls: List<String>, title: String) -> Unit) {
    val vm: SportsViewModel = hiltViewModel()
    val data by vm.data.collectAsState()
    val error by vm.error.collectAsState()
    val loading by vm.loading.collectAsState()
    var query by remember { mutableStateOf("") }
    var event by remember { mutableStateOf<SportsEvent?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Deportes", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.load(true) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Actualizar") }
        }
        OutlinedTextField(
            query, { query = it }, singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("Buscar sitio o partido…") }, shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
        val d = data
        when {
            d == null && error != null -> EmptyState("No se pudieron cargar los sitios", error!!)
            d == null -> LoadingBox("Cargando sitios de deportes…")
            else -> {
                val q = query.trim().lowercase()
                fun SportsSite.match() = q.isEmpty() || name.lowercase().contains(q) || tags.any { it.lowercase().contains(q) } || host.contains(q)
                val events = d.events.filter { q.isEmpty() || it.title.lowercase().contains(q) || it.league.lowercase().contains(q) || it.sport.lowercase().contains(q) }
                val sports = d.sports.filter { it.match() }
                val live = d.live.filter { it.match() }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(240.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (events.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Section("Partidos de hoy", events.size) }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(events.take(60), key = { it.title + it.start }) { e -> EventCard(e) { event = e } }
                            }
                        }
                    }
                    if (sports.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Section("Sitios de deportes", sports.size) }
                        items(sports, key = { "s" + it.url }) { s -> SiteCard(s) { onOpenSite(listOf(s.url) + s.mirrors, s.name) } }
                    }
                    if (live.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Section("TV en vivo", live.size) }
                        items(live, key = { "l" + it.url }) { s -> SiteCard(s) { onOpenSite(listOf(s.url) + s.mirrors, s.name) } }
                    }
                }
            }
        }
    }

    event?.let { e ->
        AlertDialog(
            onDismissRequest = { event = null },
            title = { Text(e.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listOf(e.league, e.sport).filter { it.isNotBlank() }.joinToString(" · ") + "  ·  " + timeLabel(e),
                        color = MaterialTheme.colorScheme.primary)
                    e.links.forEach { (name, url) ->
                        Row(
                            Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { event = null; onOpenSite(listOf(url), "${e.title} · $name") }.padding(12.dp),
                        ) { Text("▶  $name", fontWeight = FontWeight.SemiBold) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { event = null }) { Text("Cerrar") } },
        )
    }
}

private fun timeLabel(e: SportsEvent): String =
    if (e.live) "🔴 EN VIVO" else SimpleDateFormat("EEE h:mm a", Locale("es")).format(Date(e.start * 1000))

@Composable
private fun Section(title: String, n: Int) {
    Text("$title  ·  $n", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun EventCard(e: SportsEvent, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.width(220.dp).tvFocus(shape, 1.04f).clip(shape).background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(timeLabel(e), color = if (e.live) Color(0xFFFF5252) else MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(e.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOf(e.league, e.sport).filter { it.isNotBlank() }.joinToString(" · ") + "  ·  ${e.links.size} enlaces",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SiteCard(s: SportsSite, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().height(84.dp).tvFocus(shape, 1.04f).clip(shape).background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Text(s.name.take(1).uppercase(), fontWeight = FontWeight.Bold)
            AsyncImage(s.icon, null, modifier = Modifier.size(40.dp))
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.tags.joinToString(" · ").ifBlank { s.host }, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Hosts de publicidad y rastreo que el navegador no carga. */
private val AD_HOSTS = listOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com", "googletagmanager.com",
    "adservice.google", "popads.net", "popcash.net", "propellerads", "adsterra", "exoclick", "juicyads", "hilltopads",
    "a-ads.com", "adcash", "onclickads", "onclckmn", "clickadu", "trafficjunky", "mgid.com", "taboola", "outbrain",
    "revcontent", "adnxs.com", "rubiconproject", "pubmatic", "criteo", "yandex.ru/ads", "mc.yandex", "histats",
    "disqusads", "bidvertiser", "zeroredirect", "adskeeper", "realsrv", "acint.net", "highperformanceformat",
    "profitableratecpm", "effectivegatecpm", "displayvertising", "monetag", "galaksion", "richpush", "pushance",
)

private fun isAd(host: String?): Boolean = host != null && AD_HOSTS.any { host.contains(it) }

/** "dlstreams.pk" de "www.dlstreams.pk" o "a.b.dlstreams.pk" (dominio sin subdominios). */
private fun baseDomain(host: String): String {
    val parts = host.lowercase().split('.').filter { it.isNotBlank() }
    if (parts.size <= 2) return parts.joinToString(".")
    // co.uk, com.br…: tres partes
    val two = parts.takeLast(2)
    return if (two[0].length <= 3 && two[1].length <= 2 && parts.size >= 3) parts.takeLast(3).joinToString(".") else two.joinToString(".")
}

/** Stream de vídeo visto en la página (lista HLS o DASH) con las cabeceras con que se pidió. */
private data class Hit(val url: String, val headers: Map<String, String>, val master: Boolean)

private val PROMO = Regex("/(promo|promos|preroll|pre-roll|bumper|ads?)/", RegexOption.IGNORE_CASE)
private val CARRIED = Regex("[?&][^=&]+=(https?(?::|%3A)[^&]+)", RegexOption.IGNORE_CASE)

/** Ruta del vídeo (o la que va dentro de un proxy ?url=…) sin parámetros, en minúsculas. */
private fun mediaPath(url: String): String {
    var u = url
    val plain = u.substringBefore('?').substringBefore('#').lowercase()
    if (!Regex("\\.(m3u8|mpd)$").containsMatchIn(plain)) {
        CARRIED.find(u)?.groupValues?.get(1)?.let { inner ->
            runCatching { java.net.URLDecoder.decode(inner, "UTF-8") }.getOrNull()?.takeIf { it.startsWith("http") }?.let { u = it }
        }
    }
    return u.substringBefore('?').substringBefore('#').lowercase()
}

/**
 * Navegador para los sitios de deportes, pensado para la TV:
 * - Detecta el vídeo que carga la página (HLS/DASH, también dentro de iframes)
 *   y lo pasa solo al reproductor de la app, con sus cabeceras.
 * - Bloquea anuncios conocidos, ventanas emergentes y saltos automáticos a otras webs.
 * - Si el sitio no abre, prueba sus espejos.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteWebScreen(urls: List<String>, title: String, main: com.iptvdoom.app.ui.MainViewModel, onBack: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var blocked by remember { mutableIntStateOf(0) }
    var mirror by remember { mutableIntStateOf(0) }
    var fullView by remember { mutableStateOf<View?>(null) }
    var fullCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val hits = remember { androidx.compose.runtime.mutableStateListOf<Hit>() }
    var handedOff by remember { mutableStateOf<String?>(null) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val first = urls.firstOrNull().orEmpty()
    val home = remember(first) { runCatching { java.net.URI(first).host.removePrefix("www.") }.getOrDefault("") }
    // Dominios permitidos: el del sitio, sus espejos y a donde redirige (DaddyLive pasa de thedaddy.li a dlstreams.pk)
    val allowed = remember(urls) {
        java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply {
            urls.mapNotNull { runCatching { java.net.URI(it).host?.removePrefix("www.") }.getOrNull() }.forEach { add(baseDomain(it)) }
        }
    }
    val isTv = com.iptvdoom.app.ui.components.rememberIsTv()

    fun best(): Hit? = hits.lastOrNull { it.master } ?: hits.firstOrNull()

    fun play(h: Hit) {
        handedOff = h.url
        // Que la página no siga sonando detrás del reproductor
        web?.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(v){v.pause();v.muted=true})", null)
        web?.onPause()
        val ua = h.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: web?.settings?.userAgentString
        val ref = h.headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: web?.url ?: first
        main.play(
            com.iptvdoom.app.domain.model.PlaybackRequest(
                key = "web:" + mediaPath(h.url), title = title, url = h.url, logo = null, isLive = true,
                userAgent = ua, referrer = ref, playlistId = -1, group = null, subtitle = home,
            )
        )
    }

    // Primer vídeo encontrado: al reproductor de la app (una vez; el botón queda para volver a abrirlo)
    androidx.compose.runtime.LaunchedEffect(hits.size) {
        val h = best() ?: return@LaunchedEffect
        kotlinx.coroutines.delay(900) // suele llegar la lista "master" justo después
        val b = best() ?: h
        if (handedOff == null) play(b)
        runCatching { focus.requestFocus() }
    }

    BackHandler {
        when {
            fullView != null -> fullCallback?.onCustomViewHidden()
            web?.canGoBack() == true -> web?.goBack()
            else -> onBack()
        }
    }
    DisposableEffect(Unit) { onDispose { web?.let { runCatching { it.stopLoading(); it.loadUrl("about:blank"); it.destroy() } } } }
    // Al volver del reproductor, la página sigue activa (por si quieres otro canal)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) web?.onResume()
        }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (blocked > 0) Text("🛡 $blocked  ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (urls.size > 1) TextButton(onClick = { mirror = (mirror + 1) % urls.size; hits.clear(); handedOff = null; web?.loadUrl(urls[mirror]) },
                    modifier = Modifier.tvFocus()) { Text("Espejo ${mirror + 1}/${urls.size}") }
                IconButton(onClick = { hits.clear(); handedOff = null; web?.reload() }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Recargar") }
            }
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.setSupportMultipleWindows(false)          // sin ventanas emergentes
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        isFocusable = true
                        isFocusableInTouchMode = true
                        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                                val u = request.url.toString()
                                if (isAd(request.url.host)) {
                                    mainHandler.post { blocked++ }
                                    return android.webkit.WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                                }
                                val p = mediaPath(u)
                                if ((p.endsWith(".m3u8") || p.endsWith(".mpd")) && !PROMO.containsMatchIn(p) && !isAd(android.net.Uri.parse(u).host)) {
                                    val hit = Hit(u, request.requestHeaders ?: emptyMap(), p.contains("master") || p.contains("index") || p.contains("playlist"))
                                    mainHandler.post { if (hits.size < 20 && hits.none { it.url == u }) hits.add(hit) }
                                }
                                return null
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val u = request.url
                                if (u.scheme != "http" && u.scheme != "https") { blocked++; return true } // intent://, market://…
                                if (isAd(u.host)) { blocked++; return true }
                                val h = baseDomain(u.host?.removePrefix("www.").orEmpty())
                                // Redirecciones del propio servidor (cambio de dominio del sitio): se siguen y el nuevo dominio queda permitido
                                if (request.isForMainFrame && request.isRedirect) { allowed.add(h); return false }
                                // Saltos sin que el usuario toque nada hacia otra web: casi siempre publicidad
                                if (request.isForMainFrame && !request.hasGesture() && h !in allowed) { blocked++; return true }
                                if (request.isForMainFrame) allowed.add(h)
                                return false
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                url?.let { runCatching { android.net.Uri.parse(it).host }.getOrNull() }?.let { allowed.add(baseDomain(it.removePrefix("www."))) }
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                                // El sitio principal no abre: probar el siguiente espejo
                                if (request.isForMainFrame && mirror + 1 < urls.size) {
                                    mirror++
                                    view.loadUrl(urls[mirror])
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, p: Int) { progress = p }
                            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                                fullView = view; fullCallback = callback
                            }
                            override fun onHideCustomView() { fullView = null; fullCallback = null }
                        }
                        loadUrl(first)
                        requestFocus()
                        web = this
                    }
                },
            )
        }
        // Vídeo a pantalla completa (el reproductor del sitio)
        fullView?.let { v ->
            AndroidView(modifier = Modifier.fillMaxSize().background(Color.Black), factory = { ctx ->
                FrameLayout(ctx).apply {
                    (v.parent as? ViewGroup)?.removeView(v)
                    addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            })
        }
        // Vídeo detectado: abrir en el reproductor de la app
        best()?.let { h ->
            androidx.compose.material3.Button(
                onClick = { play(h) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).focusRequester(focus).tvFocus(RoundedCornerShape(50)),
            ) { Text(if (isTv) "▶ Ver en el reproductor (OK)" else "▶ Ver en el reproductor") }
        }
    }
}
