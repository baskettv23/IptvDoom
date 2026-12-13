package com.iptvdoom.app.data.remote

import android.content.Context
import android.net.Uri
import com.iptvdoom.app.util.AppException
import com.iptvdoom.app.util.HttpStatusException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Abre URLs (http/https) o URIs locales (content/file) como flujo de bytes. */
@Singleton
class HttpSource @Inject constructor(
    private val client: OkHttpClient,
    @ApplicationContext private val context: Context,
) {
    /**
     * Ejecuta [block] con el flujo abierto y lo cierra al terminar.
     * Lanza [HttpStatusException] para respuestas no exitosas.
     */
    suspend fun <T> open(
        location: String,
        userAgent: String? = null,
        block: suspend (InputStream) -> T,
    ): T = withContext(Dispatchers.IO) {
        val uri = Uri.parse(location.trim())
        when (uri.scheme?.lowercase()) {
            "http", "https" -> {
                val req = Request.Builder().url(location.trim()).apply {
                    if (!userAgent.isNullOrBlank()) header("User-Agent", userAgent)
                }.build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw HttpStatusException(resp.code, location)
                    val body = resp.body ?: throw AppException("El servidor devolvió una respuesta vacía.")
                    body.byteStream().use { block(it) }
                }
            }
            "content", "file" -> {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw AppException("No se pudo abrir el archivo seleccionado.")
                stream.use { block(it) }
            }
            else -> throw AppException("URL no válida: debe empezar por http:// o https://")
        }
    }

    suspend fun getText(url: String, userAgent: String? = null): String =
        open(url, userAgent) { it.bufferedReader().readText() }
}
