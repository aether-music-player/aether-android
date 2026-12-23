package io.github.aethermusic.android.ui.components

import android.net.Uri
import androidx.compose.runtime.Composable
import io.github.aethermusic.android.Container
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.android.player.toSong
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.ago
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.splitAppearances
import io.github.aethermusic.android.ui.totalLength
import io.github.aethermusic.android.ui.typeTag
import io.github.aethermusic.opensubsonic.Album
import io.github.aethermusic.opensubsonic.Artist
import io.github.aethermusic.opensubsonic.Genre
import io.github.aethermusic.opensubsonic.Grouping
import io.github.aethermusic.opensubsonic.Playlist
import io.github.aethermusic.opensubsonic.RadioStation
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.launch
import java.io.IOException

/** Fetches songs and plays them; a failure becomes a message, since a card has no place for it. */
fun Container.playLater(songs: suspend Container.() -> List<Song>) {
    scope.launch {
        try {
            val list = songs()
            if (list.isEmpty()) messages.show("Nothing to play here") else player.playAll(list)
        } catch (e: IOException) {
            messages.show(e.describe())
        }
    }
}

suspend fun Container.songsOf(album: Album): List<Song> = catalog.get(client.album(album.id)).song

/** Every song the artist's own albums hold, album by album. */
suspend fun Container.songsOf(albums: List<Album>): List<Song> = albums.flatMap { songsOf(it) }

fun Container.play(playlist: Playlist) = playLater {
    catalog.playedPlaylist(playlist.id)
    catalog.get(client.playlist(playlist.id)).entry
}

@Composable
fun albumTile(a: Album): Tile {
    val app = LocalApp.current
    val nav = LocalNav.current
    return Tile(
        a.id, a.name, a.artist.orEmpty(), a.coverArt, R.drawable.ms_album,
        onOpen = { nav.navigate("album/${a.id}") },
        onPlay = { app.playLater { songsOf(a) } },
        star = StarState(a.starred),
        meta = listOf(a.year?.takeIf { it > 0 }?.toString().orEmpty(), count(a.songCount, "song"), totalLength(a.duration)),
        details = listOf(a.typeTag(), a.genre.orEmpty()),
    )
}

@Composable
fun artistTile(a: Artist): Tile {
    val app = LocalApp.current
    val nav = LocalNav.current
    return Tile(
        a.id, a.name, count(a.albumCount, "album"), a.coverArt, R.drawable.ms_person,
        onOpen = { nav.navigate("artist/${a.id}") },
        // One album at random, like the web UI: a whole discography is rarely what a tap means.
        onPlay = {
            app.playLater {
                val albums = catalog.get(client.artist(a.id)).album
                val own = splitAppearances(albums, a.id).first
                own.ifEmpty { albums }.randomOrNull()?.let { songsOf(it) }.orEmpty()
            }
        },
        star = StarState(a.starred), round = true, listSubtitle = "", meta = listOf(count(a.albumCount, "album")),
    )
}

@Composable
fun playlistTile(p: Playlist): Tile {
    val app = LocalApp.current
    val nav = LocalNav.current
    val mine = p.owner == null || p.owner == app.session.session?.login
    return Tile(
        p.id, p.name, "${p.songCount} ${if (p.songCount == 1) "song" else "songs"}", p.coverArt, R.drawable.ms_queue_music,
        onOpen = { nav.navigate("playlist/${p.id}") },
        onPlay = { app.play(p) },
        star = StarState(p.starred),
        listSubtitle = p.comment?.trim().orEmpty(),
        meta = listOf("${p.songCount} ${if (p.songCount == 1) "song" else "songs"}", totalLength(p.duration)),
        details = listOf(if (mine) "" else "by ${p.owner}", ago(p.changed).prefixed("updated"), ago(p.played).prefixed("played")),
        locked = !mine,
    )
}

private fun String.prefixed(word: String) = if (isEmpty()) "" else "$word $this"

@Composable
fun genreTile(g: Genre): Tile {
    val nav = LocalNav.current
    val counts = listOf(count(g.albumCount, "album"), count(g.songCount, "song"))
    return Tile(
        g.value, g.value, joined(*counts.toTypedArray()), g.coverArt, R.drawable.ms_genres,
        onOpen = { nav.navigate("genre/${Uri.encode(g.value)}") }, listSubtitle = "", meta = counts,
    )
}

@Composable
fun groupingTile(g: Grouping): Tile {
    val app = LocalApp.current
    val nav = LocalNav.current
    return Tile(
        g.id, g.name, count(g.albumCount, "album"), g.coverArt, R.drawable.ms_collections_bookmark,
        onOpen = { nav.navigate("grouping/${g.id}") },
        onPlay = { app.playLater { songsOf(catalog.get(client.grouping(g.id)).album) } },
        listSubtitle = "", meta = listOf(g.year?.takeIf { it > 0 }?.toString().orEmpty(), count(g.albumCount, "album"), count(g.songCount, "song"), totalLength(g.duration)),
    )
}

@Composable
fun stationTile(s: RadioStation): Tile {
    val app = LocalApp.current
    val nav = LocalNav.current
    return Tile(
        s.id, s.name, s.homepageUrl.orEmpty(), s.coverArt, R.drawable.ms_radio,
        onOpen = { nav.navigate("station/${Uri.encode(s.id)}") },
        onPlay = { app.player.playAll(listOf(s.toSong())) }, round = true,
    )
}
