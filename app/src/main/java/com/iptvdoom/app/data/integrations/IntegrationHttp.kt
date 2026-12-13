package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.ServiceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Respuesta cruda para que cada módulo interprete sus propios errores. */
data class RawResponse(val code: Int, val body: String, val headers: Map<String, String>) {
    val ok get() = code in 200..299
    fun header(name: String) = headers[name.lowercase()]
}

/**
 * Ejecutor HTTP compartido por los módulos de integración. Solo traduce los
 * fallos de red; los errores HTTP/JSON los interpreta cada servicio.
 */
@Singleton
class IntegrationHttp @Inject constructor(private val client: OkHttpClient) {

    suspend fun execute(service: ServiceId, request: Request): RawResponse = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { resp ->
                RawResponse(
                    code = resp.code,
                    body = resp.body?.string().orEmpty(),
                    headers = resp.headers.toMultimap().mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull().orEmpty() },
                )
            }
        } catch (e: IOException) {
            throw IntegrationException(service, ErrorKind.NETWORK, e.message, cause = e)
        }
    }
}

/** Mapeo genérico por código HTTP, usado cuando el servicio no da un código propio. */
fun httpErrorKind(code: Int): ErrorKind = when (code) {
    401 -> ErrorKind.INVALID_CREDENTIALS
    402 -> ErrorKind.PREMIUM_REQUIRED
    403 -> ErrorKind.INVALID_CREDENTIALS
    404 -> ErrorKind.NOT_FOUND
    429 -> ErrorKind.RATE_LIMITED
    in 500..599 -> ErrorKind.SERVICE_DOWN
    else -> ErrorKind.UNKNOWN
}
