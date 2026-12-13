package com.iptvdoom.app.domain.integrations

import com.iptvdoom.app.util.AppException

/**
 * Contratos de dominio para servicios externos. La app solo conoce estas
 * interfaces; cada servicio vive en su propio paquete de data/integrations
 * y se registra con Hilt. Quitar un servicio = borrar su paquete y su binding.
 */

/** Servicios externos soportados. */
enum class ServiceId(val label: String) {
    REAL_DEBRID("Real-Debrid"),
    TORBOX("TorBox"),
    TMDB("TMDb"),
    OMDB("OMDb"),
    TRAKT("Trakt"),
    STREMIO_ADDON("Addon Stremio"),
    NUVIO_PLUGIN("Plugin Nuvio"),
}

/** Tipo de fallo, común a todos los servicios. */
enum class ErrorKind {
    NOT_CONFIGURED,      // falta la clave
    INVALID_CREDENTIALS, // clave/token incorrecto o caducado
    PREMIUM_REQUIRED,    // la cuenta no tiene el plan necesario
    LIMIT_REACHED,       // límite del plan (descargas activas, cuota diaria…)
    RATE_LIMITED,        // demasiadas peticiones; reintentar más tarde
    NOT_FOUND,           // el recurso no existe
    REJECTED,            // el servicio rechazó la petición (archivo no permitido, enlace caído…)
    SERVICE_DOWN,        // error del servidor o mantenimiento
    NETWORK,             // sin conexión / timeout
    UNKNOWN,
}

/**
 * Error de un servicio externo con mensaje listo para mostrar.
 * [detail] conserva el código original del servicio para depurar.
 */
class IntegrationException(
    val service: ServiceId,
    val kind: ErrorKind,
    val detail: String? = null,
    val retryAfterSeconds: Int? = null,
    cause: Throwable? = null,
) : AppException(buildMessage(service, kind, detail, retryAfterSeconds), cause) {
    companion object {
        private fun buildMessage(s: ServiceId, k: ErrorKind, d: String?, retry: Int?): String {
            val base = when (k) {
                ErrorKind.NOT_CONFIGURED -> "${s.label} no está configurado. Añade tu clave en Servicios."
                ErrorKind.INVALID_CREDENTIALS -> "${s.label}: la clave o la sesión no es válida o caducó."
                ErrorKind.PREMIUM_REQUIRED -> "${s.label}: esta función necesita una cuenta premium/VIP."
                ErrorKind.LIMIT_REACHED -> "${s.label}: se alcanzó el límite de tu plan."
                ErrorKind.RATE_LIMITED -> "${s.label}: demasiadas peticiones." +
                    (retry?.let { " Espera $it s." } ?: " Inténtalo en un momento.")
                ErrorKind.NOT_FOUND -> "${s.label}: no se encontró el contenido."
                ErrorKind.REJECTED -> "${s.label} rechazó la petición."
                ErrorKind.SERVICE_DOWN -> "${s.label} no está disponible ahora (error del servidor)."
                ErrorKind.NETWORK -> "No se pudo conectar con ${s.label}. Revisa tu conexión."
                ErrorKind.UNKNOWN -> "${s.label}: error inesperado."
            }
            return if (d.isNullOrBlank()) base else "$base ($d)"
        }
    }
}

// ---------------------------------------------------------------------------
// Debrid (Real-Debrid, TorBox)
// ---------------------------------------------------------------------------

data class DebridAccount(val username: String, val premium: Boolean, val expiresAt: Long?, val plan: String?)

data class DebridFile(val id: String, val name: String, val size: Long, val link: String? = null) {
    val isVideo: Boolean
        get() = name.substringAfterLast('.', "").lowercase() in
            setOf("mkv", "mp4", "avi", "m4v", "mov", "ts", "webm", "wmv", "mpg", "mpeg", "m2ts")
}

data class DebridItem(
    val id: String,
    val name: String,
    val size: Long,
    val ready: Boolean,
    /** 0..100 */
    val progress: Int,
    val status: String,
    val files: List<DebridFile>,
)

/** Servicio de descarga en la nube capaz de devolver enlaces reproducibles. */
interface DebridService {
    val id: ServiceId
    suspend fun isConfigured(): Boolean
    suspend fun account(): DebridAccount
    suspend fun list(): List<DebridItem>
    /** Archivos del elemento (algunos servicios los dan ya en list()). */
    suspend fun files(item: DebridItem): List<DebridFile>
    /** Añade un magnet y devuelve el id del elemento creado. */
    suspend fun addMagnet(magnet: String): String
    /** Enlace HTTP directo y reproducible para un archivo listo. */
    suspend fun streamUrl(item: DebridItem, file: DebridFile): String
    suspend fun delete(item: DebridItem)
}

// ---------------------------------------------------------------------------
// Metadatos (TMDb, OMDb)
// ---------------------------------------------------------------------------

enum class MediaKind { MOVIE, SERIES }

data class MediaQuery(val title: String, val year: Int?, val kind: MediaKind, val imdbId: String? = null)

data class MediaMetadata(
    val title: String,
    val year: Int?,
    val overview: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val rating: Double?,
    val genres: String?,
    val runtimeMinutes: Int?,
    val imdbId: String?,
    val tmdbId: Int?,
    val source: ServiceId,
)

/** Proveedor de fichas (póster, sinopsis, nota). Se consultan por [priority]. */
interface MetadataProvider {
    val id: ServiceId
    /** Menor = se consulta antes. */
    val priority: Int
    suspend fun isConfigured(): Boolean
    suspend fun lookup(query: MediaQuery): MediaMetadata?
    /** Prueba la clave con una petición mínima. */
    suspend fun test()
}

// ---------------------------------------------------------------------------
// Seguimiento (Trakt)
// ---------------------------------------------------------------------------

/** Qué se está viendo, con los identificadores que entienden los servicios de seguimiento. */
sealed interface TrackedItem {
    data class Movie(val tmdbId: Int?, val imdbId: String?, val title: String) : TrackedItem
    data class Episode(val showTmdbId: Int?, val showImdbId: String?, val season: Int, val number: Int, val title: String) : TrackedItem
}

data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

enum class ScrobbleAction { START, PAUSE, STOP }

/** Resultado de un sondeo del inicio de sesión por dispositivo. */
enum class DeviceLoginState { PENDING, AUTHORIZED, DENIED, EXPIRED, SLOW_DOWN }

/** Servicio de seguimiento de lo visto y progreso. */
interface TrackingService {
    val id: ServiceId
    suspend fun hasClientCredentials(): Boolean
    suspend fun isConnected(): Boolean
    suspend fun username(): String?
    suspend fun startDeviceLogin(): DeviceCode
    suspend fun pollDeviceLogin(code: DeviceCode): DeviceLoginState
    suspend fun logout()
    suspend fun scrobble(action: ScrobbleAction, item: TrackedItem, progressPercent: Float)
    /** Ids TMDb de películas marcadas como vistas. */
    suspend fun watchedMovieTmdbIds(): Set<Int>
}
