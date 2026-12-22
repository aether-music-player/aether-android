package io.github.aethermusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.ArtistMatch
import io.github.aethermusic.android.data.ArtistPicture
import io.github.aethermusic.android.data.DirectoryStation
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.components.ActionDialog
import io.github.aethermusic.android.ui.components.Busy
import io.github.aethermusic.android.ui.components.Corner
import io.github.aethermusic.android.ui.components.QuietButton
import io.github.aethermusic.android.ui.components.SearchBox
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.theme.Aether
import kotlinx.coroutines.delay
import java.io.IOException

private const val MIN_TERM = 2

// Longer than for the library: every search goes on to a public service with a rate limit.
private const val PAUSE_MS = 600L

/** What a search on the way through the server gave: nothing yet, an error, or [found]. */
private class Online<T>(val found: List<T>? = null, val error: String? = null)

@Composable
private fun <T> online(key: String, pause: Long, ask: suspend () -> List<T>): Online<T> {
    var state by remember(key) { mutableStateOf(Online<T>()) }
    LaunchedEffect(key) {
        if (key.isEmpty()) return@LaunchedEffect
        delay(pause)
        state = try {
            Online(ask())
        } catch (e: IOException) {
            Online(error = e.describe())
        }
    }
    return state
}

@Composable
private fun <T> Results(asked: Boolean, online: Online<T>, hint: String, content: @Composable (List<T>) -> Unit) {
    val c = Aether.colors
    Box(Modifier.fillMaxWidth().height(320.dp)) {
        when {
            !asked -> Text(hint, color = c.textDim)
            online.error != null -> Text(online.error, color = c.danger)
            online.found == null -> Busy()
            online.found.isEmpty() -> Text("No matches", color = c.textDim)
            else -> content(online.found)
        }
    }
}

@Composable
private fun ResultRow(title: String, about: String, selected: Boolean, onClick: () -> Unit) {
    val c = Aether.colors
    Column(
        Modifier.fillMaxWidth().clip(Corner).background(if (selected) c.accentSoft else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(title, color = c.text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (about.isNotEmpty()) Text(about, color = c.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Finds a station in the radio-browser.info directory. */
@Composable
fun StationSearch(onClose: () -> Unit, onPick: (DirectoryStation) -> Unit) {
    val app = LocalApp.current
    var text by remember { mutableStateOf("") }
    val term = text.trim().takeIf { it.length >= MIN_TERM }.orEmpty()
    var picked by remember(term) { mutableStateOf<DirectoryStation?>(null) }
    val stations = online(term, PAUSE_MS) { app.api.searchStations(term) }
    ActionDialog("Search online radio stations", "Use", onClose, enabled = picked != null, action = { picked?.let(onPick) }) {
        SearchBox(text, { text = it }, "Station name")
        Results(term.isNotEmpty(), stations, "Type a station name to search radio-browser.info.") { found ->
            LazyColumn {
                items(found) { s ->
                    ResultRow(s.name, joined(s.country, if (s.bitrate > 0) "${s.bitrate} kbps" else "", s.codec, s.tags), s == picked) { picked = s }
                }
            }
        }
    }
}

/** Finds a picture of an artist: first who it is on MusicBrainz, then what the picture services have. */
@Composable
fun ArtistPictureSearch(id: String, name: String, onClose: () -> Unit) {
    val app = LocalApp.current
    val c = Aether.colors
    var text by remember { mutableStateOf(name) }
    val term = text.trim().takeIf { it.length >= MIN_TERM }.orEmpty()
    var artist by remember(term) { mutableStateOf<ArtistMatch?>(null) }
    var picture by remember(artist) { mutableStateOf<ArtistPicture?>(null) }
    val artists = online(term, PAUSE_MS) { app.api.searchArtists(term) }
    ActionDialog("Search for a picture", "Use", onClose, enabled = picture != null, action = {
        val who = artist
        val what = picture
        if (who != null && what != null) app.catalog.setArtistPicture(id) { app.api.setArtistPicture(id, who.mbid, what.url) }
    }) {
        val who = artist
        if (who == null) {
            SearchBox(text, { text = it }, "Artist name")
            Results(term.isNotEmpty(), artists, "Type an artist's name to search MusicBrainz.") { found ->
                LazyColumn {
                    items(found) { a ->
                        val years = listOf(a.lifeSpanBegin.take(4), a.lifeSpanEnd.take(4)).filter { it.isNotEmpty() }.joinToString("–")
                        ResultRow(a.name, joined(a.type, years, a.disambiguation), selected = false) { artist = a }
                    }
                }
            }
        } else {
            val pictures = online(who.mbid, pause = 0) { app.api.artistPictures(who.mbid) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton(who.name, R.drawable.ms_arrow_back) { artist = null }
            }
            Results(true, pictures, "") { found ->
                LazyVerticalGrid(GridCells.Fixed(2), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(found) { p ->
                        AsyncImage(
                            p.thumbUrl, "Picture from ${p.provider}",
                            Modifier.fillMaxWidth().aspectRatio(1f).clip(Corner)
                                .border(if (p == picture) 3.dp else 1.dp, if (p == picture) c.accent else c.border, Corner)
                                .clickable(role = Role.Button) { picture = p },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }
    }
}
