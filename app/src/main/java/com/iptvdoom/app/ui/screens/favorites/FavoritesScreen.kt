package com.iptvdoom.app.ui.screens.favorites

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FavoritesViewModel @Inject constructor(private val repo: ChannelRepository) : ViewModel() {
    val tab = MutableStateFlow(0)
    val type = MutableStateFlow<ContentType?>(null)

    val items: StateFlow<List<Channel>> = combine(tab, type) { t, ty -> t to ty }
        .flatMapLatest { (t, ty) -> if (t == 0) repo.favorites(ty) else repo.recents(ty) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun removeFavorite(c: Channel) { viewModelScope.launch { repo.toggleFavorite(c.key) } }
    fun clearHistory() { viewModelScope.launch { repo.clearHistory() } }
}

private val typeOptions = listOf<Pair<ContentType?, String>>(
    null to "Todo", ContentType.LIVE to "En vivo", ContentType.MOVIE to "Películas", ContentType.SERIES to "Series",
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FavoritesScreen(main: MainViewModel) {
    val vm: FavoritesViewModel = hiltViewModel()
    val tab by vm.tab.collectAsState()
    val type by vm.type.collectAsState()
    val list by vm.items.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Text("Mis canales", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { vm.tab.value = 0 }, text = { Text("Favoritos") }, modifier = Modifier.tvFocus())
            Tab(selected = tab == 1, onClick = { vm.tab.value = 1 }, text = { Text("Recientes") }, modifier = Modifier.tvFocus())
        }
        LazyRow(contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(typeOptions) { (t, label) ->
                FilterChip(selected = type == t, onClick = { vm.type.value = t }, label = { Text(label) },
                    modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)))
            }
        }
        if (list.isEmpty()) {
            EmptyState(
                if (tab == 0) "Sin favoritos" else "Sin historial",
                if (tab == 0) "Mantén pulsado un canal o usa el corazón para añadirlo." else "Lo que veas aparecerá aquí.",
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list, key = { it.key }) { c ->
                    val shape = RoundedCornerShape(12.dp)
                    Row(
                        Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
                            .background(MaterialTheme.colorScheme.surface)
                            .combinedClickable(
                                onClick = { main.open(c) },
                                onLongClick = { if (tab == 0) { vm.removeFavorite(c); main.message("Quitado de favoritos") } },
                            ).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ChannelLogo(c.logo, c.name, 48.dp)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c.group, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
