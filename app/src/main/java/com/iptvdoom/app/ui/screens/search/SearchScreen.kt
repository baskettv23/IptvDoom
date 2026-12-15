package com.iptvdoom.app.ui.screens.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Mic
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.ChannelLogo
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.tvFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(repo: ChannelRepository) : ViewModel() {
    val query = MutableStateFlow("")
    val results: StateFlow<List<Channel>> = query.debounce(300)
        .flatMapLatest { q -> if (q.trim().length < 2) flowOf(emptyList()) else repo.search(q) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}

/** Búsqueda global en todas las listas: directos, películas y series. */
@Composable
fun SearchScreen(main: MainViewModel) {
    val vm: SearchViewModel = hiltViewModel()
    val query by vm.query.collectAsState()
    val results by vm.results.collectAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    // Búsqueda por voz (micrófono del control o del celular)
    val context = androidx.compose.ui.platform.LocalContext.current
    val voice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { vm.query.value = it }
    }
    val startVoice = {
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "es-419")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Di qué quieres ver")
        try { voice.launch(i) } catch (e: android.content.ActivityNotFoundException) {
            main.message("Este dispositivo no tiene reconocimiento de voz")
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { vm.query.value = it },
                singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Canal, película o serie…") },
                modifier = Modifier.weight(1f).focusRequester(focus),
                shape = RoundedCornerShape(24.dp),
            )
            androidx.compose.material3.FilledIconButton(
                onClick = startVoice, modifier = Modifier.padding(start = 10.dp).size(54.dp).tvFocus(androidx.compose.foundation.shape.CircleShape, 1.1f),
            ) { Icon(Icons.Default.Mic, "Buscar por voz") }
        }
        if (query.trim().length >= 2 && results.isEmpty()) {
            EmptyState("Sin resultados", "No hay coincidencias para «$query».")
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(results, key = { it.key }) { c ->
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { main.open(c) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelLogo(c.logo, c.name, 44.dp)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when (c.type) {
                                ContentType.LIVE -> "En vivo"; ContentType.MOVIE -> "Película"; ContentType.SERIES -> "Serie"
                            } + " · " + c.group,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
