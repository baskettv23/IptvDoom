package com.iptvdoom.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.iptvdoom.app.util.AirDates

val ArrivalColor = Color(0xFF69F0AE)

/** Recuadro "Próximo episodio" con la fecha de llegada; y estado de la serie. */
@Composable
fun NextEpisodeBanner(
    status: String?, nextSeason: Int?, nextEpisode: Int?, nextName: String?, nextDate: String?,
    lastSeason: Int?, lastEpisode: Int?, lastDate: String?,
) {
    Column(Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AirDates.status(status)?.let { st ->
                val c = when (status) { "Returning Series", "In Production" -> ArrivalColor; "Canceled" -> Color(0xFFFF5252); else -> Color(0xFFB0BEC5) }
                Text(
                    st, color = Color.Black, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            if (lastSeason != null && lastEpisode != null && lastDate != null) Text(
                "  Último: T${lastSeason}E$lastEpisode · ${AirDates.short(lastDate)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (nextSeason != null && nextEpisode != null) {
            val shape = RoundedCornerShape(10.dp)
            Column(
                Modifier.padding(top = 8.dp).clip(shape).background(ArrivalColor.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    "📅 Próximo episodio: T${nextSeason}E$nextEpisode" + (nextName?.let { " «$it»" } ?: ""),
                    fontWeight = FontWeight.Bold,
                )
                Text(AirDates.arrival(nextDate) ?: "Fecha por confirmar", color = ArrivalColor, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Fecha de un episodio: verde "Llega…" si aún no salió, gris si ya salió. */
@Composable
fun EpisodeAirDate(date: String?) {
    date ?: return
    if (AirDates.isFuture(date)) Text(AirDates.arrival(date) ?: return, color = ArrivalColor, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
    else AirDates.short(date)?.let { Text("Emitido $it", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
}
