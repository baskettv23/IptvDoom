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
 * Muestra el QR para enviar listas, cuentas, addons y claves desde el móvil.
 * El receptor se enciende al abrir el diálogo y se apaga al cerrarlo.
 */
@Composable
fun QrTransferDialog(manager: TransferManager, onDismiss: () -> Unit) {
    DisposableEffect(Unit) {
        manager.start()
        onDispose { manager.stop() }
    }
    val state by manager.state.collectAsState()
    val qr = remember(state.url) { state.url?.let { qrBitmap(it) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pasar listas con QR") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (qr != null) {
                    Text("1. Conecta el móvil a la misma Wi-Fi que esta TV.\n2. Escanea el QR con la cámara.\n3. Rellena el formulario y pulsa «Enviar a la TV».")
                    Image(
                        qr, "Código QR",
                        Modifier.padding(12.dp).size(240.dp).background(Color.White, RoundedCornerShape(8.dp)).padding(6.dp),
                    )
                    Text("O escribe en el navegador del móvil:", style = MaterialTheme.typography.bodyMedium)
                    Text(state.url.orEmpty(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                if (state.received.isNotEmpty()) {
                    Text("Recibido:", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                    Column(Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                        state.received.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.tvFocus()) { Text("Cerrar") } },
    )
}
