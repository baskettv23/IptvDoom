package com.iptvdoom.app.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.BuildConfig
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.repository.ParentalRepository
import com.iptvdoom.app.data.settings.AppSettings
import com.iptvdoom.app.data.settings.AppTheme
import com.iptvdoom.app.data.settings.DecoderMode
import com.iptvdoom.app.data.settings.QualityCap
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.data.settings.StreamLanguage
import com.iptvdoom.app.data.settings.AddonDebrid
import com.iptvdoom.app.data.settings.XtreamFormat
import com.iptvdoom.app.data.settings.BadgeKind
import com.iptvdoom.app.data.settings.BadgeSettings
import com.iptvdoom.app.data.settings.BadgeShape
import com.iptvdoom.app.data.settings.BadgeSize
import com.iptvdoom.app.data.settings.BadgeStyle
import com.iptvdoom.app.data.settings.BADGE_PALETTE
import com.iptvdoom.app.ui.components.StreamBadge
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.PinDialog
import com.iptvdoom.app.ui.components.QrTransferDialog
import com.iptvdoom.app.ui.components.SendToTvDialog
import com.iptvdoom.app.data.transfer.TransferSender
import com.iptvdoom.app.data.transfer.TransferManager
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import com.iptvdoom.app.work.RefreshWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Preajustes de buffer: (mín, máx, para empezar, tras corte) en ms. */
private data class BufferPreset(val label: String, val min: Int, val max: Int, val playback: Int, val rebuffer: Int)

private val bufferPresets = listOf(
    BufferPreset("Bajo (menos retardo)", 5_000, 20_000, 1_500, 3_000),
    BufferPreset("Normal (recomendado)", 15_000, 50_000, 2_500, 5_000),
    BufferPreset("Alto (conexión inestable)", 30_000, 120_000, 5_000, 10_000),
    BufferPreset("Máximo (Wi-Fi débil)", 60_000, 240_000, 8_000, 15_000),
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val repo: SettingsRepository,
    private val parental: ParentalRepository,
    private val channels: ChannelRepository,
    val transfer: TransferManager,
    val sender: TransferSender,
    private val metadata: com.iptvdoom.app.data.integrations.MetadataRepository,
    private val http: okhttp3.OkHttpClient,
) : ViewModel() {
    /** Borra fichas y respuestas guardadas de TMDb: todo se pide de nuevo. */
    fun refreshTmdb(onDone: (String) -> Unit) {
        viewModelScope.launch {
            runCatching {
                metadata.clearCache()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    http.cache?.urls()?.let { it2 ->
                        while (it2.hasNext()) if (it2.next().contains("themoviedb.org")) it2.remove()
                    }
                }
            }.onSuccess { onDone("Fichas de TMDb actualizadas: se cargarán de nuevo al abrirlas") }
                .onFailure { onDone("No se pudo vaciar la caché de TMDb") }
        }
    }

    val settings = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun update(block: suspend SettingsRepository.() -> Unit) {
        viewModelScope.launch { repo.block() }
    }

    fun setAutoRefresh(hours: Int) = update {
        this.setAutoRefresh(hours)
        RefreshWorker.schedule(context, hours)
    }

    fun setPin(pin: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { parental.setPin(pin) }
                .onSuccess { onResult("PIN guardado") }
                .onFailure { onResult(it.toUserMessage()) }
        }
    }

    fun removePin() { viewModelScope.launch { parental.removePin() } }
    suspend fun verify(pin: String) = parental.verify(pin)
    fun isUnlocked() = parental.unlockedThisSession
    val unlockedFlow = parental.unlocked
    fun lockNow() = parental.lock()
    fun clearHistory(onDone: () -> Unit) { viewModelScope.launch { channels.clearHistory(); onDone() } }
}

/** Diálogo de selección única genérico. */
private data class Choice<T>(val title: String, val options: List<Pair<T, String>>, val selected: T, val onPick: (T) -> Unit)

