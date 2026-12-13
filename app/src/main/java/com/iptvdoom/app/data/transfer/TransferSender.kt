package com.iptvdoom.app.data.transfer

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.iptvdoom.app.util.AppException
import com.iptvdoom.app.util.HttpStatusException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** TV encontrada en la red local con el receptor abierto. */
data class FoundTv(val name: String, val host: String, val port: Int, val token: String)

/**
 * Lado del móvil: busca televisores con IptvDoom en modo "Recibir del móvil"
 * (anuncio mDNS) y les envía la copia completa de la configuración.
 */
@Singleton
class TransferSender @Inject constructor(
    @ApplicationContext private val context: Context,
    client: OkHttpClient,
    private val backup: BackupManager,
) {
    private val http = client.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
    private val nsd get() = context.getSystemService(NsdManager::class.java)

    private val _found = MutableStateFlow<List<FoundTv>>(emptyList())
    val found: StateFlow<List<FoundTv>> = _found.asStateFlow()

    private var discovery: NsdManager.DiscoveryListener? = null
    // Android solo resuelve un servicio a la vez: cola secuencial
    private val queue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolving = AtomicBoolean(false)

    fun startDiscovery() {
        stopDiscovery()
        _found.value = emptyList()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceType.contains("_iptvdoom")) { queue.add(info); resolveNext() }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                _found.update { list -> list.filterNot { it.name == info.serviceName } }
            }
        }
        discovery = listener
        runCatching { nsd?.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (!resolving.compareAndSet(false, true)) return
        val next = queue.poll() ?: run { resolving.set(false); return }
        runCatching {
            nsd?.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    resolving.set(false); resolveNext()
                }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress
                    val token = info.attributes["t"]?.let { String(it, Charsets.UTF_8) }
                    if (host != null && token != null) {
                        val tv = FoundTv(info.serviceName.removePrefix("IptvDoom "), host, info.port, token)
                        _found.update { list -> list.filterNot { it.name == tv.name } + tv }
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

    suspend fun summary() = backup.summary()

    /** Envía todo a la TV elegida. */
    suspend fun send(tv: FoundTv) = sendTo("http://${tv.host}:${tv.port}", tv.token)

    /**
     * Envío manual con lo que muestra la TV: "192.168.1.20:8765" y el código,
     * o directamente la dirección completa "http://…/?t=código".
     */
    suspend fun sendManual(address: String, code: String) {
        val a = address.trim()
        val token = Regex("[?&]t=([a-z0-9]+)").find(a)?.groupValues?.get(1) ?: code.trim().lowercase()
        val hostPort = a.removePrefix("http://").substringBefore('/').substringBefore('?')
        if (hostPort.isBlank() || token.isBlank()) throw AppException("Escribe la dirección y el código que muestra la TV.")
        sendTo("http://$hostPort", token)
    }

    private suspend fun sendTo(base: String, token: String) {
        val json = backup.export().toString()
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("$base/import?t=$token")
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            try {
                http.newCall(req).execute().use { resp ->
                    when {
                        resp.code == 403 -> throw AppException("La TV rechazó el código. Vuelve a abrir «Recibir del móvil» en la TV.")
                        resp.code == 409 -> throw AppException("La TV todavía está importando el envío anterior.")
                        !resp.isSuccessful -> throw HttpStatusException(resp.code, base)
                    }
                }
            } catch (e: java.io.IOException) {
                if (e is HttpStatusException) throw e
                throw AppException("No se pudo conectar con la TV. Comprueba que ambos estáis en la misma Wi-Fi y que la TV tiene abierto «Recibir del móvil».")
            }
        }
    }
}
