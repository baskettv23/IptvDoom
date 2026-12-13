package com.iptvdoom.app.data.integrations.nuvio

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.ServiceId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Motor de plugins de Nuvio: un WebView sin ventana ejecuta el JavaScript de
 * cada plugin. Las peticiones fetch() del plugin las hace la app con OkHttp
 * (sin CORS) a través de un puente; el WebView no tiene acceso a archivos.
 * Cada plugin se compila una vez y se reutiliza.
 */
@Singleton
class NuvioRuntime @Inject constructor(
    @ApplicationContext private val context: Context,
    baseClient: OkHttpClient,
    private val settings: SettingsRepository,
) {
    private val main = Handler(Looper.getMainLooper())
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = baseClient.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()
    private val noRedirect = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val initLock = Mutex()

    private var webView: WebView? = null
    private var ready = CompletableDeferred<Unit>()
    private val calls = ConcurrentHashMap<String, CompletableDeferred<Result<String>>>()
    private val loadedKeys = ConcurrentHashMap.newKeySet<String>()
    private val callSeq = AtomicInteger(0)

    /** Puente expuesto como window.NuvioBridge. Se llama desde el hilo de JS. */
    private inner class Bridge {
        @JavascriptInterface fun ready() { ready.complete(Unit) }

        @JavascriptInterface fun done(callId: String, json: String) { calls.remove(callId)?.complete(Result.success(json)) }

        @JavascriptInterface fun fail(callId: String, message: String) {
            calls.remove(callId)?.complete(Result.failure(IllegalStateException(message)))
        }

        @JavascriptInterface fun request(id: Int, url: String, optsJson: String) {
            io.launch { performFetch(id, url, optsJson) }
        }
    }

    private suspend fun performFetch(id: Int, url: String, optsJson: String) {
        val js = try {
            val opts = JSONObject(optsJson)
            val method = opts.optString("method", "GET")
            val headers = opts.optJSONObject("headers") ?: JSONObject()
            val bodyStr = if (opts.isNull("body")) null else opts.optString("body")
            val ua = settings.current().userAgent
            val builder = Request.Builder().url(url)
            var contentType: String? = null
            headers.keys().forEach { k ->
                val v = headers.optString(k)
                if (k.equals("content-type", true)) contentType = v
                runCatching { builder.header(k, v) }
            }
            if (headers.keys().asSequence().none { it.equals("user-agent", true) }) builder.header("User-Agent", ua)
            val body = bodyStr?.toRequestBody((contentType ?: "application/x-www-form-urlencoded").toMediaTypeOrNull())
            builder.method(method, if (method == "GET" || method == "HEAD") null else (body ?: ByteArray(0).toRequestBody(null)))
            val client = if (opts.optString("redirect") == "manual") noRedirect else http
            client.newCall(builder.build()).execute().use { resp ->
                val h = JSONObject()
                // set-cookie separado por saltos de línea (las fechas llevan comas)
                resp.headers.names().forEach { n ->
                    h.put(n, resp.headers(n).joinToString(if (n.equals("set-cookie", true)) "\n" else ", "))
                }
                val text = resp.body?.string().orEmpty()
                "__fetchDone($id, ${resp.code}, ${JSONObject.quote(resp.message)}, ${JSONObject.quote(h.toString())}, " +
                    "${JSONObject.quote(text)}, ${JSONObject.quote(resp.request.url.toString())}, null)"
            }
        } catch (e: Exception) {
            "__fetchDone($id, 0, '', '{}', '', null, ${JSONObject.quote(e.message ?: e.javaClass.simpleName)})"
        }
        main.post { webView?.evaluateJavascript(js, null) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureReady() = initLock.withLock {
        if (webView != null && ready.isCompleted) return@withLock
        ready = CompletableDeferred()
        loadedKeys.clear()
        withContext(Dispatchers.Main) {
            webView?.destroy()
            val runtime = context.assets.open("nuvio/runtime.js").bufferedReader().use { it.readText() }
            val crypto = context.assets.open("nuvio/crypto-js.js").bufferedReader().use { it.readText() }
            val wv = WebView(context)
            wv.settings.javaScriptEnabled = true
            wv.settings.allowFileAccess = false
            wv.settings.allowContentAccess = false
            wv.settings.blockNetworkLoads = true // la red solo pasa por el puente
            wv.addJavascriptInterface(Bridge(), "NuvioBridge")
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(crypto, null)
                    view.evaluateJavascript(runtime, null)
                }
            }
            wv.loadDataWithBaseURL("https://iptvdoom.local/", "<html><body></body></html>", "text/html", "utf-8", null)
            webView = wv
        }
        withTimeoutOrNull(15_000) { ready.await() }
            ?: throw IntegrationException(ServiceId.NUVIO_PLUGIN, ErrorKind.SERVICE_DOWN, "No arrancó el motor de plugins")
    }

    /**
     * Ejecuta getStreams del plugin y devuelve el JSON (array) que entrega.
     * @param key identificador único del plugin + versión (para la caché de compilación)
     */
    suspend fun run(key: String, code: String, tmdbId: String, mediaType: String, season: Int?, episode: Int?, timeoutMs: Long = 25_000): JSONArray {
        ensureReady()
        val callId = "c" + callSeq.incrementAndGet()
        val deferred = CompletableDeferred<Result<String>>()
        calls[callId] = deferred
        val firstTime = loadedKeys.add(key)
        val js = "__runPlugin(${JSONObject.quote(callId)}, ${JSONObject.quote(key)}, " +
            "${JSONObject.quote(if (firstTime) code else "")}, ${JSONObject.quote(tmdbId)}, ${JSONObject.quote(mediaType)}, " +
            "${season ?: "null"}, ${episode ?: "null"})"
        withContext(Dispatchers.Main) { webView?.evaluateJavascript(js, null) }
        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        calls.remove(callId)
        val json = result?.getOrElse {
            if (firstTime) loadedKeys.remove(key) // que se recompile si falló al cargar
            throw IntegrationException(ServiceId.NUVIO_PLUGIN, ErrorKind.REJECTED, it.message)
        } ?: throw IntegrationException(ServiceId.NUVIO_PLUGIN, ErrorKind.NETWORK, "tardó más de ${timeoutMs / 1000} s")
        return runCatching { JSONArray(json) }.getOrDefault(JSONArray())
    }

    /** Olvida la versión compilada (al actualizar o borrar un plugin). */
    fun forget(key: String) {
        loadedKeys.remove(key)
        main.post { webView?.evaluateJavascript("__forget(${JSONObject.quote(key)})", null) }
    }
}
