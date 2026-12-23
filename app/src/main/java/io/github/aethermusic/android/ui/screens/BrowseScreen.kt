package io.github.aethermusic.android.ui.screens

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.QueryHandle
import io.github.aethermusic.android.ui.apiQuery
import io.github.aethermusic.android.ui.components.BoxButton
import io.github.aethermusic.android.ui.components.Busy
import io.github.aethermusic.android.ui.components.CardView
import io.github.aethermusic.android.ui.components.ConfirmDialog
import io.github.aethermusic.android.ui.components.Corner
import io.github.aethermusic.android.ui.components.Gutter
import io.github.aethermusic.android.ui.components.Heading
import io.github.aethermusic.android.ui.components.Menu
import io.github.aethermusic.android.ui.components.MenuEntry
import io.github.aethermusic.android.ui.components.Sym
import io.github.aethermusic.android.ui.components.Tile
import io.github.aethermusic.android.ui.components.Wordmark
import io.github.aethermusic.android.ui.components.albumTile
import io.github.aethermusic.android.ui.components.genreTile
import io.github.aethermusic.android.ui.components.libraryIcon
import io.github.aethermusic.android.ui.components.playlistTile
import io.github.aethermusic.android.ui.components.stationTile
import io.github.aethermusic.android.ui.discoverySeed
import io.github.aethermusic.android.ui.query
import io.github.aethermusic.android.ui.theme.Aether

private const val SHELF = 10
private const val TAPS_FOR_HIDDEN_THEMES = 7

@Composable
fun BrowseScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = Aether.colors
    val session = app.session.state.collectAsStateWithLifecycle().value.session
    val folders = query("folders") { musicFolders() }
    val discover = query("discover", Change.Playlists) { discovery(SHELF, 0, app.discoverySeed(), null) }
    val playlists = query("playlists", Change.Playlists) { playlists() }
    val genres = query("genres") { genres() }
    val stations = query("stations", Change.Radio) { radioStations() }

    Column(Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.statusBars)) {
        BrowseHeader()
        HorizontalDivider(color = c.border)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            item("discover") {
                Shelf("Library", R.drawable.ms_explore, "library", discover.pick(::discoveryItems), { it.id }) { discoveryTile(it) }
            }
            items(folders.data?.folders.orEmpty(), key = { "folder-${it.id}" }) { folder ->
                val newest = query("newest-${folder.id}") { albumList("newest", SHELF, folder = folder.id) }
                Shelf(folder.name, libraryIcon(folder.icon), "library?folder=${folder.id}", newest, { it.id }) { albumTile(it) }
            }
            item("playlists") { Shelf("Playlists", R.drawable.ms_queue_music, "playlists", playlists, { it.id }, hideEmpty = true) { playlistTile(it) } }
            item("genres") { Shelf("Genres", R.drawable.ms_genres, "genres", genres, { it.value }, hideEmpty = true) { genreTile(it) } }
            item("radio") { Shelf("Radio", R.drawable.ms_radio, "radio", stations, { it.id }, hideEmpty = true) { stationTile(it) } }
            item("offline") { OfflineEntry() }
            if (session?.admin == true && session.managementApi) item("wishlist") { WishlistEntry() }
        }
    }
}

@Composable
private fun BrowseHeader() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val c = Aether.colors
    val session = app.session.state.collectAsStateWithLifecycle().value.session
    var menu by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    Row(
        Modifier.fillMaxWidth().height(66.dp).padding(horizontal = Gutter),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.clip(Corner).clickable {
                if (++taps == TAPS_FOR_HIDDEN_THEMES && !app.settings.hiddenThemes.value) {
                    app.settings.hiddenThemes.value = true
                    app.messages.show("Two more themes in User settings")
                }
            },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Image(painterResource(R.drawable.brand_mark), null, Modifier.size(28.dp))
            Wordmark(22.sp)
        }
        Box(Modifier.weight(1f))
        BoxButton(R.drawable.ms_search, "Search", { nav.navigate("search") })
        Box {
            BoxButton(R.drawable.ms_more_vert, "Menu", { menu = true }, active = menu)
            Menu(menu, { menu = false }, listOfNotNull(
                MenuEntry("User settings", R.drawable.ms_person) { nav.navigate("settings") },
                // Running a server is desk work: the web UI already does it in full.
                if (session?.admin == true) MenuEntry("Admin", R.drawable.ms_settings) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, "${session.server}/settings".toUri()))
                } else null,
                MenuEntry("About", R.drawable.ms_info) { nav.navigate("about") },
                MenuEntry(if (session?.canSignOut == true) "Log out" else "Change server", R.drawable.ms_logout, divided = true) { leaving = true },
            ))
        }
    }
    if (leaving) {
        val signOut = session?.canSignOut == true
        ConfirmDialog(
            if (signOut) "Log out?" else "Change server?", "The songs kept on this phone will be removed.",
            if (signOut) "Log out" else "Change server", { leaving = false },
        ) { app.session.signOut() }
    }
}

@Composable
private fun ShelfHeading(title: String, @DrawableRes icon: Int, route: String) {
    val nav = LocalNav.current
    val c = Aether.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { nav.navigate(route) }.padding(horizontal = Gutter, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Sym(icon, null, size = 20.dp, tint = c.text)
        Heading(title, Modifier.weight(1f), 17.sp)
        Text("See all", color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Sym(R.drawable.ms_chevron_right, null, size = 16.dp, tint = c.accent)
    }
}

@Composable
private fun <T> Shelf(
    title: String, @DrawableRes icon: Int, route: String, query: QueryHandle<List<T>>, key: (T) -> Any,
    hideEmpty: Boolean = false, tile: @Composable (T) -> Tile,
) {
    val c = Aether.colors
    val items = query.data
    if (hideEmpty && items.isNullOrEmpty() && query.state.error == null) return
    Column(Modifier.padding(bottom = 8.dp)) {
        ShelfHeading(title, icon, route)
        when {
            !items.isNullOrEmpty() -> LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items.take(SHELF), key = key) { CardView(tile(it), Modifier.width(144.dp)) }
            }
            query.state.loading -> Busy()
            else -> Text(query.state.error ?: "Nothing here yet", Modifier.padding(horizontal = Gutter, vertical = 8.dp), color = c.textDim, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Entry(title: String, @DrawableRes icon: Int, route: String, text: String) {
    ShelfHeading(title, icon, route)
    Text(text, Modifier.padding(start = 40.dp, end = Gutter, bottom = 12.dp), color = Aether.colors.textDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun OfflineEntry() {
    val contents by LocalApp.current.offline.contents.collectAsStateWithLifecycle()
    val n = contents.complete.size
    Entry("On this phone", R.drawable.ms_offline_pin, "offline", if (n == 0) "Songs you play are kept here for offline use" else "$n ${if (n == 1) "song" else "songs"} ready to play offline")
}

@Composable
private fun WishlistEntry() {
    val wishlist = apiQuery("wishlist", Change.Wishlist) { api.wishlist() }
    val items = wishlist.data
    Entry("Wishlist", R.drawable.ms_bookmark_heart, "wishlist", when {
        items == null -> wishlist.state.error.orEmpty()
        items.isEmpty() -> "Nothing on your wishlist yet"
        else -> wishlistSummary(items)
    })
}
