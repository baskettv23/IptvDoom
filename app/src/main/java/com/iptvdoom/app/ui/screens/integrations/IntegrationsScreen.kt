package com.iptvdoom.app.ui.screens.integrations

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.integrations.IntegrationsRepository
import com.iptvdoom.app.data.integrations.ScrobbleCoordinator
import com.iptvdoom.app.domain.integrations.DeviceCode
import com.iptvdoom.app.domain.integrations.DeviceLoginState
import com.iptvdoom.app.domain.integrations.ServiceId
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Resultado de la última acción sobre un servicio. */
data class ServiceResult(val ok: Boolean, val message: String)

@HiltViewModel
class IntegrationsViewModel @Inject constructor(
    private val repo: IntegrationsRepository,
    scrobbler: ScrobbleCoordinator,
) : ViewModel() {
    val configured = repo.configured.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val lastScrobble = scrobbler.lastStatus

    private val _results = MutableStateFlow<Map<ServiceId, ServiceResult>>(emptyMap())
    val results: StateFlow<Map<ServiceId, ServiceResult>> = _results.asStateFlow()

    private val _busy = MutableStateFlow<Set<ServiceId>>(emptySet())
    val busy: StateFlow<Set<ServiceId>> = _busy.asStateFlow()

    private val _traktConnected = MutableStateFlow(false)
    val traktConnected: StateFlow<Boolean> = _traktConnected.asStateFlow()

    /** Código de dispositivo de Trakt mientras se espera la autorización. */
    private val _device = MutableStateFlow<DeviceCode?>(null)
    val device: StateFlow<DeviceCode?> = _device.asStateFlow()
    private var pollJob: Job? = null

    init { refreshTrakt() }

    private fun refreshTrakt() {
        viewModelScope.launch { _traktConnected.value = repo.trackingService().isConnected() }
    }

    private fun launchAction(id: ServiceId, block: suspend () -> String) {
        if (id in _busy.value) return
        _busy.update { it + id }
        viewModelScope.launch {
            val r = runCatching { block() }
                .fold({ ServiceResult(true, it) }, { ServiceResult(false, it.toUserMessage()) })
            _results.update { it + (id to r) }
            _busy.update { it - id }
        }
    }

    fun saveAndTest(id: ServiceId, key: String) = launchAction(id) {
        require(key.isNotBlank()) { "Introduce la clave" }
        repo.saveKey(id, key)
        repo.test(id)
    }

    fun test(id: ServiceId) = launchAction(id) { repo.test(id) }

    fun remove(id: ServiceId) = launchAction(id) {
        repo.remove(id)
        if (id == ServiceId.TRAKT) refreshTrakt()
        "Eliminado"
    }

    fun saveTrakt(clientId: String, secret: String) = launchAction(ServiceId.TRAKT) {
        require(clientId.isNotBlank() && secret.isNotBlank()) { "Introduce Client ID y Client Secret" }
        repo.saveTraktClient(clientId, secret)
        "Credenciales guardadas. Ahora pulsa «Conectar cuenta»."
    }

    /** Flujo de dispositivo: muestra el código y sondea hasta que el usuario lo autoriza. */
    fun connectTrakt() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            val tracking = repo.trackingService()
            val code = runCatching { tracking.startDeviceLogin() }.getOrElse {
                _results.update { m -> m + (ServiceId.TRAKT to ServiceResult(false, it.toUserMessage())) }
                return@launch
            }
            _device.value = code
            var interval = code.intervalSeconds.coerceAtLeast(1) * 1000L
            val deadline = System.currentTimeMillis() + code.expiresInSeconds * 1000L
            var result: ServiceResult? = null
            while (System.currentTimeMillis() < deadline && result == null) {
                delay(interval)
                val state = runCatching { tracking.pollDeviceLogin(code) }.getOrElse {
                    result = ServiceResult(false, it.toUserMessage()); null
                }
                when (state) {
                    DeviceLoginState.AUTHORIZED -> result = ServiceResult(true, "Conectado como ${tracking.username() ?: "usuario"}")
                    DeviceLoginState.DENIED -> result = ServiceResult(false, "Autorización rechazada")
                    DeviceLoginState.EXPIRED -> result = ServiceResult(false, "El código caducó. Inténtalo de nuevo.")
                    DeviceLoginState.SLOW_DOWN -> interval += 5000
                    DeviceLoginState.PENDING, null -> Unit
                }
            }
            _device.value = null
            _results.update { it + (ServiceId.TRAKT to (result ?: ServiceResult(false, "Tiempo agotado"))) }
            refreshTrakt()
        }
    }

    fun cancelConnect() {
        pollJob?.cancel(); _device.value = null
    }

    fun disconnectTrakt() = launchAction(ServiceId.TRAKT) {
        repo.trackingService().logout()
        refreshTrakt()
        "Sesión cerrada"
    }
}

/** Datos de presentación de cada servicio. */
private data class ServiceInfo(val id: ServiceId, val what: String, val where: String, val keyLabel: String)