@Composable
fun SettingsScreen(main: MainViewModel) {
    val vm: SettingsViewModel = hiltViewModel()
    val s = vm.settings.collectAsState().value
    val badges = vm.repo.badges.collectAsState(initial = BadgeSettings()).value
    var unlocked by remember { mutableStateOf(vm.isUnlocked()) }

    if (s == null) { LoadingBox(); return }

    // Ajustes protegidos con PIN
    if (s.parentalEnabled && s.protectSettings && !unlocked) {
        PinDialog(
            title = "Ajustes protegidos",
            onDismiss = {},
            verify = { vm.verify(it) },
            onSuccess = { unlocked = true },
        )
        return
    }

    var choice by remember { mutableStateOf<Choice<Any>?>(null) }
    var textEdit by remember { mutableStateOf<Triple<String, String, (String) -> Unit>?>(null) }
    var pinSetup by remember { mutableStateOf(false) }
    var pinRemove by remember { mutableStateOf(false) }
    var pinUnlock by remember { mutableStateOf(false) }
    var legal by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    var showSend by remember { mutableStateOf(false) }

    @Suppress("UNCHECKED_CAST")
    fun <T> ask(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
        choice = Choice(title, options as List<Pair<Any, String>>, selected as Any, onPick as (Any) -> Unit)
    }

    val currentPreset = bufferPresets.firstOrNull { it.min == s.minBufferMs && it.max == s.maxBufferMs }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Text("Ajustes", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(bottom = 8.dp)) }

        item { Section("Pasar a otra TV") }
        item {
            Pref("Enviar todo a la TV (desde el móvil)", "Pasa listas, cuentas, claves, addons, plugins y ajustes a una TV de tu Wi-Fi con un toque") { showSend = true }
        }
        item {
            Pref("Recibir del móvil (en la TV)", "Abre esto en la TV y envía desde el móvil. Sin escribir nada") { showQr = true }
        }

        item { Section("Apariencia") }
        item {
            Pref("Tema", s.theme.label) {
                ask("Tema", AppTheme.entries.map { it to it.label }, s.theme) { vm.update { setTheme(it) } }
            }
        }
        item { Toggle("Animaciones", "Transiciones y efectos de foco", s.animations) { v -> vm.update { setAnimations(v) } } }
        item { Toggle("Fondo de películas", "Imágenes de películas que cambian solas detrás de los menús", s.movieBackdrop) { v -> vm.update { setMovieBackdrop(v) } } }
        item { Toggle("Intro de cine al abrir", "Estreno de cine con sonido (≈14 s, se salta con cualquier tecla)", s.showIntro) { v -> vm.update { setShowIntro(v) } } }

        item { Section("Reproductor") }
        item {
            Pref("Decodificación", s.decoderMode.label) {
                ask("Decodificación", DecoderMode.entries.map { it to it.label }, s.decoderMode) { vm.update { setDecoder(it) } }
            }
        }
        item {
            Pref("Calidad máxima", s.maxQuality.label) {
                ask("Calidad máxima", QualityCap.entries.map { it to it.label }, s.maxQuality) { vm.update { setMaxQuality(it) } }
            }
        }
        item {
            Pref("Calidad mínima", s.minQuality.label) {
                ask("Calidad mínima", QualityCap.entries.map { it to it.label }, s.minQuality) { vm.update { setMinQuality(it) } }
            }
        }
        item {
            Pref("Buffer", currentPreset?.label ?: "${s.minBufferMs / 1000}–${s.maxBufferMs / 1000} s") {
                ask("Buffer", bufferPresets.map { it to it.label }, currentPreset ?: bufferPresets[1]) { p ->
                    vm.update { setBuffers(p.min, p.max, p.playback, p.rebuffer) }
                }
            }
        }
        item {
            Pref("Caché de VOD en disco", if (s.cacheSizeMb == 0) "Desactivada" else "${s.cacheSizeMb} MB (se aplica al reiniciar)") {
                ask("Caché", listOf(0 to "Desactivada", 100 to "100 MB", 200 to "200 MB", 500 to "500 MB", 1000 to "1 GB"), s.cacheSizeMb) {
                    vm.update { setCacheSize(it) }
                }
            }
        }
        item {
            Pref("Reintentos automáticos", if (s.autoRetries == 0) "Desactivados" else "${s.autoRetries} intentos") {
                ask("Reintentos", listOf(0, 3, 5, 10, 20).map { it to if (it == 0) "Desactivados" else "$it" }, s.autoRetries) {
                    vm.update { setRetries(it) }
                }
            }
        }
        item { Toggle("Reproducción en segundo plano", "Seguir sonando al salir de la app", s.backgroundPlayback) { v -> vm.update { setBackground(v) } } }
        item { Toggle("Imagen en imagen automática", "Al pulsar Inicio durante la reproducción", s.autoPip) { v -> vm.update { setAutoPip(v) } } }
        item { Toggle("Reanudar películas y series", "Continuar donde lo dejaste", s.resumeVod) { v -> vm.update { setResumeVod(v) } } }
        item { Toggle("Subtítulos en español automáticos", "Si la película o el episodio no trae audio ni subtítulos en español, se buscan por internet", s.autoSubtitles) { v -> vm.update { setAutoSubtitles(v) } } }
        item { Toggle("Siguiente episodio automático", "Al acabar un episodio empieza el siguiente (con cuenta regresiva)", s.autoNextEpisode) { v -> vm.update { setAutoNextEpisode(v) } } }
        item { Toggle("Botón \"Saltar intro\"", "En los primeros minutos de cada episodio", s.skipIntroButton) { v -> vm.update { setSkipIntroButton(v) } } }
        item { Toggle("Tráileres en Inicio", "La portada de Inicio reproduce el tráiler sin sonido", s.homeTrailers) { v -> vm.update { setHomeTrailers(v) } } }
        item {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            Pref("Actualizar fichas de TMDb", "Vuelve a descargar sinopsis, pósters, notas y novedades de TMDb (se refrescan solas cada 7 días)") {
                vm.refreshTmdb { msg -> android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
            }
        }
        item {
            Pref("Formato de directos Xtream", if (s.xtreamFormat == XtreamFormat.TS) "MPEG-TS (.ts)" else "HLS (.m3u8)") {
                ask("Formato", listOf(XtreamFormat.TS to "MPEG-TS (.ts) – más compatible", XtreamFormat.HLS to "HLS (.m3u8) – permite timeshift"), s.xtreamFormat) {
                    vm.update { setXtreamFormat(it) }
                    main.message("Actualiza la lista Xtream para aplicar el cambio")
                }
            }
        }
        item { Pref("Idioma de audio preferido", s.preferredAudioLang.ifBlank { "Automático" }) { textEdit = Triple("Código de idioma (es, en, pt…)", s.preferredAudioLang) { v -> vm.update { setAudioLang(v.trim()) } } } }
        item { Pref("Idioma de subtítulos preferido", s.preferredSubtitleLang.ifBlank { "Ninguno" }) { textEdit = Triple("Código de idioma (es, en, pt…)", s.preferredSubtitleLang) { v -> vm.update { setSubtitleLang(v.trim()) } } } }
        item { Pref("User-Agent", s.userAgent) { textEdit = Triple("User-Agent", s.userAgent) { v -> vm.update { setUserAgent(v.ifBlank { AppSettings.DEFAULT_USER_AGENT }) } } } }

        item { Section("Streams de addons") }
        item {
            Pref("Idioma prioritario", s.streamLanguage.label + " (aparece primero)") {
                ask("Idioma prioritario", StreamLanguage.entries.map { it to it.label }, s.streamLanguage) { vm.update { setStreamLanguage(it) } }
            }
        }
        item {
            Pref("Tamaño máximo en 4K", if (s.max4kSizeGb == 0) "Sin límite" else "${s.max4kSizeGb} GB") {
                ask("Tamaño máximo 4K", listOf(0, 10, 15, 20, 25, 30, 40, 60).map { it to if (it == 0) "Sin límite" else "$it GB" }, s.max4kSizeGb) {
                    vm.update { setMax4kSize(it) }
                }
            }
        }
        item {
            Pref("Debrid para Torrentio y Comet", s.addonDebrid.label) {
                ask("Debrid para addons", AddonDebrid.entries.map { it to it.label }, s.addonDebrid) {
                    vm.update { setAddonDebrid(it) }
                    main.message("Vuelve a pulsar «Configurar Torrentio/Comet» en Addons para aplicarlo")
                }
            }
        }
        item { Toggle("Ocultar los 4K que se pasen", "Si se desactiva, solo se mandan al final de la lista", s.hideOversized) { v -> vm.update { setHideOversized(v) } } }

        item { Section("Badges de los enlaces") }
        item { BadgePreview(badges) }
        item {
            Pref("Estilo", badges.style.label) {
                ask("Estilo de los badges", BadgeStyle.entries.map { it to it.label }, badges.style) { v -> vm.update { updateBadges { it.copy(style = v) } } }
            }
        }
        item {
            Pref("Tamaño", badges.size.label) {
                ask("Tamaño de los badges", BadgeSize.entries.map { it to it.label }, badges.size) { v -> vm.update { updateBadges { it.copy(size = v) } } }
            }
        }
        item {
            Pref("Forma", badges.shape.label) {
                ask("Forma de los badges", BadgeShape.entries.map { it to it.label }, badges.shape) { v -> vm.update { updateBadges { it.copy(shape = v) } } }
            }
        }
        item { Toggle("Línea de audio", "🔊 Idiomas, formato y canales debajo de los badges", badges.showAudio) { v -> vm.update { updateBadges { it.copy(showAudio = v) } } } }
        BadgeKind.entries.forEach { k ->
            item {
                Pref(k.label, if (!badges.visible(k)) "Oculto" else badges.colorName(k)) {
                    val hideOpt = -1L; val defOpt = -2L
                    val selected = when { !badges.visible(k) -> hideOpt; k !in badges.colors -> defOpt; else -> badges.colorOf(k) }
                    ask(
                        "Badge «${k.sample}»",
                        listOf(defOpt to "Color de fábrica", hideOpt to "Ocultar este badge") + BADGE_PALETTE,
                        selected,
                    ) { v ->
                        vm.update {
                            updateBadges { b ->
                                when (v) {
                                    hideOpt -> b.copy(hidden = b.hidden + k)
                                    defOpt -> b.copy(hidden = b.hidden - k, colors = b.colors - k)
                                    else -> b.copy(hidden = b.hidden - k, colors = b.colors + (k to v))
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Pref("Restablecer badges", "Volver al estilo y colores de fábrica") { vm.update { setBadges(BadgeSettings()) }; main.message("Badges restablecidos") } }

        item { Section("Inicio y guía") }
        item { Toggle("Abrir el último canal al iniciar", null, s.openLastChannel) { v -> vm.update { setOpenLast(v) } } }
        item {
            Pref("Desfase de la EPG", if (s.epgOffsetMinutes == 0) "Sin desfase" else "${s.epgOffsetMinutes / 60} h") {
                ask("Desfase EPG", (-12..12).map { it * 60 to (if (it > 0) "+$it h" else "$it h") }, s.epgOffsetMinutes) {
                    vm.update { setEpgOffset(it) }
                    main.message("Actualiza la EPG para aplicar el desfase")
                }
            }
        }
        item {
            Pref("Actualización automática", if (s.autoRefreshHours == 0) "Desactivada" else "Cada ${s.autoRefreshHours} h") {
                ask("Actualizar listas y EPG", listOf(0 to "Desactivada", 6 to "Cada 6 h", 12 to "Cada 12 h", 24 to "Cada 24 h"), s.autoRefreshHours) {
                    vm.setAutoRefresh(it)
                }
            }
        }

        item { Section("Control parental") }
        item {
            Pref(
                if (s.parentalEnabled) "Cambiar PIN" else "Crear PIN",
                if (s.parentalEnabled) "Bloquea más categorías con pulsación larga sobre ellas"
                else "Crea un PIN para bloquear los canales y categorías de adultos",
            ) { pinSetup = true }
        }
        item {
            Toggle(
                "Bloquear contenido de adultos",
                "Detecta solas las categorías y canales XXX / Adultos / +18 y pide el PIN" +
                    if (!s.parentalEnabled) " (crea un PIN para activarlo)" else "",
                s.blockAdult,
            ) { v -> vm.update { setBlockAdult(v) } }
        }
        if (s.parentalEnabled) {
            item { Pref("Quitar PIN", "Desactiva el control parental") { pinRemove = true } }
            item { Toggle("Proteger los ajustes", "Pedir el PIN para entrar aquí", s.protectSettings) { v -> vm.update { setProtectSettings(v) } } }
            item { Toggle("Ocultar categorías bloqueadas", "No mostrarlas hasta introducir el PIN", s.hideLockedGroups) { v -> vm.update { setHideLocked(v) } } }
            item {
                val unlockedNow by vm.unlockedFlow.collectAsState()
                if (unlockedNow) Pref("Volver a bloquear", "Desbloqueado en esta sesión: el contenido bloqueado está visible") { vm.lockNow() }
                else Pref("Desbloquear con el PIN", "Muestra el contenido bloqueado hasta cerrar la app") { pinUnlock = true }
            }
        }

        item { Section("Datos") }
        item { Pref("Borrar historial", "Recientes y puntos de reanudación") { vm.clearHistory { main.message("Historial borrado") } } }

        item { Section("Actualizaciones") }
        item {
            Pref("Buscar actualización", "Versión instalada ${BuildConfig.VERSION_NAME} · descarga la última de GitHub") {
                main.checkUpdate()
            }
        }

        item { Section("Acerca de") }
        item { Pref("IptvDoom ${BuildConfig.VERSION_NAME}", "Aviso legal y condiciones de uso") { legal = true } }
    }

    choice?.let { c ->
        AlertDialog(
            onDismissRequest = { choice = null },
            title = { Text(c.title) },
            text = {
                LazyColumn {
                    itemsIndexed(c.options) { _, (value, label) ->
                        Row(
                            Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(8.dp), 1.02f)
                                .clickable { c.onPick(value); choice = null }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = value == c.selected, onClick = null)
                            Text(label, Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choice = null }) { Text("Cerrar") } },
        )
    }

    textEdit?.let { (label, initial, onSave) ->
        var value by remember(label) { mutableStateOf(initial) }
        AlertDialog(
            onDismissRequest = { textEdit = null },
            title = { Text(label) },
            text = { OutlinedTextField(value, { value = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onSave(value); textEdit = null }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { textEdit = null }) { Text("Cancelar") } },
        )
    }

    if (pinSetup) {
        var a by remember { mutableStateOf("") }
        var b by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pinSetup = false },
            title = { Text("Nuevo PIN (4–8 dígitos)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(a, { v -> if (v.all { it.isDigit() } && v.length <= 8) a = v }, label = { Text("PIN") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                    OutlinedTextField(b, { v -> if (v.all { it.isDigit() } && v.length <= 8) b = v }, label = { Text("Repite el PIN") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (a != b) main.message("Los PIN no coinciden")
                    else { vm.setPin(a, main::message); pinSetup = false }
                }, enabled = a.length >= 4) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { pinSetup = false }) { Text("Cancelar") } },
        )
    }

    if (pinUnlock) {
        PinDialog(
            onDismiss = { pinUnlock = false },
            verify = { vm.verify(it) },
            onSuccess = { pinUnlock = false; main.message("Desbloqueado hasta cerrar la app") },
        )
    }
    if (pinRemove) {
        PinDialog(
            title = "Confirma el PIN actual",
            onDismiss = { pinRemove = false },
            verify = { vm.verify(it) },
            onSuccess = { vm.removePin(); pinRemove = false; main.message("Control parental desactivado") },
        )
    }

    if (showQr) QrTransferDialog(vm.transfer) { showQr = false }
    if (showSend) SendToTvDialog(vm.sender) { showSend = false }

    if (legal) {
        AlertDialog(
            onDismissRequest = { legal = false },
            title = { Text("Aviso legal") },
            text = { Text(LEGAL_TEXT) },
            confirmButton = { TextButton(onClick = { legal = false }) { Text("Entendido") } },
        )
    }
}

const val LEGAL_TEXT =
    "IptvDoom es únicamente un reproductor multimedia. No incluye, aloja, vende ni distribuye " +
        "canales, listas, películas, series ni ningún otro contenido.\n\n" +
        "Eres el único responsable de las listas, cuentas y fuentes que añades. Usa solo contenido " +
        "al que tengas derecho legal de acceso (por ejemplo, listas de tu proveedor contratado o " +
        "emisiones libres y públicas).\n\n" +
        "Los desarrolladores no se hacen responsables del uso que se haga de la aplicación."

@Composable
private fun Section(title: String) {
    Column(Modifier.padding(top = 20.dp, bottom = 4.dp)) {
        Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun Pref(title: String, summary: String?, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(10.dp), 1.01f)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (summary != null) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Toggle(title: String, summary: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(10.dp), 1.01f)
            .clickable { onChange(!checked) }.padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (summary != null) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Vista previa en vivo de cómo se ven los badges de un enlace. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun BadgePreview(cfg: BadgeSettings) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Vista previa", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BadgeKind.entries.filter { cfg.visible(it) }.forEach { StreamBadge(it.sample, it, cfg) }
        }
        Text("Película de ejemplo (2025) 2160p WEB-DL", style = MaterialTheme.typography.titleMedium)
        if (cfg.showAudio) Text("🔊 Latino · Inglés  ·  DD+ 5.1", style = MaterialTheme.typography.bodyMedium)
    }
}

