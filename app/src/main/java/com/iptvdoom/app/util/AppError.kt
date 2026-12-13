package com.iptvdoom.app.util

import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Error con mensaje claro para el usuario. */
open class AppException(val userMessage: String, cause: Throwable? = null) : Exception(userMessage, cause)

class HttpStatusException(val code: Int, url: String) : IOException("HTTP $code en $url")

/** Convierte cualquier excepción en un mensaje legible en español. */
fun Throwable.toUserMessage(): String = when (this) {
    is AppException -> userMessage
    is UnknownHostException -> "No se encontró el servidor. Revisa la URL o tu conexión a Internet."
    is ConnectException -> "No se pudo conectar con el servidor. Puede estar caído."
    is SocketTimeoutException -> "El servidor tardó demasiado en responder."
    is SSLException -> "Error de conexión segura (SSL) con el servidor."
    is HttpStatusException -> when (code) {
        401, 403 -> "Acceso denegado (HTTP $code). Revisa usuario, contraseña o si la cuenta sigue activa."
        404 -> "La lista o el recurso no existe (HTTP 404)."
        in 500..599 -> "El servidor tuvo un error (HTTP $code). Inténtalo más tarde."
        else -> "Respuesta inesperada del servidor (HTTP $code)."
    }
    is FileNotFoundException -> "No se pudo abrir el archivo."
    is IllegalArgumentException -> message ?: "Dato no válido."
    is IOException -> "Error de red: ${message ?: "desconocido"}"
    else -> message ?: "Error inesperado"
}

/** Reintenta una operación de E/S con espera exponencial (1 s, 2 s, 4 s…). */
suspend fun <T> retryIO(times: Int = 3, initialDelayMs: Long = 1000, block: suspend () -> T): T {
    var delayMs = initialDelayMs
    repeat(times - 1) {
        try {
            return block()
        } catch (e: IOException) {
            // Los 4xx no se arreglan reintentando
            if (e is HttpStatusException && e.code in 400..499) throw e
        }
        kotlinx.coroutines.delay(delayMs)
        delayMs *= 2
    }
    return block()
}
