package com.iptvdoom.app.ui.screens.live

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.domain.model.Group
import com.iptvdoom.app.domain.model.NowNext
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.ChannelLogo
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.PinDialog
import com.iptvdoom.app.ui.components.formatTime
import com.iptvdoom.app.ui.components.tvFocus
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.sp
import com.iptvdoom.app.ui.components.rememberIsTv

private fun ContentType.title() = when (this) {
    ContentType.LIVE -> "En vivo"
    ContentType.MOVIE -> "Películas"
    ContentType.SERIES -> "Series"
}

/** Pantalla de exploración: grupos + lista/cuadrícula, filtros y búsqueda. */
@Composable
fun BrowseScreen(type: ContentType, main: MainViewModel, onAddPlaylist: () -> Unit) {
    val vm: BrowseViewModel = hiltViewModel()
    remember(type) { vm.setType(type); type }

    val hasPlaylist by vm.hasActivePlaylist.collectAsState()
    val groups by vm.groups.collectAsState()
    val content by vm.items.collectAsState()
    val filters by vm.filters.collectAsState()
    val favs by vm.favoriteKeys.collectAsState()
    val countries by vm.countries.collectAsState()
    val languages by vm.languages.collectAsState()
    val settings by main.settings.collectAsState()

    var lockDialog by remember { mutableStateOf<Group?>(null) }
    var pinForLock by remember { mutableStateOf<Group?>(null) }

    if (hasPlaylist == false) {
        EmptyState(
            "Aún no hay listas",
            "Añade una lista M3U, un archivo local o una cuenta Xtream Codes. IptvDoom no incluye contenido.",
        ) { Button(onClick = onAddPlaylist, modifier = Modifier.tvFocus()) { Text("Añadir lista") } }
        return
    }

    val isTv = rememberIsTv()
    Column(Modifier.fillMaxSize()) {
        FilterBar(
            isTv = isTv,
            title = type.title(),
            filters = filters,
            countries = countries,
            languages = languages,
            onQuery = vm::setQuery,
            onQuick = vm::setQuick,
            onCountry = vm::setCountry,
            onLanguage = vm::setLanguage,
        )

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 700.dp
            val groupClick: (Group?) -> Unit = { g ->
                // Categoría bloqueada (o de adultos): PIN antes de mostrar su contenido
                if (g != null && g.locked) main.requirePin { vm.selectGroup(g.name) } else vm.selectGroup(g?.name)
            }
            val groupLong: (Group) -> Unit = { g -> lockDialog = g }

            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    GroupList(groups, filters.group, groupClick, groupLong, Modifier.width(if (isTv) 230.dp else 260.dp).fillMaxHeight())
                    Content(type, content, favs, vm, main, filters, isTv, Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    GroupChips(groups, filters.group, groupClick, groupLong)
                    Content(type, content, favs, vm, main, filters, isTv, Modifier.weight(1f))
                }
            }
        }
    }

    // Bloquear / desbloquear categoría (pulsación larga)
    lockDialog?.let { g ->
        val parentalOn = settings?.parentalEnabled == true
        AlertDialog(
            onDismissRequest = { lockDialog = null },
            icon = { Icon(Icons.Default.Lock, null) },
            title = { Text(g.name) },
            text = {
                Text(
                    if (!parentalOn) "Configura primero un PIN en Ajustes › Control parental para bloquear categorías."
                    else if (g.locked) "¿Desbloquear esta categoría?" else "¿Bloquear esta categoría con el PIN?"
                )
            },
            confirmButton = {
                if (parentalOn) TextButton(onClick = { pinForLock = g; lockDialog = null }) {
                    Text(if (g.locked) "Desbloquear" else "Bloquear")
                }
            },
            dismissButton = { TextButton(onClick = { lockDialog = null }) { Text("Cancelar") } },
        )
    }
    pinForLock?.let { g ->
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        PinDialog(
            onDismiss = { pinForLock = null },
            verify = { main.verifyPin(it) },
            onSuccess = {
                scope.launch {
                    vm.setGroupLocked(vm.activePlaylistId(), g.name, !g.locked)
                    main.message(if (g.locked) "Categoría desbloqueada" else "Categoría bloqueada")
                }
                pinForLock = null
            },
        )
    }
}

