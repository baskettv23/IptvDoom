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
import androidx.compose.material.icons.filled.Cloud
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

/** Destinos principales de la app. */
enum class Dest(val route: String, val label: String, val icon: ImageVector) {
    LIVE("live", "En vivo", Icons.Default.LiveTv),
    MOVIES("movies", "Películas", Icons.Default.Movie),
    SERIES("series", "Series", Icons.Default.Theaters),
    GUIDE("guide", "Guía", Icons.Default.ViewTimeline),
    FAVORITES("favorites", "Favoritos", Icons.Default.Favorite),
    SEARCH("search", "Buscar", Icons.Default.Search),
    RECORDINGS("recordings", "Grabaciones", Icons.Default.FiberManualRecord),
    DISCOVER("discover", "Explorar", Icons.Default.Explore),
    CLOUD("cloud", "Nube", Icons.Default.Cloud),
    PLAYLISTS("playlists", "Listas", Icons.AutoMirrored.Filled.PlaylistPlay),
    ADDONS("addons", "Addons", Icons.Default.Widgets),
    PLUGINS("plugins", "Plugins Nuvio", Icons.Default.Hub),
    SERVICES("services", "Servicios", Icons.Default.Extension),
    SETTINGS("settings", "Ajustes", Icons.Default.Settings),
    MORE("more", "Más", Icons.Default.Menu),
}

private val railDests = Dest.entries.filter { it != Dest.MORE }
private val bottomDests = listOf(Dest.LIVE, Dest.MOVIES, Dest.SERIES, Dest.GUIDE, Dest.MORE)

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

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val backStack by nav.currentBackStackEntryAsState()
        val current = backStack?.destination?.route

        Scaffold(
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
                    // Barra lateral desplazable: en TV caben todos los destinos
                    NavigationRail(Modifier.fillMaxHeight()) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text(
                                "DOOM", style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(12.dp)
                            )
                            railDests.forEach { d ->
                                NavigationRailItem(
                                    selected = current == d.route,
                                    onClick = { nav.navigateTop(d.route) },
                                    icon = { Icon(d.icon, d.label) },
                                    label = { Text(d.label) },
                                    modifier = Modifier.tvFocus(),
                                )
                            }
                            // Botón de actualización de la APK
                            NavigationRailItem(
                                selected = false,
                                onClick = vm::checkUpdate,
                                icon = { Icon(Icons.Default.SystemUpdate, "Actualizar") },
                                label = { Text("Actualizar") },
                                modifier = Modifier.tvFocus(),
                            )
                        }
                    }
                }
                Column(Modifier.fillMaxSize()) {
                    OfflineBanner(!online)
                    NavHost(
                        navController = nav,
                        startDestination = Dest.LIVE.route,
                        enterTransition = { fadeIn() },
                        exitTransition = { fadeOut() },
                    ) {
                        composable(Dest.LIVE.route) { BrowseScreen(ContentType.LIVE, vm, onAddPlaylist = { nav.navigateTop(Dest.PLAYLISTS.route) }) }
                        composable(Dest.MOVIES.route) { BrowseScreen(ContentType.MOVIE, vm, onAddPlaylist = { nav.navigateTop(Dest.PLAYLISTS.route) }) }
                        composable(Dest.SERIES.route) { BrowseScreen(ContentType.SERIES, vm, onAddPlaylist = { nav.navigateTop(Dest.PLAYLISTS.route) }) }
                        composable(Dest.GUIDE.route) { GuideScreen(vm) }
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

/** Navega a un destino principal sin apilar pantallas repetidas. */
private fun NavHostController.navigateTop(route: String) {
    navigate(route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
