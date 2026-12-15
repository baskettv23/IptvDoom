package com.iptvdoom.app.data.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.iptvdoom.app.data.profiles.ProfileRepository
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.util.AppException
import dagger.hilt.android.qualifiers.ApplicationContext
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** TV con IptvDoom abierta en la misma red, lista para recibir. */
data class CastTarget(val name: String, val host: String, val port: Int)

/**
 * "Enviar del celular a la TV".
 * - En la TV: mientras la app está abierta, escucha en la red local y se
 *   anuncia por mDNS; lo que recibe se reproduce al momento.
 * - En el celular: busca esas TVs y les manda la petición de reproducción
 *   (enlace ya resuelto, título, cabeceras y datos para Trakt).
 */
@Singleton
class CastService @Inject constructor(
    @ApplicationContext private val context: Context,
    client: OkHttpClient,
) {
    private val http = client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    private val nsd get() = context.getSystemService(NsdManager::class.java)

    // ---------------- Lado TV ----------------

    private val _incoming = MutableSharedFlow<PlaybackRequest>(extraBufferCapacity = 4)
    /** Peticiones que llegan desde un celular. */
    val incoming: SharedFlow<PlaybackRequest> = _incoming.asSharedFlow()

    private var server: NanoHTTPD? = null
    private var registration: NsdManager.RegistrationListener? = null

    fun startReceiver() {
        if (server != null) return
        for (port in 8780..8790) {
            try {
                val s = object : NanoHTTPD(port) {
                    override fun serve(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
                        if (session.uri == "/ping") return NanoHTTPD.newFixedLengthResponse("IptvDoom")
                        if (session.uri != "/play" || session.method != NanoHTTPD.Method.POST) {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "text/plain", "no")
                        }
                        val files = HashMap<String, String>()
                        return runCatching {
                            session.parseBody(files)
                            val body = files["postData"] ?: ""
                            val req = ProfileRepository.toRequest(JSONObject(body)) ?: error("petición vacía")
                            _incoming.tryEmit(req)
                            NanoHTTPD.newFixedLengthResponse("ok")
                        }.getOrElse { NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "text/plain", it.message ?: "error") }
                    }
                }
                s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
                server = s
                advertise(port)
                return
            } catch (_: IOException) {
                // puerto ocupado: siguiente
            }
        }
    }

    private fun advertise(port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = "IptvDoom ${Build.MODEL}"
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        runCatching { nsd?.registerService(info, NsdManager.PROTOCOL_DNS_SD, l); registration = l }
    }

    fun stopReceiver() {
        registration?.let { l -> runCatching { nsd?.unregisterService(l) } }
        registration = null
        server?.stop()
        server = null
    }

    // ---------------- Lado celular ----------------

    private val _found = MutableStateFlow<List<CastTarget>>(emptyList())
    val found: StateFlow<List<CastTarget>> = _found.asStateFlow()
    private var discovery: NsdManager.DiscoveryListener? = null
    private val queue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolving = AtomicBoolean(false)

    fun startDiscovery() {
        stopDiscovery()
        _found.value = emptyList()
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceType.contains("_iptvdoomcast")) { queue.add(info); resolveNext() }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                _found.update { list -> list.filterNot { it.name == info.serviceName.removePrefix("IptvDoom ") } }
            }
        }
        discovery = l
        runCatching { nsd?.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (!resolving.compareAndSet(false, true)) return
        val next = queue.poll() ?: run { resolving.set(false); return }
        runCatching {
            nsd?.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { resolving.set(false); resolveNext() }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress
                    if (host != null) {
                        val t = CastTarget(info.serviceName.removePrefix("IptvDoom "), host, info.port)
                        _found.update { list -> list.filterNot { it.name == t.name } + t }
                    }
                    resolving.set(false); resolveNext()
                }
            })
        }.onFailure { resolving.set(false) }
    }

    fun stopDiscovery() {
        discovery?.let { l -> runCatching { nsd?.stopServiceDiscovery(l) } }
        discovery = null
        queue.clear()
        resolving.set(false)
    }

    /** Envía [req] a la TV; la TV lo empieza a reproducir. */
    suspend fun send(target: CastTarget, req: PlaybackRequest) = withContext(Dispatchers.IO) {
        val body = ProfileRepository.fromRequest(req).toString()
        val r = Request.Builder().url("http://${target.host}:${target.port}/play")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        try {
            http.newCall(r).execute().use { if (!it.isSuccessful) throw AppException("La TV respondió con un error (${it.code}).") }
        } catch (e: IOException) {
            throw AppException("No se pudo conectar con la TV. Comprueba que IptvDoom está abierta en la TV y en la misma Wi-Fi.")
        }
    }

    companion object {
        const val SERVICE_TYPE = "_iptvdoomcast._tcp."
    }
}
