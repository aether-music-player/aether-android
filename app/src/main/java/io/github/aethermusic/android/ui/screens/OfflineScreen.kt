package io.github.aethermusic.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Track
import io.github.aethermusic.android.offline.cacheKey
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.bytes
import io.github.aethermusic.android.ui.components.BoxButton
import io.github.aethermusic.android.ui.components.Choice
import io.github.aethermusic.android.ui.components.Corner
import io.github.aethermusic.android.ui.components.Gutter
import io.github.aethermusic.android.ui.components.HScroll
import io.github.aethermusic.android.ui.components.Notice
import io.github.aethermusic.android.ui.components.Page
import io.github.aethermusic.android.ui.components.PrimaryButton
import io.github.aethermusic.android.ui.components.QuietButton
import io.github.aethermusic.android.ui.components.Segments
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.opensubsonic.Song

private enum class Order(val label: String) { Recent("Recently played"), Most("Most played"), Title("Title") }

/** The songs that play without a server, and how much room they take. */
@Composable
fun OfflineScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = Aether.colors
    val contents by app.offline.contents.collectAsStateWithLifecycle()
    val capacity by app.settings.offlineCapacity.flow.collectAsStateWithLifecycle()
    val enabled by app.settings.offlineEnabled.flow.collectAsStateWithLifecycle()
    val forced by app.settings.forceOffline.flow.collectAsStateWithLifecycle()
    val progress by app.offlineSync.progress.collectAsStateWithLifecycle()
    val tracks by remember { app.tracks.observeAll() }.collectAsStateWithLifecycle(emptyList())
    var order by rememberSaveable { mutableStateOf(Order.Recent) }
    val songs = remember(tracks, contents.complete, order) { here(tracks, contents.complete, order) }
    val playing = playingId()

    Page("On this phone", joined(count(songs.size, "song"), "${bytes(contents.bytes)} of ${bytes(capacity)}"), titleActions = {
        BoxButton(R.drawable.ms_cloud_off, if (forced) "Leave offline mode" else "Offline mode", { app.settings.forceOffline.value = !forced }, active = forced)
        BoxButton(R.drawable.ms_settings, "Offline settings", { nav.navigate("settings?tab=offline") })
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(Gutter), Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator({ (contents.bytes.toFloat() / capacity).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(6.dp).clip(Corner), color = c.accent, trackColor = c.subtle, drawStopIndicator = {})
                    progress?.let { (done, all) -> Text("Fetching songs: $done of $all", color = c.textDim, fontSize = 14.sp) }
                    if (songs.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton("Play", icon = R.drawable.ms_play_arrow) { app.player.playAll(songs) }
                            QuietButton("Shuffle", R.drawable.ms_shuffle) { app.player.playAll(songs.shuffled()) }
                        }
                        HScroll { Segments(Order.entries.map { Choice(it, it.label) }, order, { order = it }) }
                    }
                }
            }
            if (songs.isEmpty()) item {
                if (enabled) Notice(R.drawable.ms_offline_pin, "No songs here yet", "The songs you play most, and the ones you played last, are kept on this phone up to ${bytes(capacity)}.")
                else Notice(R.drawable.ms_cloud_off, "Offline songs are switched off", action = "Open settings") { nav.navigate("settings?tab=offline") }
            }
            songs(songs, numbered = false, playing, { app.player.playAll(songs, it) }) { it.artist }
        }
    }
}

private fun here(tracks: List<Track>, complete: Set<String>, order: Order): List<Song> {
    val sorted = when (order) {
        Order.Recent -> tracks.sortedByDescending { it.lastPlayed }
        Order.Most -> tracks.sortedByDescending { it.playCount }
        Order.Title -> tracks
    }
    val songs = sorted.map { it.toSong() }.filter { it.cacheKey() in complete }
    return if (order == Order.Title) songs.sortedBy { it.title.lowercase() } else songs
}
