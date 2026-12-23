package io.github.aethermusic.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.aethermusic.android.Container
import io.github.aethermusic.android.R
import io.github.aethermusic.android.ui.components.LocalSongSheet
import io.github.aethermusic.android.ui.components.SongSheet
import io.github.aethermusic.android.ui.components.SongSheetHost
import io.github.aethermusic.android.ui.components.Sym
import io.github.aethermusic.android.ui.screens.AboutScreen
import io.github.aethermusic.android.ui.screens.AlbumScreen
import io.github.aethermusic.android.ui.screens.ArtistScreen
import io.github.aethermusic.android.ui.screens.BrowseScreen
import io.github.aethermusic.android.ui.screens.GenreScreen
import io.github.aethermusic.android.ui.screens.GenresScreen
import io.github.aethermusic.android.ui.screens.GroupingScreen
import io.github.aethermusic.android.ui.screens.LibraryScreen
import io.github.aethermusic.android.ui.screens.LoginScreen
import io.github.aethermusic.android.ui.screens.OfflineScreen
import io.github.aethermusic.android.ui.screens.PlaylistScreen
import io.github.aethermusic.android.ui.screens.PlaylistsScreen
import io.github.aethermusic.android.ui.screens.RadioScreen
import io.github.aethermusic.android.ui.screens.SearchScreen
import io.github.aethermusic.android.ui.screens.SettingsScreen
import io.github.aethermusic.android.ui.screens.StationScreen
import io.github.aethermusic.android.ui.screens.WishlistAddScreen
import io.github.aethermusic.android.ui.screens.WishlistScreen
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.android.ui.theme.AetherTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** @param openPlayer emits when the user came in through the playback notification. */
@Composable
fun Root(app: Container, openPlayer: Flow<Unit>) {
    val theme by app.settings.theme.flow.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalApp provides app) {
        AetherTheme(theme) {
            val state by app.session.state.collectAsStateWithLifecycle()
            var stayOffline by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(state.expired) { if (!state.expired) stayOffline = false }
            when {
                state.session == null -> LoginScreen()
                state.expired && !stayOffline -> LoginScreen(onCancel = { stayOffline = true })
                else -> Shell(openPlayer) { stayOffline = false }
            }
        }
    }
}

@Composable
private fun Shell(openPlayer: Flow<Unit>, signIn: () -> Unit) {
    val app = LocalApp.current
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val sheet = remember { PlayerSheet(scope) }
    val songSheet = remember { SongSheet() }
    val snackbar = remember { SnackbarHostState() }
    val c = Aether.colors
    val playing = app.player.state.collectAsStateWithLifecycle().value.current != null
    LaunchedEffect(Unit) { openPlayer.collect { sheet.openPlaying() } }
    LaunchedEffect(Unit) {
        app.messages.messages.collect {
            snackbar.currentSnackbarData?.dismiss()
            scope.launch { snackbar.showSnackbar(it) }
        }
    }
    CompositionLocalProvider(LocalNav provides nav, LocalSongSheet provides songSheet) {
        Box(Modifier.fillMaxSize().background(c.background)) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    NavHost(nav, "home", enterTransition = { fadeIn() }, exitTransition = { fadeOut() }) {
                        fun NavBackStackEntry.arg(name: String) = arguments?.getString(name)
                        composable("home") { BrowseScreen() }
                        composable("library?folder={folder}") { LibraryScreen(it.arg("folder")?.toIntOrNull()) }
                        composable("album/{id}") { AlbumScreen(it.arg("id")!!) }
                        composable("artist/{id}") { ArtistScreen(it.arg("id")!!) }
                        composable("grouping/{id}") { GroupingScreen(it.arg("id")!!) }
                        composable("playlists") { PlaylistsScreen() }
                        composable("playlist/{id}") { PlaylistScreen(it.arg("id")!!) }
                        composable("genres") { GenresScreen() }
                        composable("genre/{name}") { GenreScreen(it.arg("name")!!) }
                        composable("radio") { RadioScreen() }
                        composable("station/{id}") { StationScreen(it.arg("id")!!) }
                        composable("search") { SearchScreen() }
                        composable("wishlist") { WishlistScreen() }
                        composable("wishlist/add") { WishlistAddScreen() }
                        composable("offline") { OfflineScreen() }
                        composable("settings?tab={tab}") { SettingsScreen(it.arg("tab")) }
                        composable("about") { AboutScreen() }
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (playing) 0.dp else 24.dp))
                }
                OfflineBanner(signIn)
                if (playing) MiniPlayer(sheet) else Spacer(Modifier.navigationBarsPadding())
            }
            NowPlaying(sheet)
            SongSheetHost(songSheet)
        }
    }
}

@Composable
private fun OfflineBanner(signIn: () -> Unit) {
    val app = LocalApp.current
    val c = Aether.colors
    val offline by app.connectivity.offline.collectAsStateWithLifecycle()
    val forced by app.settings.forceOffline.flow.collectAsStateWithLifecycle()
    val expired = app.session.state.collectAsStateWithLifecycle().value.expired
    AnimatedVisibility(offline) {
        Row(Modifier.fillMaxWidth().background(c.subtle).padding(start = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Sym(R.drawable.ms_cloud_off, null, size = 18.dp)
            Text(
                if (expired) "Your session has expired" else if (forced) "Offline mode" else "The server cannot be reached",
                Modifier.weight(1f), color = c.text, fontSize = 14.sp,
            )
            TextButton({
                when {
                    expired -> signIn()
                    forced -> app.settings.forceOffline.value = false
                    else -> app.connectivity.probeNow()
                }
            }) { Text(if (expired) "Sign in" else if (forced) "Go online" else "Try again") }
        }
    }
}
