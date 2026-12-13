package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.domain.integrations.DebridService
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.MetadataProvider
import com.iptvdoom.app.domain.integrations.ServiceId
import com.iptvdoom.app.domain.integrations.TrackingService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Configuración y comprobación de servicios para la pantalla "Servicios". */
@Singleton
class IntegrationsRepository @Inject constructor(
    private val secrets: SecretStore,
    private val debrid: Set<@JvmSuppressWildcards DebridService>,
    private val metadata: Set<@JvmSuppressWildcards MetadataProvider>,
    private val tracking: TrackingService,
    private val metadataRepo: MetadataRepository,
) {
    /** Clave secreta principal de cada servicio con clave simple. */
    private fun keyName(id: ServiceId): String = when (id) {
        ServiceId.REAL_DEBRID -> SecretKeys.RD_TOKEN
        ServiceId.TORBOX -> SecretKeys.TORBOX_KEY
        ServiceId.TMDB -> SecretKeys.TMDB_KEY
        ServiceId.OMDB -> SecretKeys.OMDB_KEY
        ServiceId.TRAKT -> SecretKeys.TRAKT_CLIENT_ID
        ServiceId.STREMIO_ADDON, ServiceId.NUVIO_PLUGIN -> "" // sin clave: se gestionan en sus pantallas
    }

    /** Servicios con algo guardado (se recalcula cuando cambia el almacén). */
    val configured: Flow<Set<ServiceId>> = secrets.storedNames.map { names ->
        ServiceId.entries.filter { keyName(it) in names }.toSet()
    }

    fun debridServices(): List<DebridService> = debrid.sortedBy { it.id.ordinal }

    suspend fun configuredDebrid(): List<DebridService> = debridServices().filter { it.isConfigured() }

    suspend fun saveKey(id: ServiceId, value: String) {
        secrets.set(keyName(id), value)
        if (id == ServiceId.TMDB || id == ServiceId.OMDB) metadataRepo.clearCache() // reintentar fichas
    }

    suspend fun saveTraktClient(clientId: String, clientSecret: String) {
        secrets.set(SecretKeys.TRAKT_CLIENT_ID, clientId)
        secrets.set(SecretKeys.TRAKT_CLIENT_SECRET, clientSecret)
    }

    suspend fun remove(id: ServiceId) {
        if (id == ServiceId.TRAKT) {
            runCatching { tracking.logout() }
            secrets.remove(SecretKeys.TRAKT_CLIENT_ID, SecretKeys.TRAKT_CLIENT_SECRET)
        } else {
            secrets.remove(keyName(id))
        }
    }

    /** Comprueba la clave contra el servicio y devuelve un resumen legible. */
    suspend fun test(id: ServiceId): String {
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.forLanguageTag("es"))
        debrid.firstOrNull { it.id == id }?.let { s ->
            val a = s.account()
            return buildString {
                append("Conectado: ${a.username}")
                a.plan?.let { append(" · $it") }
                if (!a.premium) append(" · sin premium")
                a.expiresAt?.let { append(" · hasta ${fmt.format(Date(it))}") }
            }
        }
        metadata.firstOrNull { it.id == id }?.let { p ->
            p.test()
            return "Clave válida"
        }
        if (id == tracking.id) {
            if (!tracking.isConnected()) throw IntegrationException(id, ErrorKind.NOT_CONFIGURED, "Pulsa «Conectar cuenta»")
            val watched = tracking.watchedMovieTmdbIds().size
            return "Conectado como ${tracking.username() ?: "usuario"} · $watched películas vistas"
        }
        throw IntegrationException(id, ErrorKind.UNKNOWN, "Servicio no registrado")
    }

    fun trackingService(): TrackingService = tracking
}
