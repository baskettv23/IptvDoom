package com.iptvdoom.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.iptvdoom.app.data.update.UpdateState
import com.iptvdoom.app.ui.MainViewModel

/** Diálogo global del actualizador: comprobar, descargar e instalar. */
@Composable
fun UpdateDialog(vm: MainViewModel) {
    val state by vm.update.collectAsState()
    val context = LocalContext.current

    // Al volver del ajuste "instalar apps desconocidas", continuar solo
    LifecycleResumeEffect(state) {
        if (state is UpdateState.NeedsPermission) vm.updatePermissionGranted()
        onPauseOrDispose { }
    }

    val s = state
    if (s is UpdateState.Idle) return

    AlertDialog(
        onDismissRequest = { if (s !is UpdateState.Downloading) vm.dismissUpdate() },
        icon = { Icon(Icons.Default.SystemUpdate, null) },
        title = {
            Text(
                when (s) {
                    is UpdateState.Available, is UpdateState.Downloading,
                    is UpdateState.NeedsPermission, is UpdateState.ReadyToInstall -> "Nueva versión disponible"
                    is UpdateState.UpToDate -> "IptvDoom está al día"
                    is UpdateState.Failed -> "No se pudo actualizar"
                    else -> "Buscando actualizaciones…"
                }
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when (s) {
                    UpdateState.Checking -> CircularProgressIndicator()
                    is UpdateState.UpToDate -> Text("Tienes la última versión: ${s.current}.")
                    is UpdateState.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                    is UpdateState.Available -> {
                        Text("${s.release.name} · ${s.release.sizeBytes / (1024 * 1024)} MB")
                        if (s.release.notes.isNotBlank()) Text(
                            s.release.notes,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp).heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                    is UpdateState.Downloading -> {
                        Text("Descargando ${s.release.name}… ${(s.progress * 100).toInt()} %")
                        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                    }
                    is UpdateState.NeedsPermission -> Text(
                        "Para instalar, Android necesita que permitas a IptvDoom «instalar apps desconocidas». " +
                            "Pulsa Permitir, activa la opción y vuelve."
                    )
                    is UpdateState.ReadyToInstall -> Text(
                        "Descarga completa. Pulsa Instalar y confirma en el instalador de Android. " +
                            "Tus listas y ajustes se conservan."
                    )
                    UpdateState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            when (s) {
                is UpdateState.Available -> Button(onClick = { vm.downloadUpdate(s.release) }, modifier = Modifier.tvFocus()) { Text("Descargar") }
                is UpdateState.NeedsPermission -> Button(
                    onClick = { context.startActivity(vm.permissionIntent()) }, modifier = Modifier.tvFocus(),
                ) { Text("Permitir") }
                is UpdateState.ReadyToInstall -> Button(
                    onClick = { context.startActivity(vm.installIntent(s.file)) }, modifier = Modifier.tvFocus(),
                ) { Text("Instalar") }
                is UpdateState.Failed -> Button(onClick = vm::checkUpdate, modifier = Modifier.tvFocus()) { Text("Reintentar") }
                is UpdateState.Downloading, UpdateState.Checking -> Unit
                else -> TextButton(onClick = vm::dismissUpdate) { Text("Cerrar") }
            }
        },
        dismissButton = {
            if (s is UpdateState.Available || s is UpdateState.NeedsPermission || s is UpdateState.ReadyToInstall || s is UpdateState.Failed) {
                TextButton(onClick = vm::dismissUpdate) { Text("Más tarde") }
            }
        },
    )
}