@Composable
private fun FilterBar(
    isTv: Boolean,
    title: String,
    filters: BrowseFilters,
    countries: List<String>,
    languages: List<String>,
    onQuery: (String) -> Unit,
    onQuick: (QuickFilter) -> Unit,
    onCountry: (String?) -> Unit,
    onLanguage: (String?) -> Unit,
) {
    val chips: @Composable () -> Unit = {
        QuickFilter.entries.forEach { q ->
            FilterChip(
                selected = filters.quick == q,
                onClick = { onQuick(q) },
                label = { Text(q.label) },
                leadingIcon = {
                    when (q) {
                        QuickFilter.FAVORITES -> Icon(Icons.Default.Favorite, null, Modifier.size(16.dp))
                        QuickFilter.RECENTS -> Icon(Icons.Default.History, null, Modifier.size(16.dp))
                        else -> Unit
                    }
                },
                modifier = Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(8.dp)),
            )
        }
        if (countries.isNotEmpty()) DropdownChip(Icons.Default.Public, "País", filters.country, countries, onCountry)
        if (languages.isNotEmpty()) DropdownChip(Icons.Default.Language, "Idioma", filters.language, languages, onLanguage)
    }
    if (isTv) {
        // TV: todo en una fila para dejar más espacio a las películas
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 14.dp))
            TvSearchField(filters.query, onQuery, Modifier.width(300.dp).padding(end = 12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) { chips() }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(end = 16.dp))
            OutlinedTextField(
                value = filters.query,
                onValueChange = onQuery,
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Buscar…") },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp),
            )
        }
        Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) { chips() }
    }
}

/**
 * Buscador para TV: al pasar con el D-pad solo se resalta (no abre el teclado
 * ni mueve la pantalla). Se escribe al pulsar OK; al terminar vuelve a la lista.
 */
