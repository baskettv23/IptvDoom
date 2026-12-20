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
fun SportsScreen(onOpenSite: (url: String, title: String) -> Unit) {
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
                        items(sports, key = { "s" + it.url }) { s -> SiteCard(s) { onOpenSite(s.url, s.name) } }
                    }
                    if (live.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Section("TV en vivo", live.size) }
                        items(live, key = { "l" + it.url }) { s -> SiteCard(s) { onOpenSite(s.url, s.name) } }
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
                                .clickable { event = null; onOpenSite(url, "${e.title} · $name") }.padding(12.dp),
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

/**
 * Navegador para los sitios de deportes: vídeo a pantalla completa, sin
 * ventanas emergentes y sin saltar a otras webs (así se cortan casi todos
 * los anuncios que redirigen). Atrás vuelve dentro del sitio.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteWebScreen(url: String, title: String, onBack: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var blocked by remember { mutableIntStateOf(0) }
    var fullView by remember { mutableStateOf<View?>(null) }
    var fullCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val home = remember(url) { runCatching { java.net.URI(url).host.removePrefix("www.") }.getOrDefault("") }

    BackHandler {
        when {
            fullView != null -> fullCallback?.onCustomViewHidden()
            web?.canGoBack() == true -> web?.goBack()
            else -> onBack()
        }
    }
    DisposableEffect(Unit) { onDispose { web?.let { runCatching { it.stopLoading(); it.loadUrl("about:blank"); it.destroy() } } } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (blocked > 0) Text("🛡 $blocked bloqueados", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                IconButton(onClick = { web?.reload() }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Recargar") }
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
                        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val u = request.url
                                if (u.scheme != "http" && u.scheme != "https") { blocked++; return true } // intent://, market://…
                                // Solo marcos principales: saltar a otro dominio suele ser publicidad
                                if (request.isForMainFrame && request.hasGesture().not()) {
                                    val h = u.host?.removePrefix("www.").orEmpty()
                                    val base = home.substringAfter('.').takeIf { it.contains('.') } ?: home
                                    if (home.isNotBlank() && !h.endsWith(base) && !base.endsWith(h.substringAfter('.'))) { blocked++; return true }
                                }
                                return false
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, p: Int) { progress = p }
                            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                                fullView = view; fullCallback = callback
                            }
                            override fun onHideCustomView() { fullView = null; fullCallback = null }
                        }
                        loadUrl(url)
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
    }
}
