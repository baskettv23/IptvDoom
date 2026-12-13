package com.iptvdoom.app.data.integrations.stremio

import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.data.settings.AddonDebrid
import com.iptvdoom.app.util.AppException

/** Servicio y clave elegidos para configurar addons. */
data class ChosenDebrid(val service: AddonDebrid, val key: String, val label: String)

/**
 * Devuelve el debrid según la preferencia. Con TorBox o Real-Debrid elegidos
 * explícitamente, falla con un mensaje claro si falta su clave (no se cambia
 * a otro servicio sin avisar). En automático: Real-Debrid y si no TorBox.
 */
suspend fun chooseDebrid(pref: AddonDebrid, secrets: SecretStore): ChosenDebrid? {
    val tb = secrets.get(SecretKeys.TORBOX_KEY)
    val rd = secrets.get(SecretKeys.RD_TOKEN)
    return when (pref) {
        AddonDebrid.TORBOX -> tb?.let { ChosenDebrid(AddonDebrid.TORBOX, it, "TorBox") }
            ?: throw AppException("Falta la clave de TorBox: añádela en Servicios (o elige otro debrid en Ajustes › Streams).")
        AddonDebrid.REAL_DEBRID -> rd?.let { ChosenDebrid(AddonDebrid.REAL_DEBRID, it, "Real-Debrid") }
            ?: throw AppException("Falta el token de Real-Debrid: añádelo en Servicios (o elige otro debrid en Ajustes › Streams).")
        AddonDebrid.AUTO -> rd?.let { ChosenDebrid(AddonDebrid.REAL_DEBRID, it, "Real-Debrid") }
            ?: tb?.let { ChosenDebrid(AddonDebrid.TORBOX, it, "TorBox") }
    }
}
