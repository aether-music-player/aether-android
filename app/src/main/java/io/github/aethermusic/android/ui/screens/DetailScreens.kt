package io.github.aethermusic.android.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aethermusic.android.Container
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.data.CoverTarget
import io.github.aethermusic.android.player.toSong
import io.github.aethermusic.android.session.SessionKind
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.QueryHandle
import io.github.aethermusic.android.ui.components.BoxButton
import io.github.aethermusic.android.ui.components.Busy
import io.github.aethermusic.android.ui.components.ConfirmDialog
import io.github.aethermusic.android.ui.components.CoverEditor
import io.github.aethermusic.android.ui.components.Failure
import io.github.aethermusic.android.ui.components.Gutter
import io.github.aethermusic.android.ui.components.Heading
import io.github.aethermusic.android.ui.components.Hero
import io.github.aethermusic.android.ui.components.LocalSongSheet
import io.github.aethermusic.android.ui.components.Notice
import io.github.aethermusic.android.ui.components.Page
import io.github.aethermusic.android.ui.components.QuietButton
import io.github.aethermusic.android.ui.components.SongRow
import io.github.aethermusic.android.ui.components.SongTableHeader
import io.github.aethermusic.android.ui.components.Sym
import io.github.aethermusic.android.ui.components.albumTile
import io.github.aethermusic.android.ui.components.songsOf
import io.github.aethermusic.android.ui.components.playLater
import io.github.aethermusic.android.ui.components.tiles
import io.github.aethermusic.android.ui.components.wide
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.groupByType
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.pagedQuery
import io.github.aethermusic.android.ui.query
import io.github.aethermusic.android.ui.songLength
import io.github.aethermusic.android.ui.splitAppearances
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.android.ui.totalLength
import io.github.aethermusic.android.ui.typeLabel
import io.github.aethermusic.opensubsonic.Album
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.launch
import java.io.IOException

/** Shows [content] once there is data, and what went wrong when there is none. */
@Composable
fun <T> Loading(query: QueryHandle<T?>, content: @Composable (T) -> Unit) {
    val data = query.data
    when {
        data != null -> content(data)
        query.state.loading -> Busy()
        query.state.error != null -> Failure(query.state.error, query.reload)
        else -> Notice(R.drawable.ms_warning, "This is no longer in the library")
    }
}

/** The songs of a page. A tap plays the whole list from that song on. */
fun LazyListScope.songs(songs: List<Song>, numbered: Boolean, playing: String?, onPlay: (Int) -> Unit, subtitle: (Song) -> String? = { null }) {
    itemsIndexed(songs, key = { i, s -> "$i-${s.id}" }, contentType = { _, _ -> "song" }) { i, song ->
        val sheet = LocalSongSheet.current
        SongRow(
            song, i, { onPlay(i) }, { sheet.open(song) { onPlay(i) } }, number = if (numbered) song.track ?: 0 else null,
            subtitle = subtitle(song), playing = song.id == playing, length = songLength(song.duration),
        )
    }
}

@Composable
fun playingId(): String? = LocalApp.current.player.state.collectAsStateWithLifecycle().value.current?.id

@Composable
fun isAdmin(): Boolean = LocalApp.current.session.state.collectAsStateWithLifecycle().value.session?.admin == true

/** The server's online searches are for admins, and a session with an API key cannot use them. */
@Composable
fun canUseApi(): Boolean = isAdmin() && LocalApp.current.session.session?.kind != SessionKind.ApiKey

@Composable
fun EditCoverButton(target: CoverTarget, icon: Int = R.drawable.ms_edit, artist: String? = null) {
    var open by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    BoxButton(icon, "Change cover", { open = true })
    if (open) CoverEditor(target, { open = false }, { open = false; searching = true }.takeIf { artist != null && canUseApi() })
    if (searching) ArtistPictureSearch(target.id, artist.orEmpty()) { searching = false }
}

