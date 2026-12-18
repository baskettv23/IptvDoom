package com.iptvdoom.app.ui.screens.addons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.db.entity.AddonEntity
import com.iptvdoom.app.data.integrations.stremio.AddonRepository
import com.iptvdoom.app.data.integrations.stremio.TorrentioPreset
import com.iptvdoom.app.data.integrations.stremio.CometPreset
import com.iptvdoom.app.data.settings.AddonDebrid
import com.iptvdoom.app.data.settings.SettingsRepository
import androidx.compose.material3.FilterChip
import kotlinx.coroutines.flow.map
import com.iptvdoom.app.data.integrations.stremio.StremioClient
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.ChannelLogo
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Instancia pública de Magnetio (addon de torrents con buscador propio). */
private const val MAGNETIO_HOST = "magnetio.duckdns.org"

@HiltViewModel
class AddonsViewModel @Inject constructor(
    val repo: AddonRepository,
    private val torrentio: TorrentioPreset,
    private val comet: CometPreset,
    private val nuvio: com.iptvdoom.app.data.integrations.nuvio.NuvioRepository,
    private val client: StremioClient,
    private val settings: SettingsRepository,
) : ViewModel() {
    val addonDebrid = settings.settings.map { it.addonDebrid }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AddonDebrid.TORBOX)

    fun setDebrid(d: AddonDebrid) { viewModelScope.launch { settings.setAddonDebrid(d) } }

    val installed = repo.installed.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun install(url: String, onResult: (String) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            runCatching { repo.install(url) }
                .onSuccess { onResult("Instalado: ${it.name} ${it.version}") }
                .onFailure { onResult(it.toUserMessage()) }
            _busy.value = false
        }
    }

    /**
     * Instala (o reinstala) Torrentio: una instancia por cada debrid elegido
     * ("Torrentio · TB", "Torrentio · RD"), con idioma y tamaño de la app.
     */
    fun installTorrentio(onResult: (String) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            runCatching {
                val (presets, missing) = torrentio.buildAll()
                removeExisting("torrentio.strem.fun")
                val done = presets.map { p ->
                    val name = "Torrentio" + (p.debrid?.let { " · ${it.short}" } ?: "")
                    runCatching { repo.install(p.url, name); "✔ $name" }.getOrElse { "✘ $name: ${it.toUserMessage()}" }
                }
                done + missing.map { "Sin clave de $it: añádela en Servicios para su instancia" }
            }.onSuccess { onResult(it.joinToString("\n")) }
                .onFailure { onResult(it.toUserMessage()) }
            _busy.value = false
        }
    }

    /**
     * Instala Comet (una instancia por debrid: "Comet · TB", "Comet · RD") y
     * prueba cada una con una película conocida para detectar avisos de
     * configuración o cuenta inválida (Comet los devuelve como stream con ⚠).
     */
    fun installComet(onResult: (String) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            runCatching {
                val (presets, missing) = comet.buildAll()
                CometPreset.OLD_HOSTS.forEach { removeExisting(it) }
                val done = presets.map { p ->
                    val name = "Comet" + (p.debrid?.let { " · ${it.short}" } ?: "")
                    runCatching {
                        repo.install(p.url, name)
                        val base = client.baseUrl(p.url)
                        val probe = runCatching { client.getJson(name, client.resourceUrl(base, "stream", "movie", "tt0133093")) }.getOrNull()
                        val warning = probe?.optJSONArray("streams")?.let { arr ->
                            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                                .firstOrNull { it.optString("name").contains("⚠") }
                                ?.let { it.optString("description").ifBlank { it.optString("title") } }
                        }
                        if (warning != null) "⚠ $name instalado, pero avisa: $warning" else "✔ $name"
                    }.getOrElse { "✘ $name: ${it.toUserMessage()}" }
                }
                // Cinecalidad no es un indexador de Comet: llega con el plugin latino de Nuvio
                val latino = runCatching { "✔ Plugins latinos · " + nuvio.ensureLatinoPlugins() }
                    .getOrElse { "✘ Plugins latinos (Cinecalidad): ${it.toUserMessage()}" }
                done + latino + missing.map { "Sin clave de $it: añádela en Servicios para su instancia" }
            }.onSuccess { onResult(it.joinToString("\n")) }
                .onFailure { onResult(it.toUserMessage()) }
            _busy.value = false
        }
    }

    /**
     * Torrentio, Comet y Magnetio solo con torrents (sin TorBox ni Real-Debrid):
     * los enlaces son magnet y la app los reproduce dentro, por P2P.
     */
    fun installTorrentsOnly(onResult: (String) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            runCatching {
                settings.setAddonDebrid(AddonDebrid.NONE)
                val out = ArrayList<String>()
                removeExisting("torrentio.strem.fun")
                torrentio.build(null).let { p ->
                    out += runCatching { repo.install(p.url, "Torrentio"); "✔ Torrentio (torrents)" }.getOrElse { "✘ Torrentio: ${it.toUserMessage()}" }
                }
                CometPreset.OLD_HOSTS.forEach { removeExisting(it) }
                comet.build(null).let { p ->
                    out += runCatching { repo.install(p.url, "Comet"); "✔ Comet (torrents)" }.getOrElse { "✘ Comet: ${it.toUserMessage()}" }
                }
                removeExisting(MAGNETIO_HOST)
                out += runCatching { repo.install("https://$MAGNETIO_HOST/manifest.json", "Magnetio"); "✔ Magnetio (torrents)" }
                    .getOrElse { "✘ Magnetio: ${it.toUserMessage()}" }
                out += "Los torrents se ven dentro de la app (Ajustes › Streams › Debrid: Ninguno)"
                out
            }.onSuccess { onResult(it.joinToString("\n")) }
                .onFailure { onResult(it.toUserMessage()) }
            _busy.value = false
        }
    }

    /** Quita instancias anteriores del mismo addon para no duplicar. */
    private suspend fun removeExisting(host: String) {
        repo.installedNow().filter { it.transportUrl.contains(host) }.forEach { repo.remove(it.transportUrl) }
    }

    fun remove(a: AddonEntity) { viewModelScope.launch { repo.remove(a.transportUrl) } }
    fun toggle(a: AddonEntity) { viewModelScope.launch { repo.setEnabled(a, !a.enabled) } }
    fun move(a: AddonEntity, d: Int) { viewModelScope.launch { repo.move(a, d) } }

    fun refresh(onResult: (String) -> Unit) {
        _busy.value = true
        viewModelScope.launch {
            val errors = repo.refreshManifests()
            onResult(if (errors.isEmpty()) "Manifiestos actualizados" else errors.joinToString("\n"))
            _busy.value = false
        }
    }
}

