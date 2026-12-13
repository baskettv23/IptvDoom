package com.iptvdoom.app.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import java.util.Locale

/** Opción de pista mostrable en el diálogo de audio/subtítulos/calidad. */
data class TrackOption(
    val label: String,
    val type: Int,
    val groupIndex: Int,
    val trackIndex: Int,
    val selected: Boolean,
)

/** Utilidades para leer y cambiar pistas del reproductor. */
@OptIn(UnstableApi::class)
object Tracks {

    fun options(player: Player, type: Int): List<TrackOption> {
        val result = ArrayList<TrackOption>()
        player.currentTracks.groups.forEachIndexed { gi, group ->
            if (group.type != type) return@forEachIndexed
            for (ti in 0 until group.length) {
                if (!group.isTrackSupported(ti)) continue
                val f = group.getTrackFormat(ti)
                val label = when (type) {
                    C.TRACK_TYPE_VIDEO -> buildString {
                        append(if (f.height > 0) "${f.height}p" else "Vídeo")
                        if (f.bitrate > 0) append(" · ${f.bitrate / 1000} kbps")
                        if (f.frameRate > 0) append(" · ${f.frameRate.toInt()} fps")
                    }
                    else -> buildString {
                        append(f.label ?: languageName(f.language) ?: "Pista ${ti + 1}")
                        if (type == C.TRACK_TYPE_AUDIO && f.channelCount > 0) {
                            append(
                                when (f.channelCount) {
                                    1 -> " · mono"; 2 -> " · estéreo"; 6 -> " · 5.1"; 8 -> " · 7.1"
                                    else -> " · ${f.channelCount} canales"
                                }
                            )
                        }
                    }
                }
                result += TrackOption(label, type, gi, ti, group.isTrackSelected(ti))
            }
        }
        return result
    }

    private fun languageName(code: String?): String? {
        if (code.isNullOrBlank() || code == "und") return null
        return Locale.forLanguageTag(code).getDisplayLanguage(Locale.forLanguageTag("es"))
            .replaceFirstChar { it.uppercase() }.ifBlank { code }
    }

    fun select(player: Player, option: TrackOption) {
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .build()
    }

    /** Vuelve a la selección automática (calidad adaptativa). */
    fun auto(player: Player, type: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .clearOverridesOfType(type)
            .build()
    }

    fun disable(player: Player, type: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, true)
            .build()
    }

    fun isDisabled(player: Player, type: Int) =
        type in player.trackSelectionParameters.disabledTrackTypes
}