@Composable
fun AlbumScreen(id: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val album = query("album") { album(id) }
    val playing = playingId()
    val admin = isAdmin()
    Page(detail = true, titleActions = { if (admin) EditCoverButton(CoverTarget.album(id)) }) {
        Loading(album) { a ->
            val songs = a.song
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Hero(
                        a.coverArt, a.typeLabel(), a.name,
                        listOf(a.year?.takeIf { it > 0 }?.toString().orEmpty(), joined(count(a.songCount ?: songs.size, "song"), totalLength(a.duration))),
                        link = a.artist, onLink = { a.artistId?.let { nav.navigate("artist/$it") } },
                        secondLink = a.grouping?.name, onSecondLink = { a.grouping?.let { nav.navigate("grouping/${it.id}") } },
                        onPlay = { app.player.playAll(songs) }.takeIf { songs.isNotEmpty() }, onQueue = { app.player.enqueue(songs) }, star = a.id to a.starred,
                    )
                }
                item { TableTop(numbered = true) }
                val discs = songs.groupBy { it.discNumber ?: 1 }
                discs.forEach { (disc, tracks) ->
                    val offset = songs.indexOf(tracks.first())
                    if (discs.size > 1) item("disc-$disc") { DiscHeader(disc) }
                    itemsIndexed(tracks, key = { i, s -> "$disc-$i-${s.id}" }) { i, song ->
                        val sheet = LocalSongSheet.current
                        val play = { app.player.playAll(songs, offset + i) }
                        SongRow(
                            song, i, play, { sheet.open(song, play) }, number = song.track ?: 0,
                            // Only where it says something: on a compilation, not on every row of a band's album.
                            subtitle = song.artist.takeIf { it != a.artist }, playing = song.id == playing, length = songLength(song.duration),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TableTop(numbered: Boolean) {
    SongTableHeader(numbered)
    HorizontalDivider(Modifier.padding(horizontal = Gutter), color = Aether.colors.border)
}

@Composable
private fun DiscHeader(disc: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Sym(R.drawable.ms_album, null, size = 18.dp)
        Text("Disc $disc", color = Aether.colors.textDim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Lets one item of a padded list reach the edges of the screen. */
private fun Modifier.bleed(by: Dp) = layout { measurable, constraints ->
    val extra = by.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

@Composable
private fun AlbumSections(sections: List<Pair<String, List<Album>>>, hero: @Composable () -> Unit) {
    LazyVerticalGrid(
        GridCells.Adaptive(156.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Gutter, end = Gutter, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        wide("hero") { Box(Modifier.bleed(Gutter)) { hero() } }
        sections.forEach { (label, albums) ->
            if (albums.isEmpty()) return@forEach
            wide("section-$label") { Heading(label, Modifier.padding(top = 20.dp, bottom = 4.dp), 22.sp) }
            tiles(albums, list = false, key = { "$label-${it.id}" }) { albumTile(it) }
        }
    }
}

@Composable
fun ArtistScreen(id: String) {
    val app = LocalApp.current
    val artist = query("artist") { artist(id) }
    val admin = isAdmin()
    Page(detail = true, titleActions = { if (admin) EditCoverButton(CoverTarget.artist(id), artist = artist.data?.name) }) {
        Loading(artist) { a ->
            val (own, appearsOn) = remember(a) { splitAppearances(a.album, a.id) }
            val groups = remember(own) { groupByType(own) }
            // In the order they are shown, so the first song played is on the first album seen.
            val ordered = groups.flatMap { it.albums }
            AlbumSections(groups.map { it.label to it.albums } + ("Appears on" to appearsOn)) {
                Hero(
                    a.coverArt, "Artist", a.name, listOf(count(own.size, "album"), count(a.songCount ?: own.sumOf { it.songCount ?: 0 }, "song")),
                    round = true, placeholder = R.drawable.ms_person,
                    onPlay = { app.playLater { songsOf(ordered) } }.takeIf { own.isNotEmpty() },
                    onQueue = { app.queueLater { app.songsOf(ordered) } }.takeIf { own.isNotEmpty() }, star = a.id to a.starred,
                )
            }
        }
    }
}

private fun Container.queueLater(songs: suspend () -> List<Song>) {
    scope.launch {
        try {
            player.enqueue(songs())
        } catch (_: IOException) {
            messages.show("Could not add these songs to the queue")
        }
    }
}

@Composable
fun GroupingScreen(id: String) {
    val app = LocalApp.current
    val grouping = query("grouping") { grouping(id) }
    Page(detail = true) {
        Loading(grouping) { g ->
            AlbumSections(listOf("Albums" to g.album)) {
                Hero(
                    g.coverArt, "Collection", g.name,
                    listOf(count(g.albumCount ?: g.album.size, "album"), joined(count(g.songCount, "song"), totalLength(g.duration))),
                    placeholder = R.drawable.ms_collections_bookmark,
                    onPlay = { app.playLater { songsOf(g.album) } }.takeIf { g.album.isNotEmpty() },
                    onQueue = { app.queueLater { app.songsOf(g.album) } }.takeIf { g.album.isNotEmpty() },
                )
            }
        }
    }
}

private const val GENRE_PAGE = 100
private const val GENRE_PLAY = 500

@Composable
fun GenreScreen(name: String) {
    val app = LocalApp.current
    val genre = query("genres") { genres() }.data?.find { it.value == name }
    val songs = pagedQuery("songs", GENRE_PAGE, id = Song::id) { offset -> catalog.get(client.songsByGenre(name, GENRE_PAGE, offset)) }
    val playing = playingId()
    val admin = isAdmin()
    val s = songs.state
    // The hero plays the genre, not just the part of it that was scrolled into view.
    suspend fun all() = buildList {
        do {
            val page = app.catalog.get(app.client.songsByGenre(name, GENRE_PLAY, size))
            addAll(page)
        } while (page.size == GENRE_PLAY)
    }
    Page(detail = true, titleActions = { genre?.coverArt?.let { if (admin) EditCoverButton(CoverTarget.genre(it)) } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Hero(
                    genre?.coverArt, "Genre", name, listOf(count(genre?.albumCount, "album"), count(genre?.songCount, "song")), placeholder = R.drawable.ms_genres,
                    onPlay = { app.playLater { all() } }, onQueue = { app.queueLater { all() } },
                )
            }
            item { TableTop(numbered = false) }
            songs(s.items, numbered = false, playing, { app.player.playAll(s.items, it) }, { it.artist })
            item("end") {
                when {
                    s.loading -> Busy()
                    s.error != null -> Failure(s.error, songs.more)
                    !s.done -> LaunchedEffect(s.items.size) { songs.more() }
                }
            }
        }
    }
}

@Composable
fun StationScreen(id: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val stations = query("stations", Change.Radio) { radioStations() }
    val admin = isAdmin()
    val station = stations.data?.find { it.id == id }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Page(detail = true, titleActions = {
        if (admin && station != null) {
            BoxButton(R.drawable.ms_delete, "Delete station", { deleting = true }, tint = Aether.colors.danger)
            BoxButton(R.drawable.ms_edit, "Edit station", { editing = true })
            EditCoverButton(CoverTarget.station(station), R.drawable.ms_image)
        }
    }) {
        Loading(stations.pick { list -> list.find { it.id == id } }) { s ->
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Hero(s.coverArt, "Radio station", s.name, listOf(s.streamUrl), placeholder = R.drawable.ms_radio, onPlay = { app.player.playAll(listOf(s.toSong())) }, onQueue = null)
                }
                s.homepageUrl?.takeIf { it.startsWith("http") }?.let { page ->
                    item {
                        Row(Modifier.fillMaxWidth().padding(24.dp), Arrangement.Center) {
                            QuietButton("Visit the website", R.drawable.ms_open_in_new) {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, page.toUri())) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (editing && station != null) StationDialog(station) { editing = false }
    if (deleting && station != null) {
        ConfirmDialog("Delete ${station.name}?", "The station is removed for everyone on this server.", "Delete", { deleting = false }) {
            app.catalog.deleteStation(id)
            nav.popBackStack()
        }
    }
}
