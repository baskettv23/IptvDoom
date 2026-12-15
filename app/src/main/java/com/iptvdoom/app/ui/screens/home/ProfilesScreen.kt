package com.iptvdoom.app.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.iptvdoom.app.data.profiles.AVATARS
import com.iptvdoom.app.data.profiles.AVATAR_COLORS
import com.iptvdoom.app.data.profiles.Profile
import com.iptvdoom.app.data.profiles.ProfileRepository
import com.iptvdoom.app.ui.components.tvFocus
import kotlinx.coroutines.launch

/**
 * "¿Quién está viendo?": elegir, crear, editar y borrar perfiles.
 * [title] cambia cuando se muestra al abrir la app.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilesScreen(repo: ProfileRepository, title: String = "¿Quién está viendo?", onDone: () -> Unit) {
    val profiles by repo.profiles.collectAsState()
    val active by repo.active.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Profile?>(null) }
    var manage by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            profiles.forEach { p ->
                ProfileTile(p, selected = p.id == active?.id, editMode = manage) {
                    if (manage) editing = p else scope.launch { repo.select(p.id); onDone() }
                }
            }
            if (profiles.size < 6) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(110.dp)) {
                    Box(
                        Modifier.size(96.dp).tvFocus(CircleShape, 1.08f).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { editing = Profile(repo.newId(), "", AVATARS.random(), AVATAR_COLORS.random(), false) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Default.Add, "Añadir perfil", Modifier.size(42.dp)) }
                    Text("Añadir", Modifier.padding(top = 8.dp))
                }
            }
        }
        TextButton(onClick = { manage = !manage }, modifier = Modifier.tvFocus()) {
            Icon(Icons.Default.Edit, null); Text(if (manage) "  Listo" else "  Administrar perfiles")
        }
    }

    editing?.let { p ->
        ProfileEditor(
            p, canDelete = profiles.size > 1 && profiles.any { it.id == p.id },
            onSave = { scope.launch { repo.save(it) }; editing = null },
            onDelete = { scope.launch { repo.delete(p.id) }; editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun ProfileTile(p: Profile, selected: Boolean, editMode: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(110.dp)) {
        Box(
            Modifier.size(96.dp).tvFocus(CircleShape, 1.08f).clip(CircleShape).background(Color(p.color))
                .then(if (selected) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(p.avatar, style = MaterialTheme.typography.displaySmall)
            if (editMode) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Edit, "Editar", tint = Color.White)
            }
        }
        Text(p.name, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        if (p.kids) Text("Niños", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileEditor(p: Profile, canDelete: Boolean, onSave: (Profile) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(p.name) }
    var avatar by remember { mutableStateOf(p.avatar) }
    var color by remember { mutableStateOf(p.color) }
    var kids by remember { mutableStateOf(p.kids) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (p.name.isBlank()) "Nuevo perfil" else "Editar perfil") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(20) }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Avatar", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AVATARS.forEach { a ->
                        Box(
                            Modifier.size(44.dp).tvFocus(CircleShape, 1.1f).clip(CircleShape)
                                .background(if (a == avatar) Color(color) else MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { avatar = a },
                            contentAlignment = Alignment.Center,
                        ) { Text(a, style = MaterialTheme.typography.titleLarge) }
                    }
                }
                Text("Color", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AVATAR_COLORS.forEach { c ->
                        Box(
                            Modifier.size(34.dp).tvFocus(CircleShape, 1.1f).clip(CircleShape).background(Color(c))
                                .then(if (c == color) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                                .clickable { color = c },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().tvFocus().clickable { kids = !kids }.padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Perfil infantil")
                        Text("Inicio con animación y familia, sin contenido adulto", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = kids, onCheckedChange = null)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(p.copy(name = name.trim().ifBlank { "Perfil" }, avatar = avatar, color = color, kids = kids)) }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (canDelete) TextButton(onClick = onDelete) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}
