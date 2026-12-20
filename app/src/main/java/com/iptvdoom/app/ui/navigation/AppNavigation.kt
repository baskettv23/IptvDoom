package com.iptvdoom.app.ui.navigation

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CollectionsBookmark
import com.iptvdoom.app.ui.screens.sagas.SagaDetailScreen
import com.iptvdoom.app.ui.screens.sagas.SagasScreen
import com.iptvdoom.app.ui.screens.collections.CollectionFolderScreen
import com.iptvdoom.app.ui.screens.collections.CollectionsScreen
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Theaters
import androidx.compose.material.icons.filled.ViewTimeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import com.iptvdoom.app.ui.components.TvBringIntoViewSpec
import com.iptvdoom.app.ui.components.rememberIsTv
import com.iptvdoom.app.ui.components.MovieBackdrop
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.player.PlayerActivity
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.UiEvent
import com.iptvdoom.app.ui.components.OfflineBanner
import com.iptvdoom.app.ui.components.PinDialog
import com.iptvdoom.app.ui.components.UpdateDialog
import com.iptvdoom.app.ui.screens.debrid.DebridScreen
import com.iptvdoom.app.ui.screens.addons.AddonsScreen
import com.iptvdoom.app.ui.screens.addons.NuvioPluginsScreen
import com.iptvdoom.app.ui.screens.discover.AddonDetailScreen
import com.iptvdoom.app.ui.screens.discover.DiscoverScreen
import com.iptvdoom.app.ui.screens.discover.CatalogGridScreen
import com.iptvdoom.app.ui.screens.integrations.IntegrationsScreen
import com.iptvdoom.app.ui.screens.movie.MovieDetailScreen
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.ui.screens.epg.GuideScreen
import com.iptvdoom.app.ui.screens.favorites.FavoritesScreen
import com.iptvdoom.app.ui.screens.home.MoreScreen
import com.iptvdoom.app.ui.screens.live.BrowseScreen
import com.iptvdoom.app.ui.screens.playlists.PlaylistsScreen
import com.iptvdoom.app.ui.screens.recordings.RecordingsScreen
import com.iptvdoom.app.ui.screens.search.SearchScreen
import com.iptvdoom.app.ui.screens.series.SeriesDetailScreen
import com.iptvdoom.app.ui.screens.settings.SettingsScreen

/** Elemento del menú lateral: icono y nombre con su color, pastilla al estar seleccionado. */
@Composable
private fun RailItem(label: String, icon: ImageVector, color: Color, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(
                when {
                    focused -> color.copy(alpha = 0.32f)
                    selected -> color.copy(alpha = 0.16f)
                    else -> Color.Transparent
                }
            )
            .border(if (focused) 2.dp else 0.dp, if (focused) color else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        Text(
            label, color = if (selected || focused) color else color.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp),
        )
    }
}

/** Destinos principales de la app. */
enum class Dest(val route: String, val label: String, val icon: ImageVector, val color: Long = 0xFFB0BEC5) {
    HOME("home", "Inicio", Icons.Default.Home, 0xFFE8C26A),
    LIVE("live", "En vivo", Icons.Default.LiveTv, 0xFFFF5252),
    MOVIES("movies", "Películas", Icons.Default.Movie, 0xFFFFB300),
    SERIES("series", "Series", Icons.Default.Theaters, 0xFF7C4DFF),
    SPORTS("sports", "Deportes", Icons.Default.EmojiEvents, 0xFFFF1744),
    ROULETTE("roulette", "¿Qué veo hoy?", Icons.Default.Casino, 0xFFFFD54F),
    SAGAS("sagas", "Sagas", Icons.Default.CollectionsBookmark, 0xFFFF9100),
    COLLECTIONS("collections", "Colecciones", Icons.Default.ViewModule, 0xFFFFAB40),
    GUIDE("guide", "Guía", Icons.Default.ViewTimeline, 0xFF00E5FF),
    FAVORITES("favorites", "Favoritos", Icons.Default.Favorite, 0xFFFF4081),
    SEARCH("search", "Buscar", Icons.Default.Search, 0xFF69F0AE),
    RECORDINGS("recordings", "Grabaciones", Icons.Default.FiberManualRecord, 0xFFFF6E40),
    DISCOVER("discover", "Explorar", Icons.Default.Explore, 0xFF40C4FF),
    CLOUD("cloud", "Nube", Icons.Default.Cloud, 0xFF82B1FF),
    PLAYLISTS("playlists", "Listas", Icons.AutoMirrored.Filled.PlaylistPlay, 0xFFFFD740),
    ADDONS("addons", "Addons", Icons.Default.Widgets, 0xFFB2FF59),
    PLUGINS("plugins", "Plugins Nuvio", Icons.Default.Hub, 0xFFEA80FC),
    SERVICES("services", "Servicios", Icons.Default.Extension, 0xFF64FFDA),
    PROFILES("profiles", "Perfiles", Icons.Default.Face, 0xFFFF8A65),
    SETTINGS("settings", "Ajustes", Icons.Default.Settings, 0xFFCFD8DC),
    MORE("more", "Más", Icons.Default.Menu, 0xFFCFD8DC),
}

