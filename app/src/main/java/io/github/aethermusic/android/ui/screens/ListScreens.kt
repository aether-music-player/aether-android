package io.github.aethermusic.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.offline.cacheKey
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.components.ActionDialog
import io.github.aethermusic.android.ui.components.BoxButton
import io.github.aethermusic.android.ui.components.Busy
import io.github.aethermusic.android.ui.components.Choice
import io.github.aethermusic.android.ui.components.Failure
import io.github.aethermusic.android.ui.components.Field
import io.github.aethermusic.android.ui.components.Gutter
import io.github.aethermusic.android.ui.components.HScroll
import io.github.aethermusic.android.ui.components.LayoutSwitch
import io.github.aethermusic.android.ui.components.LocalSongSheet
import io.github.aethermusic.android.ui.components.NewPlaylistDialog
import io.github.aethermusic.android.ui.components.Notice
import io.github.aethermusic.android.ui.components.Page
import io.github.aethermusic.android.ui.components.Segments
import io.github.aethermusic.android.ui.components.SongRow
import io.github.aethermusic.android.ui.components.QuietButton
import io.github.aethermusic.android.ui.components.SearchBox
import io.github.aethermusic.android.ui.components.TileGrid
import io.github.aethermusic.android.ui.components.albumTile
import io.github.aethermusic.android.ui.components.artistTile
import io.github.aethermusic.android.ui.components.genreTile
import io.github.aethermusic.android.ui.components.playlistTile
import io.github.aethermusic.android.ui.components.stationTile
import io.github.aethermusic.android.ui.components.tiles
import io.github.aethermusic.android.ui.components.wide
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.matches
import io.github.aethermusic.android.ui.query
import io.github.aethermusic.android.ui.songLength
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.opensubsonic.Album
import io.github.aethermusic.opensubsonic.RadioStation
import io.github.aethermusic.opensubsonic.SearchResult
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.delay
import java.io.IOException

