package io.github.aethermusic.android.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.data.Loaded
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.PagedHandle
import io.github.aethermusic.android.ui.QueryHandle
import io.github.aethermusic.android.ui.RELEASE_TYPE_LABELS
import io.github.aethermusic.android.ui.components.BoxButton
import io.github.aethermusic.android.ui.components.Busy
import io.github.aethermusic.android.ui.components.Choice
import io.github.aethermusic.android.ui.components.Failure
import io.github.aethermusic.android.ui.components.HScroll
import io.github.aethermusic.android.ui.components.Menu
import io.github.aethermusic.android.ui.components.MenuEntry
import io.github.aethermusic.android.ui.components.Notice
import io.github.aethermusic.android.ui.components.Page
import io.github.aethermusic.android.ui.components.Segments
import io.github.aethermusic.android.ui.components.Tile
import io.github.aethermusic.android.ui.components.TileGrid
import io.github.aethermusic.android.ui.components.albumTile
import io.github.aethermusic.android.ui.components.artistTile
import io.github.aethermusic.android.ui.components.groupingTile
import io.github.aethermusic.android.ui.components.playlistTile
import io.github.aethermusic.android.ui.components.wide
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.discoverySeed
import io.github.aethermusic.android.ui.pagedQuery
import io.github.aethermusic.android.ui.query
import io.github.aethermusic.opensubsonic.Album
import io.github.aethermusic.opensubsonic.DiscoveryPage
import io.github.aethermusic.opensubsonic.Playlist

private const val PAGE = 48

private enum class View(val id: String, val label: String, val icon: Int) {
    Discover("discover", "Discover", R.drawable.ms_explore),
    Artists("artists", "Artists", R.drawable.ms_artist),
    Collections("groupings", "Collections", R.drawable.ms_collections_bookmark),
    Albums("albums", "Albums", R.drawable.ms_album),
}

/** The discovery feed mixes albums and playlists. */
sealed interface DiscoveryItem {
    val id: String

    data class OfAlbum(val album: Album) : DiscoveryItem {
        override val id get() = album.id
    }

    data class OfPlaylist(val playlist: Playlist) : DiscoveryItem {
        override val id get() = playlist.id
    }
}

fun discoveryItems(page: DiscoveryPage): List<DiscoveryItem> =
    (page.album.map { (it.rank ?: 0) to DiscoveryItem.OfAlbum(it) } + page.playlist.map { (it.rank ?: 0) to DiscoveryItem.OfPlaylist(it) })
        .sortedBy { it.first }.map { it.second }

@Composable
fun discoveryTile(item: DiscoveryItem): Tile = when (item) {
    is DiscoveryItem.OfAlbum -> albumTile(item.album)
    is DiscoveryItem.OfPlaylist -> playlistTile(item.playlist)
}

private fun offeredViews(ids: List<String>?): List<View> =
    View.entries.filter { it.id in ids.orEmpty() }.ifEmpty { listOf(View.Discover, View.Artists, View.Albums) }

private fun viewToShow(offered: List<View>, chosen: View?, default: String?): View =
    chosen?.takeIf { it in offered } ?: offered.find { it.id == default } ?: offered.first()

/** @param folder one library, or null for all of them together. */
@Composable
fun LibraryScreen(folder: Int?) {
    val app = LocalApp.current
    val folders = query("folders") { musicFolders() }
    val library = folders.data?.folders?.find { it.id == folder }
    val views = offeredViews(if (folder == null) folders.data?.catalog?.views else library?.views)
    var chosen by rememberSaveable { mutableStateOf<View?>(null) }
    val view = viewToShow(views, chosen, library?.defaultView)
    var favorites by rememberSaveable { mutableStateOf(false) }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    val layout = app.settings.listLayout("library-${view.id}")
    val list by layout.flow.collectAsStateWithLifecycle()

    val starrable = view == View.Albums || view == View.Artists
    val onlyFavorites = favorites && starrable
    val carried = if (view == View.Albums && !onlyFavorites) carriedTypes(folder) else emptyMap()

    val body: Body = when {
        // Until the folder says how it opens, any view shown could be the wrong one.
        folder != null && folders.data == null && folders.state.loading -> Body("") { Busy() }
        onlyFavorites -> favoritesBody(view, folder, list)
        view == View.Discover -> discoverBody(folder, list)
        view == View.Artists -> artistsBody(folder, list)
        view == View.Collections -> collectionsBody(folder, list)
        else -> albumsBody(folder, type?.takeIf { it in carried }, list)
    }

    Page(library?.name ?: "Library", body.summary, actions = {
        if (views.size > 1) Segments(views.map { Choice(it, it.label, it.icon) }, view, { chosen = it }, iconsOnly = true)
        if (carried.size > 1) TypeFilter(carried, type) { type = it }
        if (starrable) BoxButton(if (favorites) R.drawable.ms_favorite else R.drawable.mso_favorite, "Favorites only", { favorites = !favorites }, active = favorites)
        LayoutMenu(list) { layout.value = it }
    }) { body.content() }
}