/** Gestión de addons del protocolo Stremio (los mismos enlaces que en Stremio o Nuvio). */
@Composable
fun AddonsScreen(main: MainViewModel) {
    val vm: AddonsViewModel = hiltViewModel()
    val installed by vm.installed.collectAsState()
    val busy by vm.busy.collectAsState()
    val debrid by vm.addonDebrid.collectAsState()
    var url by remember { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Addons", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.refresh(main::message) }, enabled = !busy, modifier = Modifier.tvFocus()) {
                    Icon(Icons.Default.Refresh, "Actualizar manifiestos")
                }
            }
            Text(
                "Compatibles con el protocolo de addons de Stremio: pega la URL del manifiesto (…/manifest.json o stremio://…). " +
                    "Sirven los mismos enlaces que usas en Stremio o Nuvio. Usa solo addons y fuentes a las que tengas derecho.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url, onValueChange = { url = it.trim() }, singleLine = true,
                    label = { Text("URL del manifiesto") }, modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { vm.install(url) { msg -> main.message(msg); if (msg.startsWith("Instalado")) url = "" } },
                    enabled = url.isNotBlank() && !busy, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp)),
                ) { Text("Instalar") }
                if (busy) CircularProgressIndicator()
            }
        }
        item {
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Configuración rápida", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Torrentio: se instala con tu idioma prioritario y tamaño máximo (Ajustes › Streams) y tu clave de " +
                            "Real-Debrid o TorBox. Vuelve a pulsarlo si cambias esos ajustes o la clave.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("Servicio debrid para Torrentio y Comet:", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState())) {
                        AddonDebrid.entries.forEach { d ->
                            FilterChip(
                                selected = debrid == d, onClick = { vm.setDebrid(d) },
                                label = { Text(if (d == AddonDebrid.AUTO) "Automático" else d.label) },
                                modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)),
                            )
                        }
                    }
                    Button(onClick = { vm.installTorrentsOnly(main::message) }, enabled = !busy, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) {
                        Text("🧲 Solo torrents: Torrentio + Comet + Magnetio (se ven dentro de la app)")
                    }
                    val debridSuffix = if (debrid == AddonDebrid.AUTO || debrid == AddonDebrid.NONE) "" else " con ${debrid.label}"
                    Button(onClick = { vm.installTorrentio(main::message) }, enabled = !busy, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) {
                        Text("Configurar Torrentio$debridSuffix (latino, 4K ≤ tamaño máx.)")
                    }
                    Button(onClick = { vm.installComet(main::message) }, enabled = !busy, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) {
                        Text("Configurar Comet$debridSuffix (latino + Cinecalidad)")
                    }
                    Text(
                        "Ambos usan la clave de Real-Debrid (o TorBox) guardada en Servicios. Además, la app siempre pone primero " +
                            "los enlaces en tu idioma y oculta los 4K que pasan del tamaño máximo.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        item {
            vm.repo.suggested.forEach { (label, link) ->
                if (installed.none { it.entity.transportUrl == link.removeSuffix("/manifest.json") }) {
                    OutlinedButton(onClick = { vm.install(link, main::message) }, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) {
                        Text("Añadir $label")
                    }
                }
            }
        }
        items(installed, key = { it.entity.transportUrl }) { a ->
            val m = a.manifest
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(m?.logo, a.entity.name, 48.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("${a.entity.name}  ${m?.version.orEmpty()}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            m?.let { mm ->
                                "Ofrece: " + mm.resources.joinToString { r ->
                                    when (r.name) { "catalog" -> "catálogos"; "meta" -> "fichas"; "stream" -> "streams"; "subtitles" -> "subtítulos"; else -> r.name }
                                } + " · " + mm.types.joinToString()
                            } ?: "Manifiesto ilegible: pulsa actualizar",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        )
                        m?.description?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
                    }
                    IconButton(onClick = { vm.move(a.entity, -1) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.ArrowUpward, "Subir") }
                    IconButton(onClick = { vm.move(a.entity, +1) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.ArrowDownward, "Bajar") }
                    Switch(checked = a.entity.enabled, onCheckedChange = { vm.toggle(a.entity) }, modifier = Modifier.tvFocus(RoundedCornerShape(16.dp)))
                    IconButton(onClick = { vm.remove(a.entity) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Delete, "Quitar") }
                }
            }
        }
    }
}
