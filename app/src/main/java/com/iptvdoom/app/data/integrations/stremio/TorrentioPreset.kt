package com.iptvdoom.app.data.integrations.stremio

import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.data.settings.AddonDebrid
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.data.settings.StreamLanguage
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Genera la URL de Torrentio ya configurada con las preferencias de la app:
 * idioma prioritario, límite de tamaño, sin CAM/Screener y la clave debrid
 * guardada en Servicios (la elegida en Ajustes › Streams; TorBox por defecto).
 * Torrentio codifica su configuración en la ruta: /opcion=valor|opcion=valor/manifest.json.
 * Aunque Torrentio cambie algún parámetro, el filtro propio de la app
 * (StreamRanker) sigue aplicando el idioma y el tamaño.
 */
@Singleton
class TorrentioPreset @Inject constructor(
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
) {
    data class Result(val url: String, val debrid: String?)

    suspend fun build(): Result {
        val s = settings.current()
        val parts = ArrayList<String>()
        parts += "sort=qualitysize"
        when (s.streamLanguage) {
            StreamLanguage.LATINO -> parts += "language=latino,spanish"
            StreamLanguage.CASTELLANO -> parts += "language=spanish,latino"
            else -> Unit
        }
        parts += "qualityfilter=scr,cam"
        // El límite de Torrentio es general; el de "solo 4K" lo aplica la app
        if (s.max4kSizeGb > 0) parts += "sizefilter=${s.max4kSizeGb}GB"
        // Debrid según Ajustes › Streams (TorBox por defecto)
        val chosen = chooseDebrid(s.addonDebrid, secrets)
        if (chosen != null) {
            when (chosen.service) {
                AddonDebrid.TORBOX -> parts += "torbox=${chosen.key}"
                AddonDebrid.REAL_DEBRID -> parts += "realdebrid=${chosen.key}"
                AddonDebrid.AUTO -> Unit
            }
            parts += "debridoptions=nodownloadlinks,nocatalog"
        }
        return Result("https://torrentio.strem.fun/${parts.joinToString("|")}/manifest.json", chosen?.label)
    }
}
