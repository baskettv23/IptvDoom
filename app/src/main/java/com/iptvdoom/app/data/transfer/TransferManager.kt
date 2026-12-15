package com.iptvdoom.app.data.transfer

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.iptvdoom.app.data.integrations.IntegrationsRepository
import com.iptvdoom.app.data.integrations.nuvio.NuvioRepository
import com.iptvdoom.app.data.integrations.nuvio.NuvioCollectionsRepository
import com.iptvdoom.app.data.integrations.stremio.AddonRepository
import com.iptvdoom.app.data.repository.PlaylistRepository
import com.iptvdoom.app.domain.integrations.ServiceId
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.Inet4Address
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/** Estado del receptor de listas por QR. */
data class TransferState(
    val running: Boolean = false,
    val url: String? = null,
    /** Dirección y código para escribirlos a mano en el móvil si no aparece la TV. */
    val address: String? = null,
    val code: String? = null,
    val received: List<String> = emptyList(),
    val importing: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
)

/**
 * "Pasar listas con QR": la TV abre un pequeño servidor web en la red local
 * y muestra un QR con su dirección. Desde el móvil (misma Wi-Fi) se abre un
 * formulario y lo que se envía (listas M3U, cuenta Xtream, addons, claves)
 * se añade directamente en la TV. El servidor solo está activo mientras el
 * QR está en pantalla y exige un código aleatorio en la URL.
 */
const val SERVICE_TYPE = "_iptvdoom._tcp."

