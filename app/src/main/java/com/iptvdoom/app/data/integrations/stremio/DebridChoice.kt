package com.iptvdoom.app.data.integrations.stremio

import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.data.settings.AddonDebrid
import com.iptvdoom.app.util.AppException

/** Servicio y clave para configurar un addon. [short] va en el nombre (TB/RD). */
data class ChosenDebrid(val service: AddonDebrid, val key: String, val label: String, val short: String)

/** Debrids a usar y los que faltan por configurar. */
data class DebridSelection(val chosen: List<ChosenDebrid>, val missing: List<String>)

/**
 * Debrids según la preferencia: TorBox, Real-Debrid, ambos (una instancia
 * del addon por cada uno) o automático. Si se pide uno concreto y falta su
 * clave, falla con un mensaje claro en lugar de cambiar de servicio.
 */
suspend fun chooseDebrids(pref: AddonDebrid, secrets: SecretStore): DebridSelection {
    val tb = secrets.get(SecretKeys.TORBOX_KEY)?.let { ChosenDebrid(AddonDebrid.TORBOX, it, "TorBox", "TB") }
    val rd = secrets.get(SecretKeys.RD_TOKEN)?.let { ChosenDebrid(AddonDebrid.REAL_DEBRID, it, "Real-Debrid", "RD") }
    return when (pref) {
        AddonDebrid.BOTH -> {
            val chosen = listOfNotNull(tb, rd)
            if (chosen.isEmpty()) throw AppException("Faltan las claves de TorBox y Real-Debrid: añádelas en Servicios.")
            DebridSelection(chosen, listOfNotNull(if (tb == null) "TorBox" else null, if (rd == null) "Real-Debrid" else null))
        }
        AddonDebrid.TORBOX -> DebridSelection(
            listOf(tb ?: throw AppException("Falta la clave de TorBox: añádela en Servicios (o elige otro debrid en Ajustes › Streams).")), emptyList(),
        )
        AddonDebrid.REAL_DEBRID -> DebridSelection(
            listOf(rd ?: throw AppException("Falta el token de Real-Debrid: añádelo en Servicios (o elige otro debrid en Ajustes › Streams).")), emptyList(),
        )
        AddonDebrid.AUTO -> DebridSelection(listOfNotNull(rd ?: tb), emptyList())
        // Solo torrents: addons sin clave, la app los reproduce por P2P
        AddonDebrid.NONE -> DebridSelection(emptyList(), emptyList())
    }
}