@Composable
private fun TypeFilter(carried: Map<String, String>, type: String?, onChange: (String?) -> Unit) = HScroll {
    Segments(listOf(Choice<String?>(null, "All")) + carried.map { Choice(it.key, it.value) }, type?.takeIf { it in carried }, onChange)
}

@Composable
private fun LayoutMenu(list: Boolean, onChange: (list: Boolean) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    BoxButton(R.drawable.ms_more_vert, "View options", { open = true }, active = open)
    Menu(open, { open = false }, listOf(
        if (list) MenuEntry("Show as grid", R.drawable.ms_grid_view) { onChange(false) }
        else MenuEntry("Show as list", R.drawable.ms_view_list) { onChange(true) },
    ))
}

/** The release types that [folder] has albums of, with their labels. */
@Composable
private fun carriedTypes(folder: Int?): Map<String, String> {
    val types = query("types-$folder") { releaseTypes(folder) }.data.orEmpty()
    return RELEASE_TYPE_LABELS.filterKeys { t -> types.any { it.name.equals(t, ignoreCase = true) && it.albumCount > 0 } }
}

/** A view's count for the header, and its items. */
private class Body(val summary: String, val content: @Composable () -> Unit)

@Composable
private fun discoverBody(folder: Int?, list: Boolean): Body {
    val feed = pagedQuery("discover-$folder", PAGE, Change.Playlists, id = DiscoveryItem::id) { offset ->
        discoveryItems(catalog.get(client.discovery(PAGE, offset, discoverySeed(), folder)))
    }
    return Body(count(feed.state.items.size, "item").let { if (feed.state.done || it.isEmpty()) it else it.replace(" ", "+ ") }) {
        PagedTiles(feed, list, DiscoveryItem::id, "Nothing to discover yet") { discoveryTile(it) }
    }
}

@Composable
private fun albumsBody(folder: Int?, type: String?, list: Boolean): Body {
    val total = query("total-$folder-$type") { albumTotal(folder, type) }.data
    val albums = pagedQuery("albums-$folder-$type", PAGE, id = Album::id) { offset ->
        catalog.get(client.albumList("alphabeticalByName", PAGE, offset, folder, type))
    }
    return Body(if (type == null) count(total, "album") else count(total, "release")) {
        PagedTiles(albums, list, Album::id, "No albums here yet") { albumTile(it) }
    }
}

@Composable
private fun artistsBody(folder: Int?, list: Boolean): Body {
    val artists = query("artists-$folder") { artists(folder) }
    return Body(count(artists.data?.size, "artist")) { Tiles(artists, list, { it.id }, "No artists here yet") { artistTile(it) } }
}

@Composable
private fun collectionsBody(folder: Int?, list: Boolean): Body {
    val groupings = query("groupings-$folder") { groupings(folder) }
    return Body(count(groupings.data?.size, "collection")) { Tiles(groupings, list, { it.id }, "No collections here yet") { groupingTile(it) } }
}

@Composable
private fun favoritesBody(view: View, folder: Int?, list: Boolean): Body {
    val starred = query("starred-$folder", Change.Stars) { starred(folder) }
    val n = if (view == View.Albums) starred.data?.album?.size else starred.data?.artist?.size
    return Body(count(n, "favorite")) {
        if (view == View.Albums) Tiles(starred.pick { it.album }, list, { it.id }, "No favorites yet") { albumTile(it) }
        else Tiles(starred.pick { it.artist }, list, { it.id }, "No favorites yet") { artistTile(it) }
    }
}

fun <T, R> QueryHandle<T>.pick(f: (T) -> R) =
    QueryHandle(Loaded(state.data?.let(f), state.loading, state.error), reload)

/** A whole list from one answer, with its loading, empty and failed states. */
@Composable
fun <T> Tiles(query: QueryHandle<List<T>>, list: Boolean, key: (T) -> Any, empty: String, tile: @Composable (T) -> Tile) {
    val items = query.data
    when {
        !items.isNullOrEmpty() -> TileGrid(items, list, key, tile)
        query.state.loading -> Busy()
        query.state.error != null -> Failure(query.state.error, query.reload)
        else -> Notice(R.drawable.ms_library_music, empty)
    }
}

@Composable
private fun <T> PagedTiles(paged: PagedHandle<T>, list: Boolean, key: (T) -> Any, empty: String, tile: @Composable (T) -> Tile) {
    val s = paged.state
    when {
        s.items.isNotEmpty() -> TileGrid(s.items, list, key, tile, onEnd = { if (s.error == null) paged.more() }, footer = {
            if (s.loading) wide { Busy() }
            if (s.error != null) wide { Failure(s.error, paged.more) }
        })
        s.loading -> Busy()
        s.error != null -> Failure(s.error, paged.more)
        else -> Notice(R.drawable.ms_library_music, empty)
    }
}