@Singleton
class TransferManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playlists: PlaylistRepository,
    private val addons: AddonRepository,
    private val integrations: IntegrationsRepository,
    private val nuvio: NuvioRepository,
    private val collections: NuvioCollectionsRepository,
    private val backup: BackupManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var nsdListener: NsdManager.RegistrationListener? = null
    private val _state = MutableStateFlow(TransferState())
    val state: StateFlow<TransferState> = _state.asStateFlow()

    private var server: Server? = null

    fun start() {
        if (server != null) return
        val ip = localIp()
        if (ip == null) {
            _state.value = TransferState(error = "No hay conexión a la red local (Wi-Fi o cable).")
            return
        }
        val token = (1..6).map { "abcdefghjkmnpqrstuvwxyz23456789"[SecureRandom().nextInt(31)] }.joinToString("")
        for (port in 8765..8775) {
            try {
                val s = Server(port, token)
                s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
                server = s
                _state.value = TransferState(
                    running = true, url = "http://$ip:$port/?t=$token", address = "$ip:$port", code = token,
                )
                advertise(port, token)
                return
            } catch (e: IOException) {
                // puerto ocupado: probar el siguiente
            }
        }
        _state.value = TransferState(error = "No se pudo abrir el receptor (puertos ocupados).")
    }

    /** Anuncia la TV en la red (mDNS) para que el móvil la encuentre solo. */
    private fun advertise(port: Int, token: String) {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "IptvDoom ${Build.MODEL}"
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("t", token)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener); nsdListener = listener }
    }

    fun stop() {
        nsdListener?.let { l -> runCatching { context.getSystemService(NsdManager::class.java)?.unregisterService(l) } }
        nsdListener = null
        server?.stop()
        server = null
        _state.value = TransferState()
    }

    private fun startImport(json: org.json.JSONObject) {
        val from = json.optString("from").ifBlank { "el móvil" }
        _state.update { it.copy(importing = true, progress = "Recibido de $from. Importando…", received = it.received + "📥 Copia recibida de $from") }
        scope.launch {
            val results = runCatching {
                backup.import(json) { line -> _state.update { it.copy(progress = line) } }
            }.getOrElse { listOf("✘ ${it.toUserMessage()}") }
            _state.update { it.copy(importing = false, progress = "Listo", received = it.received + results) }
        }
    }

    /** IPv4 de la red activa (Wi-Fi o Ethernet). */
    private fun localIp(): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val props = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return props.linkAddresses.map { it.address }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    /** Aplica lo recibido del formulario; devuelve una línea por acción. */
    private suspend fun importForm(p: Map<String, String>): List<String> {
        val out = ArrayList<String>()
        val name = p["name"].orEmpty().trim()
        fun lines(key: String) = p[key].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }

        lines("m3u").forEachIndexed { i, url ->
            out += runCatching {
                playlists.addM3uUrl(if (i == 0) name else "", url, p["epg"], null) {}
                "✔ Lista M3U añadida: $url"
            }.getOrElse { "✘ $url: ${it.toUserMessage()}" }
        }
        val server = p["xserver"].orEmpty().trim()
        if (server.isNotEmpty()) {
            out += runCatching {
                playlists.addXtream(name, server, p["xuser"].orEmpty(), p["xpass"].orEmpty()) {}
                "✔ Cuenta Xtream añadida: $server"
            }.getOrElse { "✘ Xtream: ${it.toUserMessage()}" }
        }
        lines("addons").forEach { url ->
            out += runCatching { "✔ Addon instalado: ${addons.install(url).name}" }
                .getOrElse { "✘ Addon: ${it.toUserMessage()}" }
        }
        lines("nuvio").forEach { url ->
            out += runCatching { "✔ Nuvio: ${nuvio.addRepo(url)}" }.getOrElse { "✘ Nuvio: ${it.toUserMessage()}" }
        }
        lines("colecciones").forEach { url ->
            out += runCatching { "✔ Colecciones de Nuvio: ${collections.importUrl(url)} importada(s) de $url" }
                .getOrElse { "✘ Colección $url: ${it.toUserMessage()}" }
        }
        listOf("tmdb" to ServiceId.TMDB, "omdb" to ServiceId.OMDB, "rd" to ServiceId.REAL_DEBRID, "torbox" to ServiceId.TORBOX)
            .forEach { (field, id) ->
                val key = p[field].orEmpty().trim()
                if (key.isNotEmpty()) out += runCatching {
                    integrations.saveKey(id, key)
                    "✔ ${id.label}: ${integrations.test(id)}"
                }.getOrElse { "✘ ${id.label}: ${it.toUserMessage()}" }
            }
        if (out.isEmpty()) out += "No se envió nada: rellena al menos un campo."
        return out
    }

    private inner class Server(port: Int, private val token: String) : NanoHTTPD(port) {
        override fun serve(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
            val params = HashMap<String, String>()
            if (session.method == NanoHTTPD.Method.POST) {
                // El cuerpo JSON (no formulario) queda en "postData"
                val files = HashMap<String, String>()
                runCatching { session.parseBody(files) }
                files["postData"]?.let { params["postData"] = it }
            }
            session.parameters.forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it } }
            if (params["t"] != token) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.FORBIDDEN, NanoHTTPD.MIME_HTML, page("Código no válido. Vuelve a escanear el QR de la TV.", null))
            }
            if (session.method == NanoHTTPD.Method.POST && session.uri == "/import") {
                // Copia completa desde IptvDoom del móvil: se responde ya y se importa en segundo plano
                val body = params["postData"] ?: return NanoHTTPD.newFixedLengthResponse(
                    NanoHTTPD.Response.Status.BAD_REQUEST, "text/plain", "Sin datos",
                )
                val json = runCatching { org.json.JSONObject(body) }.getOrNull()
                    ?: return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "text/plain", "Datos no válidos")
                if (_state.value.importing) {
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.CONFLICT, "text/plain", "La TV ya está importando")
                }
                startImport(json)
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "text/plain", "OK")
            }
            if (session.method == NanoHTTPD.Method.POST) {
                // El hilo del servidor espera a que termine la importación
                val results = runBlocking { importForm(params) }
                _state.update { it.copy(received = it.received + results) }
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_HTML, page(null, results))
            }
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_HTML, page(null, null))
        }

        private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        private fun page(error: String?, results: List<String>?): String = """
<!DOCTYPE html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>IptvDoom · Enviar a la TV</title>
<style>
body{font-family:system-ui,sans-serif;background:#0b0b0e;color:#eee;margin:0;padding:16px}
h1{color:#e53935;font-size:22px;margin:4px 0 12px}h2{font-size:16px;color:#ff6d00;margin:18px 0 6px}
input,textarea{width:100%;box-sizing:border-box;background:#17151a;color:#eee;border:1px solid #3a3640;border-radius:10px;padding:10px;font-size:15px;margin:4px 0}
textarea{min-height:70px}button{width:100%;background:#e53935;color:#000;font-weight:700;border:0;border-radius:12px;padding:14px;font-size:17px;margin-top:18px}
.ok{background:#17151a;border-radius:10px;padding:10px;margin:6px 0}small{color:#aaa}
</style></head><body>
<h1>IptvDoom · Enviar a la TV</h1>
${error?.let { "<p class='ok'>${esc(it)}</p>" } ?: ""}
${results?.joinToString("") { "<div class='ok'>${esc(it)}</div>" } ?: ""}
<form method="post" action="/?t=$token" accept-charset="utf-8">
<small>Rellena solo lo que quieras pasar. Usa únicamente listas y servicios a los que tengas derecho.</small>
<h2>Lista M3U</h2>
<input name="name" placeholder="Nombre (opcional)">
<textarea name="m3u" placeholder="URL de la lista M3U (una por línea)"></textarea>
<input name="epg" placeholder="URL de la EPG (opcional)">
<h2>Cuenta Xtream Codes</h2>
<input name="xserver" placeholder="Servidor (http://host:puerto)">
<input name="xuser" placeholder="Usuario" autocomplete="off">
<input name="xpass" placeholder="Contraseña" type="password" autocomplete="off">
<h2>Addons (Stremio)</h2>
<textarea name="addons" placeholder="URL del manifiesto, una por línea (p. ej. la de Comet configurado)"></textarea>
<h2>Repositorios de plugins Nuvio</h2>
<textarea name="nuvio" placeholder="URL del manifest.json del repositorio, una por línea"></textarea>
<h2>Colecciones de Nuvio</h2>
<textarea name="colecciones" placeholder="Enlace del .json de la colección, uno por línea"></textarea>
<h2>Claves de servicios</h2>
<input name="tmdb" placeholder="TMDb API key o token" autocomplete="off">
<input name="omdb" placeholder="OMDb API key" autocomplete="off">
<input name="rd" placeholder="Real-Debrid token" autocomplete="off">
<input name="torbox" placeholder="TorBox API key" autocomplete="off">
<button type="submit">Enviar a la TV</button>
</form></body></html>"""
    }
}