private val railDests = Dest.entries.filter { it != Dest.MORE && it != Dest.RECORDINGS }
private val bottomDests = listOf(Dest.HOME, Dest.LIVE, Dest.MOVIES, Dest.SERIES, Dest.MORE)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AppRoot(vm: MainViewModel) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val online by vm.online.collectAsState()
    val pinRequest by vm.pinRequest.collectAsState()

    // Eventos de un solo uso: abrir reproductor, series, mensajes
    LaunchedEffect(Unit) {
        vm.events.collect { e ->
            when (e) {
                UiEvent.OpenPlayer -> PlayerActivity.start(context)
                is UiEvent.OpenSeries -> nav.navigate("seriesDetail/${android.net.Uri.encode(e.key)}")
                is UiEvent.OpenMovie -> nav.navigate("movieDetail/${android.net.Uri.encode(e.key)}")
                is UiEvent.Message -> snackbar.showSnackbar(e.text)
            }
        }
    }

    // Diálogo del actualizador (al iniciar si hay versión nueva o desde el botón)
    UpdateDialog(vm)

    if (pinRequest != null) {
        PinDialog(
            title = "Categoría bloqueada",
            onDismiss = vm::pinDismissed,
            verify = { vm.verifyPin(it) },
            onSuccess = vm::pinAccepted,
        )
    }

    // En la TV el desplazamiento con el D-pad es estable (sin brincos)
    val isTv = rememberIsTv()
    val defaultSpec = LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides if (isTv) TvBringIntoViewSpec else defaultSpec) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            val backStack by nav.currentBackStackEntryAsState()
            val current = backStack?.destination?.route

            // Al pulsar Atrás en la pantalla principal: preguntar antes de salir.
            // Va antes del NavHost: cuando hay pantallas para volver, Atrás las cierra como siempre.
            var askExit by remember { mutableStateOf(false) }
            val canGoBack = backStack != null && nav.previousBackStackEntry != null
            androidx.activity.compose.BackHandler(enabled = !canGoBack) { askExit = true }
            if (askExit) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { askExit = false },
                    title = { Text("Salir de IptvDoom") },
                    text = { Text("¿Quieres salir de la app?") },
                    confirmButton = {
                        androidx.compose.material3.Button(
                            onClick = { askExit = false; (context as? android.app.Activity)?.finish() },
                            modifier = Modifier.tvFocus(),
                        ) { Text("Sí") }
                    },
                    dismissButton = {
                        val noFocus = remember { androidx.compose.ui.focus.FocusRequester() }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { askExit = false },
                            modifier = Modifier.focusRequester(noFocus).tvFocus(),
                        ) { Text("No") }
                        // "No" enfocado de entrada para no salir por accidente con el control
                        LaunchedEffect(Unit) { runCatching { noFocus.requestFocus() } }
                    },
                )
            }
            val appSettings by vm.settings.collectAsState()
            val backdrop = appSettings?.movieBackdrop == true

            // Fondo de películas aleatorio detrás de todas las pantallas
            if (backdrop) MovieBackdrop()

            Scaffold(
                containerColor = if (backdrop) Color.Transparent else MaterialTheme.colorScheme.background,
                // Con fondo transparente el color de texto por defecto sería negro: forzar el claro del tema
                contentColor = if (backdrop) Color.White else MaterialTheme.colorScheme.onBackground,
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    if (!wide) NavigationBar {
                        bottomDests.forEach { d ->
                            NavigationBarItem(
                                selected = current == d.route,
                                onClick = { nav.navigateTop(d.route) },
                                icon = { Icon(d.icon, d.label) },
                                label = { Text(d.label) },
                            )
                        }
                    }
                },
            ) { padding ->
                Row(Modifier.fillMaxSize().padding(padding)) {
                    if (wide) {
                        // Barra lateral compacta y con colores; desplazable con el D-pad
                        Column(
                            Modifier.fillMaxHeight().width(92.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (backdrop) 0.82f else 1f))
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                "DOOM", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            railDests.forEach { d ->
                                RailItem(d.label, d.icon, Color(d.color), current == d.route) { nav.navigateTop(d.route) }
                            }
                            RailItem("Actualizar", Icons.Default.SystemUpdate, Color(0xFF69F0AE), false, vm::checkUpdate)
                        }
                    }
                    Column(Modifier.fillMaxSize()) {
                        OfflineBanner(!online)
                        NavHost(
                            navController = nav,
                            startDestination = Dest.HOME.route,
                            enterTransition = { fadeIn() },
                            exitTransition = { fadeOut() },
                        ) {
                            composable(Dest.HOME.route) {
                                com.iptvdoom.app.ui.screens.home.HomeScreen(
                                    vm,
                                    onOpen = { type, id -> nav.navigate("addonDetail/${android.net.Uri.encode(type)}/${android.net.Uri.encode(id)}") },
                                    onRoulette = { nav.navigate(Dest.ROULETTE.route) },
                                    onProfiles = { nav.navigate(Dest.PROFILES.route) },
                                    onServices = { nav.navigateTop(Dest.SERVICES.route) },
                                )
                            }
                            composable(Dest.SPORTS.route) {
                                com.iptvdoom.app.ui.screens.sports.SportsScreen(onOpenSite = { urls, title ->
                                    nav.navigate("site?url=${android.net.Uri.encode(urls.joinToString("\n"))}&title=${android.net.Uri.encode(title)}")
                                })
                            }
                            composable(
                                "site?url={url}&title={title}",
                                arguments = listOf(
                                    navArgument("url") { type = NavType.StringType; defaultValue = "" },
                                    navArgument("title") { type = NavType.StringType; defaultValue = "" },
                                ),
                            ) { e ->
                                com.iptvdoom.app.ui.screens.sports.SiteWebScreen(
                                    urls = e.arguments?.getString("url").orEmpty().split("\n").filter { it.isNotBlank() },
                                    title = e.arguments?.getString("title").orEmpty(),
                                    main = vm,
                                    onBack = { nav.popBackStack() },
                                )
                            }
                            composable(Dest.ROULETTE.route) {
                                com.iptvdoom.app.ui.screens.home.RouletteScreen(
                                    onBack = { nav.popBackStack() },
                                    onOpen = { type, id -> nav.navigate("addonDetail/${android.net.Uri.encode(type)}/${android.net.Uri.encode(id)}") },
                                )
                            }
                            composable(Dest.PROFILES.route) {
                                com.iptvdoom.app.ui.screens.home.ProfilesScreen(vm.profiles, onDone = { nav.popBackStack() })
                            }
                            composable(Dest.LIVE.route) { BrowseScreen(ContentType.LIVE, vm, onAddPlaylist = { nav.navigateTop(Dest.PLAYLISTS.route) }) }
                            composable(Dest.MOVIES.route) { BrowseScreen(ContentType.MOVIE, vm, onAddPlaylist = { nav.navigateTop(Dest.PLAYLISTS.route) }) }
                            composable(Dest.SERIES.route) { BrowseScreen(ContentType.SERIES, vm, onAddPlaylist = { nav.navigateTop(Dest.PLAYLISTS.route) }) }
                            composable(Dest.GUIDE.route) { GuideScreen(vm) }
                            composable(Dest.SAGAS.route) { SagasScreen(onOpen = { saga -> nav.navigate("sagaDetail/${saga.id}") }) }
                            composable(
                                "sagaDetail/{id}",
                                arguments = listOf(navArgument("id") { type = NavType.StringType }),
                            ) {
                                SagaDetailScreen(
                                    vm, onBack = { nav.popBackStack() },
                                    onOpenTmdb = { tmdbId -> nav.navigate("addonDetail/movie/${android.net.Uri.encode("tmdb:$tmdbId")}") },
                                )
                            }
                            composable(Dest.COLLECTIONS.route) {
                                CollectionsScreen(onOpenFolder = { c, f ->
                                    nav.navigate("collectionFolder/${android.net.Uri.encode(c)}/${android.net.Uri.encode(f)}")
                                })
                            }
                            composable(
                                "collectionFolder/{collection}/{folder}",
                                arguments = listOf(
                                    navArgument("collection") { type = NavType.StringType },
                                    navArgument("folder") { type = NavType.StringType },
                                ),
                            ) {
                                CollectionFolderScreen(
                                    onBack = { nav.popBackStack() },
                                    onOpen = { m -> nav.navigate("addonDetail/${android.net.Uri.encode(m.type)}/${android.net.Uri.encode(m.id)}") },
                                )
                            }
                            composable(Dest.FAVORITES.route) { FavoritesScreen(vm) }
                            composable(Dest.SEARCH.route) { SearchScreen(vm) }
                            composable(Dest.RECORDINGS.route) { RecordingsScreen(vm) }
                            composable(Dest.PLAYLISTS.route) { PlaylistsScreen(vm) }
                            composable(Dest.SETTINGS.route) { SettingsScreen(vm) }
                            composable(Dest.CLOUD.route) { DebridScreen(vm, onOpenServices = { nav.navigateTop(Dest.SERVICES.route) }) }
                            composable(Dest.SERVICES.route) { IntegrationsScreen() }
                            composable(Dest.ADDONS.route) { AddonsScreen(vm) }
                            composable(Dest.PLUGINS.route) { NuvioPluginsScreen(vm) }
                            composable(Dest.DISCOVER.route) {
                                DiscoverScreen(
                                    onOpen = { m -> nav.navigate("addonDetail/${android.net.Uri.encode(m.type)}/${android.net.Uri.encode(m.id)}") },
                                    onManageAddons = { nav.navigateTop(Dest.ADDONS.route) },
                                    onSeeAll = { ref ->
                                        val e = { s: String -> android.net.Uri.encode(s) }
                                        nav.navigate("catalog/${e(ref.sourceId)}/${e(ref.type)}/${e(ref.id)}")
                                    },
                                )
                            }
                            composable(
                                "catalog/{source}/{type}/{catalog}",
                                arguments = listOf(
                                    navArgument("source") { type = NavType.StringType },
                                    navArgument("type") { type = NavType.StringType },
                                    navArgument("catalog") { type = NavType.StringType },
                                ),
                            ) {
                                CatalogGridScreen(
                                    onOpen = { m -> nav.navigate("addonDetail/${android.net.Uri.encode(m.type)}/${android.net.Uri.encode(m.id)}") },
                                    onBack = { nav.popBackStack() },
                                )
                            }
                            composable(
                                "addonDetail/{type}/{id}",
                                arguments = listOf(
                                    navArgument("type") { type = NavType.StringType },
                                    navArgument("id") { type = NavType.StringType },
                                ),
                            ) { AddonDetailScreen(vm, onBack = { nav.popBackStack() }) }
                            composable(Dest.MORE.route) { MoreScreen(onOpen = { nav.navigate(it.route) }, onUpdate = vm::checkUpdate) }
                            composable(
                                "movieDetail/{key}",
                                arguments = listOf(navArgument("key") { type = NavType.StringType }),
                            ) { MovieDetailScreen(vm, onBack = { nav.popBackStack() }) }
                            composable(
                                "seriesDetail/{key}",
                                arguments = listOf(navArgument("key") { type = NavType.StringType }),
                            ) { SeriesDetailScreen(vm, onBack = { nav.popBackStack() }) }
                        }
                    }
                }
            }
        }
    }
}

/** Navega a un destino principal sin apilar pantallas repetidas. */
private fun NavHostController.navigateTop(route: String) {
    navigate(route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