@Composable
private fun TvSearchField(query: String, onQuery: (String) -> Unit, modifier: Modifier) {
    var editing by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(24.dp)
    if (editing) {
        var hadFocus by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("Escribe el título…") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboard?.hide(); editing = false; focus.moveFocus(FocusDirection.Down)
            }),
            shape = shape,
            modifier = modifier.focusRequester(requester).onFocusChanged {
                if (it.isFocused) hadFocus = true else if (hadFocus) editing = false
            },
        )
        LaunchedEffect(Unit) { requester.requestFocus(); keyboard?.show() }
    } else {
        Row(
            modifier
                .tvFocus(shape, 1.03f)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { editing = true }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(
                query.ifBlank { "Buscar…" }, Modifier.padding(start = 10.dp).weight(1f), maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (query.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (query.isNotBlank()) Text(
                "✕", color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { onQuery("") }.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun DropdownChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String, selected: String?, options: List<String>, onSelect: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected != null,
            onClick = { open = true },
            label = { Text(selected ?: label) },
            leadingIcon = { Icon(icon, null, Modifier.size(16.dp)) },
            modifier = Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(8.dp)),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Todos") }, onClick = { onSelect(null); open = false })
            options.forEach { o ->
                DropdownMenuItem(text = { Text(o) }, onClick = { onSelect(o); open = false })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupList(
    groups: List<Group>?, selected: String?,
    onClick: (Group?) -> Unit, onLong: (Group) -> Unit, modifier: Modifier,
) {
    LazyColumn(modifier.padding(start = 8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item { GroupRow("Todas", null, selected == null, false, { onClick(null) }, {}) }
        items(groups.orEmpty(), key = { it.name }) { g ->
            GroupRow(g.name, g.count, selected == g.name, g.locked, { onClick(g) }, { onLong(g) })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupRow(name: String, count: Int?, selected: Boolean, locked: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp, horizontal = 4.dp)
            .tvFocus(shape, 1.02f)
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (locked) Icon(Icons.Default.Lock, "Bloqueada", Modifier.size(16.dp).padding(end = 4.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
        if (count != null) Text("$count", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupChips(groups: List<Group>?, selected: String?, onClick: (Group?) -> Unit, onLong: (Group) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { FilterChip(selected = selected == null, onClick = { onClick(null) }, label = { Text("Todas") }) }
        items(groups.orEmpty(), key = { it.name }) { g ->
            Box(Modifier.combinedClickable(onClick = { onClick(g) }, onLongClick = { onLong(g) })) {
                FilterChip(
                    selected = selected == g.name,
                    onClick = { onClick(g) },
                    label = { Text(if (g.locked) "🔒 ${g.name}" else g.name, maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun Content(
    type: ContentType, list: List<Channel>?, favs: Set<String>,
    vm: BrowseViewModel, main: MainViewModel, filters: BrowseFilters, isTv: Boolean, modifier: Modifier,
) {
    // Al cambiar de categoría o búsqueda la lista empieza arriba (no salta a mitad)
    val resetKey = Triple(filters.group, filters.quick, filters.query)
    val gridState = remember(resetKey) { LazyGridState() }
    val listState = remember(resetKey) { LazyListState() }
    Box(modifier) {
        when {
            list == null -> LoadingBox()
            list.isEmpty() -> EmptyState("Sin resultados", "Prueba con otra categoría o cambia los filtros.")
            type == ContentType.LIVE -> LazyColumn(state = listState, contentPadding = PaddingValues(8.dp)) {
                items(list, key = { it.key }) { c ->
                    ChannelRow(c, c.key in favs, vm, onOpen = { main.open(c) }, onFav = { vm.toggleFavorite(c) })
                }
            }
            else -> LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(if (isTv) 124.dp else 140.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(list, key = { it.key }) { c ->
                    PosterCard(c, c.key in favs, onOpen = { main.open(c) }, onFav = { vm.toggleFavorite(c) })
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelRow(c: Channel, favorite: Boolean, vm: BrowseViewModel, onOpen: () -> Unit, onFav: () -> Unit) {
    // Programa actual y siguiente, cargados de forma perezosa por fila
    val nowNext by produceState(NowNext(null, null), c.key) { value = vm.nowNext(c) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp, horizontal = 4.dp)
            .tvFocus(shape, 1.02f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onOpen, onLongClick = onFav)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(c.logo, c.name, 52.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            nowNext.now?.let { p ->
                Text(
                    "${formatTime(p.start)} ${p.title}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(
                    progress = { p.progress() },
                    modifier = Modifier.fillMaxWidth(0.6f).padding(vertical = 3.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            nowNext.next?.let { p ->
                Text(
                    "Después ${formatTime(p.start)} ${p.title}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (c.catchupDays > 0) Text(
                "Catch-up ${c.catchupDays} d", color = MaterialTheme.colorScheme.secondary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        IconButton(onClick = onFav) {
            Icon(
                if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favorito",
                tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PosterCard(c: Channel, favorite: Boolean, onOpen: () -> Unit, onFav: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .tvFocus(shape, 1.06f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onOpen, onLongClick = onFav)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            if (c.logo != null) AsyncImage(
                model = c.logo, contentDescription = c.name,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            ) else Text(
                c.name, Modifier.align(Alignment.Center).padding(8.dp),
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
            )
            if (favorite) Icon(
                Icons.Default.Favorite, null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp),
            )
            c.rating?.toDoubleOrNull()?.takeIf { it > 0 }?.let { r ->
                Text(
                    "★ %.1f".format(r), color = Color.Black, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                        .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        // Título siempre en el mismo alto (2 líneas) para que las filas queden parejas
        val (title, year) = remember(c.name) { splitYear(c.name) }
        Column(Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                lineHeight = 17.sp,
            )
            if (year != null) Text(
                year, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Spacer(Modifier.size(2.dp))
    }
}

private val YEAR_RE = Regex("""\s*[\(\[]((?:19|20)\d{2})[\)\]]\s*$""")

/** "Dragones (2011)" → ("Dragones", "2011"). */
internal fun splitYear(name: String): Pair<String, String?> {
    val m = YEAR_RE.find(name) ?: return name.trim() to null
    return name.substring(0, m.range.first).trim().ifBlank { name } to m.groupValues[1]
}