private val services = listOf(
    ServiceInfo(ServiceId.REAL_DEBRID, "Descargas en la nube y enlaces directos de torrents (premium).",
        "Token en real-debrid.com/apitoken", "API token"),
    ServiceInfo(ServiceId.TORBOX, "Descargas en la nube con caché y enlaces directos.",
        "Clave en torbox.app › Settings › API", "API key"),
    ServiceInfo(ServiceId.TMDB, "Catálogos en Explorar (tendencias, populares, estrenos, búsqueda) y fichas en español con póster, sinopsis y nota.",
        "Gratis en themoviedb.org › Ajustes › API (API Key v3 o Read Access Token)", "API key o token"),
    ServiceInfo(ServiceId.OMDB, "Respaldo de fichas y nota IMDb (1000 consultas/día gratis).",
        "Gratis en omdbapi.com/apikey.aspx", "API key"),
    ServiceInfo(ServiceId.TRAKT, "Seguimiento: registra lo que ves (scrobble) y tu progreso.",
        "Crea una app en trakt.tv/oauth/applications con redirect urn:ietf:wg:oauth:2.0:oob", "Client ID"),
)

/** Pantalla "Servicios": claves de API, prueba de conexión y cuenta de Trakt. */
@Composable
fun IntegrationsScreen() {
    val vm: IntegrationsViewModel = hiltViewModel()
    val configured by vm.configured.collectAsState()
    val results by vm.results.collectAsState()
    val busy by vm.busy.collectAsState()
    val traktConnected by vm.traktConnected.collectAsState()
    val device by vm.device.collectAsState()
    val lastScrobble by vm.lastScrobble.collectAsState()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Servicios", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Las claves se guardan cifradas en este equipo (Android Keystore) y solo se envían al servicio correspondiente.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(services, key = { it.id }) { info ->
            ServiceCard(
                info = info,
                configured = info.id in configured,
                busy = info.id in busy,
                result = results[info.id],
                vm = vm,
                traktConnected = traktConnected,
                lastScrobble = if (info.id == ServiceId.TRAKT) lastScrobble else null,
            )
        }
    }

    device?.let { code ->
        AlertDialog(
            onDismissRequest = vm::cancelConnect,
            title = { Text("Conectar Trakt") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("En tu móvil o PC abre:")
                    Text(code.verificationUrl, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text("e introduce este código:", Modifier.padding(top = 12.dp))
                    Text(
                        code.userCode, fontSize = 34.sp, fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace, modifier = Modifier.padding(8.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(end = 8.dp))
                        Text("Esperando autorización…")
                    }
                }
            },
            confirmButton = { TextButton(onClick = vm::cancelConnect) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun ServiceCard(
    info: ServiceInfo, configured: Boolean, busy: Boolean, result: ServiceResult?,
    vm: IntegrationsViewModel, traktConnected: Boolean, lastScrobble: String?,
) {
    var key by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val isTrakt = info.id == ServiceId.TRAKT

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(info.id.label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                val (label, color) = when {
                    isTrakt && traktConnected -> "Conectado" to Color(0xFF4CAF50)
                    configured -> "Configurado" to MaterialTheme.colorScheme.secondary
                    else -> "Sin configurar" to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    label, color = Color.Black, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(color, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Text(info.what)
            Text(info.where, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

            OutlinedTextField(
                value = key, onValueChange = { key = it.trim() }, singleLine = true,
                label = { Text(if (configured) "${info.keyLabel} (guardada; escribe para cambiarla)" else info.keyLabel) },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (isTrakt) OutlinedTextField(
                value = secret, onValueChange = { secret = it.trim() }, singleLine = true,
                label = { Text("Client Secret") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isTrakt) {
                    Button(onClick = { vm.saveTrakt(key, secret); key = ""; secret = "" }, enabled = !busy && key.isNotBlank() && secret.isNotBlank(),
                        modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) { Text("Guardar") }
                    if (configured && !traktConnected) OutlinedButton(onClick = vm::connectTrakt, enabled = !busy,
                        modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) { Text("Conectar cuenta") }
                    if (traktConnected) OutlinedButton(onClick = { vm.disconnectTrakt() }, enabled = !busy,
                        modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) { Text("Desconectar") }
                } else {
                    Button(onClick = { vm.saveAndTest(info.id, key); key = "" }, enabled = !busy && key.isNotBlank(),
                        modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) { Text("Guardar y probar") }
                }
                if (configured && (!isTrakt || traktConnected)) OutlinedButton(onClick = { vm.test(info.id) }, enabled = !busy,
                    modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) { Text("Probar") }
                if (configured) TextButton(onClick = { vm.remove(info.id) }, enabled = !busy,
                    modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) { Text("Quitar") }
                if (busy) CircularProgressIndicator(Modifier.padding(start = 4.dp))
            }
            result?.let {
                Text(it.message, color = if (it.ok) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error)
            }
            lastScrobble?.let {
                Text("Último registro: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
