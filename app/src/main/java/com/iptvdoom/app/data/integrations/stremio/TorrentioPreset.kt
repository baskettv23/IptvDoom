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
    data class Result(val url: String, val debrid: ChosenDebrid?)

    /** Una configuración por cada debrid elegido (sin debrid: una sola, sin clave). */
    suspend fun buildAll(): Pair<List<Result>, List<String>> {
        val sel = chooseDebrids(settings.current().addonDebrid, secrets)
        val list = if (sel.chosen.isEmpty()) listOf(build(null)) else sel.chosen.map { build(it) }
        return list to sel.missing
    }

    suspend fun build(debrid: ChosenDebrid?): Result {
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
        if (debrid != null) {
            when (debrid.service) {
                AddonDebrid.TORBOX -> parts += "torbox=${debrid.key}"
                AddonDebrid.REAL_DEBRID -> parts += "realdebrid=${debrid.key}"
                else -> Unit
            }
            parts += "debridoptions=nodownloadlinks,nocatalog"
        }
        return Result("https://torrentio.strem.fun/${parts.joinToString("|")}/manifest.json", debrid)
    }
}
