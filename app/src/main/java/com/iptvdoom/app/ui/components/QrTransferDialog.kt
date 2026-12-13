package com.iptvdoom.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.iptvdoom.app.data.transfer.TransferManager

/** Genera un QR en blanco y negro (ZXing). */
fun qrBitmap(text: String, size: Int = 512): ImageBitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i ->
        if (matrix[i % size, i / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * Lado TV: "Recibir del móvil". Mientras está abierto, el móvil con IptvDoom
 * encuentra esta TV solo y le envía toda la configuración. El QR queda como
 * alternativa (formulario web) si el móvil no tiene la app.
 */
@Composable
fun QrTransferDialog(manager: TransferManager, onDismiss: () -> Unit) {
    DisposableEffect(Unit) {
        manager.start()
        onDispose { manager.stop() }
    }
    val state by manager.state.collectAsState()
    val qr = remember(state.url) { state.url?.let { qrBitmap(it, 384) } }

    AlertDialog(
        onDismissRequest = { if (!state.importing) onDismiss() },
        title = { Text(if (state.importing) "Recibiendo del móvil…" else "Recibir del móvil") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (state.running && !state.importing && state.received.isEmpty()) {
                    Text(
                        "En el móvil abre IptvDoom › Ajustes › «Enviar todo a la TV» y toca esta TV.\n" +
                            "Se pasan listas, cuentas, guía, claves, addons, plugins de Nuvio y ajustes. No hay que escribir nada.",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        "Si no aparece, escribe en el móvil: ${state.address}  ·  código ${state.code?.uppercase()}",
                        Modifier.padding(top = 10.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (state.importing) {
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                    Text(state.progress.orEmpty())
                }
                if (state.received.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                        state.received.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                if (qr != null && !state.importing && state.received.isEmpty()) {
                    Text(
                        "¿El móvil no tiene IptvDoom? Escanea este QR con la cámara para un formulario web:",
                        Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Image(
                        qr, "Código QR",
                        Modifier.padding(8.dp).size(150.dp).background(Color.White, RoundedCornerShape(6.dp)).padding(4.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !state.importing, modifier = Modifier.tvFocus()) {
                Text(if (state.received.isNotEmpty()) "Listo" else "Cerrar")
            }
        },
    )
}