@Composable
fun PlaylistsScreen() {
    val app = LocalApp.current
    val layout = app.settings.listLayout("playlists")
    val list by layout.flow.collectAsStateWithLifecycle()
    val stars by app.catalog.stars.collectAsStateWithLifecycle()
    var favorites by rememberSaveable { mutableStateOf(false) }
    var public by rememberSaveable { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    val playlists = query("playlists", Change.Playlists) { playlists() }
    val shown = playlists.pick { all -> all.filter { (!favorites || stars[it.id] ?: (it.starred != null)) && (!public || it.public) } }
    Page("Playlists", count(shown.data?.size, "playlist"), actions = {
        BoxButton(if (favorites) R.drawable.ms_favorite else R.drawable.mso_favorite, "Favorites only", { favorites = !favorites }, active = favorites)
        BoxButton(R.drawable.ms_public, "Public only", { public = !public }, active = public)
        LayoutSwitch(list) { layout.value = it }
        BoxButton(R.drawable.ms_add, "New playlist", { creating = true })
    }) { Tiles(shown, list, { it.id }, if (favorites || public) "No playlists match" else "No playlists yet") { playlistTile(it) } }
    if (creating) NewPlaylistDialog(emptyList(), onClose = { creating = false })
}

@Composable
fun GenresScreen() {
    val layout = LocalApp.current.settings.listLayout("genres")
    val list by layout.flow.collectAsStateWithLifecycle()
    val genres = query("genres", Change.Covers) { genres() }
    Page("Genres", count(genres.data?.size, "genre"), titleActions = { LayoutSwitch(list) { layout.value = it } }) {
        Tiles(genres, list, { it.value }, "No genres yet") { genreTile(it) }
    }
}

@Composable
fun RadioScreen() {
    val layout = LocalApp.current.settings.listLayout("radio")
    val list by layout.flow.collectAsStateWithLifecycle()
    val stations = query("stations", Change.Radio) { radioStations() }
    val admin = isAdmin()
    var adding by remember { mutableStateOf(false) }
    Page("Radio", count(stations.data?.size, "station"), actions = {
        LayoutSwitch(list) { layout.value = it }
        if (admin) BoxButton(R.drawable.ms_add, "Add station", { adding = true })
    }) { Tiles(stations, list, { it.id }, "No radio stations yet") { stationTile(it) } }
    if (adding) StationDialog(null) { adding = false }
}

@Composable
fun StationDialog(station: RadioStation?, onClose: () -> Unit) {
    val app = LocalApp.current
    var name by remember { mutableStateOf(station?.name.orEmpty()) }
    var url by remember { mutableStateOf(station?.streamUrl.orEmpty()) }
    var homepage by remember { mutableStateOf(station?.homepageUrl.orEmpty()) }
    var favicon by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    if (searching) {
        return StationSearch({ searching = false }) {
            name = it.name
            url = it.streamUrl
            homepage = it.homepage
            favicon = it.favicon.ifEmpty { null }
        }
    }
    ActionDialog(
        if (station == null) "Add station" else "Edit station", "Save", onClose, enabled = name.isNotBlank() && url.trim().startsWith("http"),
        action = { 
            // A station without a logo is still a station.
            val logo = favicon?.let { try { app.api.stationLogo(it) } catch (_: IOException) { null } }
            app.catalog.saveStation(station?.id, name.trim(), url.trim(), homepage.trim(), logo)
        },
    ) {
        if (station == null && canUseApi()) QuietButton("Search online", R.drawable.ms_public) { searching = true }
        Field(name, { name = it }, "Name")
        Field(url, { url = it }, "Stream URL", keyboard = KeyboardType.Uri, placeholder = "https://")
        Field(homepage, { homepage = it }, "Website (optional)", keyboard = KeyboardType.Uri)
    }
}

// --- search ----------------------------------------------------------------------

private const val MIN_SEARCH = 3
private const val TYPING_PAUSE_MS = 300L

private enum class Scope(val label: String, val artists: Int, val albums: Int, val genres: Int, val songs: Int) {
    All("All", 24, 24, 24, 50),
    Artists("Artists", 48, 0, 0, 0),
    Albums("Albums", 0, 48, 0, 0),
    Genres("Genres", 0, 0, 48, 0),
    Songs("Songs", 0, 0, 0, 100),
}

@Composable
fun SearchScreen() {
    val app = LocalApp.current
    var text by rememberSaveable { mutableStateOf("") }
    var term by rememberSaveable { mutableStateOf("") }
    var scope by rememberSaveable { mutableStateOf(Scope.All) }
    val layout = app.settings.listLayout("search")
    val list by layout.flow.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (text.isEmpty()) focus.requestFocus() }
    LaunchedEffect(text) {
        val wanted = text.trim().takeIf { it.length >= MIN_SEARCH }.orEmpty()
        if (wanted.isNotEmpty()) delay(TYPING_PAUSE_MS)
        term = wanted
    }
    val result = if (term.isEmpty()) null else query("search-$scope-$term") { search(term, scope.artists, scope.albums, scope.songs, scope.genres) }
    val offline by app.connectivity.offline.collectAsStateWithLifecycle()
    val here = songsOnThisPhone(term.takeIf { offline && scope.songs > 0 }.orEmpty())
    // The server's answer from an earlier time, if there is one, and what plays right now.
    val found = result?.data ?: SearchResult().takeIf { offline }
    val r = (found ?: SearchResult()).let { it.copy(song = (here + it.song).distinctBy(Song::id)) }
    Page(
        "Search", joined(count(r.artist.size, "artist"), count(r.album.size, "album"), count(r.genre.size, "genre"), count(r.song.size, "song")),
        titleActions = { LayoutSwitch(list) { layout.value = it } },
    ) {
        Column {
            Column(Modifier.fillMaxWidth().padding(Gutter), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                SearchBox(text, { text = it }, "Artists, albums, genres, songs…", Modifier.focusRequester(focus))
                HScroll { Segments(Scope.entries.map { Choice(it, it.label) }, scope, { scope = it }) }
            }
            Box {
                when {
                    text.isBlank() -> Notice(R.drawable.ms_search, "Search your library by artist, album, genre, or song")
                    text.trim().length < MIN_SEARCH -> Notice(R.drawable.ms_search, "Keep typing — at least 3 characters")
                    result == null || (found == null && result.state.loading) -> Busy()
                    found == null -> Failure(result.state.error.orEmpty(), result.reload)
                    r == SearchResult() -> Notice(R.drawable.ms_search, if (offline) "Nothing on this phone matches" else "No results found")
                    else -> SearchResults(r, list, scope == Scope.All)
                }
            }
        }
    }
}

/** The stored songs with every word of [term] in their title, artist or album. */
@Composable
private fun songsOnThisPhone(term: String): List<Song> {
    val app = LocalApp.current
    val contents by app.offline.contents.collectAsStateWithLifecycle()
    val tracks by remember { app.tracks.observeAll() }.collectAsStateWithLifecycle(emptyList())
    return remember(term, contents.complete, tracks) {
        if (term.isEmpty()) emptyList() else tracks.map { it.toSong() }.filter { it.cacheKey() in contents.complete && it.matches(term) }.sortedBy { it.title.lowercase() }
    }
}

@Composable
private fun SearchResults(r: SearchResult, list: Boolean, labels: Boolean) {
    val app = LocalApp.current
    val sheet = LocalSongSheet.current
    val playing = playingId()
    TileGrid(emptyList<Album>(), list, { it.id }, { albumTile(it) }, header = {
        fun label(text: String, shown: Boolean) {
            if (labels && shown) wide("label-$text") {
                Text(text.uppercase(), Modifier.padding(top = 12.dp), color = Aether.colors.textDim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
            }
        }
        label("Artists", r.artist.isNotEmpty())
        tiles(r.artist, list, { "ar-${it.id}" }) { artistTile(it) }
        label("Albums", r.album.isNotEmpty())
        tiles(r.album, list, { "al-${it.id}" }) { albumTile(it) }
        label("Genres", r.genre.isNotEmpty())
        tiles(r.genre, list, { "ge-${it.value}" }) { genreTile(it) }
        label("Songs", r.song.isNotEmpty())
        r.song.forEachIndexed { i, song ->
            wide("so-$i") {
                val play = { app.player.playAll(r.song, i) }
                SongRow(song, i, play, { sheet.open(song, play) }, subtitle = joined(song.artist, song.album), playing = song.id == playing, length = songLength(song.duration))
            }
        }
    })
}
