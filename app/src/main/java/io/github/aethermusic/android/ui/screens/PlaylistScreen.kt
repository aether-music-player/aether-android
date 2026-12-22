package io.github.aethermusic.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.data.CoverTarget
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.ago
import io.github.aethermusic.android.ui.components.BoxButton
import io.github.aethermusic.android.ui.components.ConfirmDialog
import io.github.aethermusic.android.ui.components.Field
import io.github.aethermusic.android.ui.components.Gutter
import io.github.aethermusic.android.ui.components.Hero
import io.github.aethermusic.android.ui.components.Notice
import io.github.aethermusic.android.ui.components.Page
import io.github.aethermusic.android.ui.components.SongRow
import io.github.aethermusic.android.ui.components.SwitchRow
import io.github.aethermusic.android.ui.components.Sym
import io.github.aethermusic.android.ui.components.SymButton
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.query
import io.github.aethermusic.android.ui.songLength
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.android.ui.totalLength
import io.github.aethermusic.opensubsonic.Playlist
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.io.IOException

@Composable
fun PlaylistScreen(id: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val playlist = query("playlist", Change.Playlists) { playlist(id) }
    val p = playlist.data
    val own = p != null && (p.owner == null || p.owner == app.session.session?.login)
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val playing = playingId()
    if (editing && p != null) return PlaylistEditor(p) { editing = false }
    Page(detail = true, titleActions = {
        if (own) {
            BoxButton(R.drawable.ms_delete, "Delete playlist", { deleting = true }, tint = Aether.colors.danger)
            BoxButton(R.drawable.ms_edit, "Edit playlist", { editing = true })
        }
    }) {
        Loading(playlist) { list ->
            fun play(start: Int) {
                app.catalog.playedPlaylist(list.id)
                app.player.playAll(list.entry, start)
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Hero(
                        list.coverArt, if (list.public) "Public playlist" else "Playlist", list.name,
                        listOf(joined(count(list.entry.size, "song"), totalLength(list.duration)), "by ${list.owner ?: "you"}", ago(list.played).let { if (it.isEmpty()) "" else "played $it" }),
                        note = list.comment, placeholder = R.drawable.ms_queue_music,
                        onPlay = { play(0) }.takeIf { list.entry.isNotEmpty() }, onQueue = { app.player.enqueue(list.entry) }.takeIf { list.entry.isNotEmpty() },
                        star = list.id to list.starred,
                    )
                }
                if (list.entry.isEmpty()) item { Notice(R.drawable.ms_queue_music, "This playlist is empty", "Add songs from the menu next to any song.") }
                else item { TableTop(numbered = false) }
                songs(list.entry, numbered = false, playing, ::play) { it.artist }
            }
        }
    }
    if (deleting) {
        ConfirmDialog("Delete ${p?.name}?", "The songs stay in your library.", "Delete", { deleting = false }) {
            app.catalog.deletePlaylist(id)
            nav.popBackStack()
        }
    }
}

@Composable
private fun PlaylistEditor(p: Playlist, onDone: () -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(p.name) }
    var comment by remember { mutableStateOf(p.comment.orEmpty()) }
    var public by remember { mutableStateOf(p.public) }
    // The position at the start identifies a row: the same song may be in a playlist twice.
    val rows = remember { mutableStateListOf(*p.entry.withIndex().toList().toTypedArray()) }
    val selected = remember { mutableStateSetOf<Int>() }
    var saving by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val changed = name != p.name || comment != p.comment.orEmpty() || public != p.public || rows.map { it.index } != p.entry.indices.toList()
    val leave = { if (changed) asking = true else onDone() }
    BackHandler(onBack = leave)

    fun moveSelected(top: Boolean) {
        val (moving, rest) = rows.partition { it.index in selected }
        rows.clear()
        rows.addAll(if (top) moving + rest else rest + moving)
        selected.clear()
    }

    fun save() {
        saving = true
        scope.launch {
            try {
                val songs = rows.map { it.value.id }
                app.catalog.savePlaylist(p.id, name.trim(), comment.trim(), public, songs.takeIf { rows.map { r -> r.index } != p.entry.indices.toList() })
                onDone()
            } catch (e: IOException) {
                app.messages.show(e.describe())
            } finally {
                saving = false
            }
        }
    }

    val state = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(state) { from, to -> rows.add(to.index - 1, rows.removeAt(from.index - 1)) }
    Page("Edit playlist", if (selected.isEmpty()) count(rows.size, "song") else "${selected.size} selected", detail = true, onBack = leave, titleActions = {
        if (selected.isEmpty()) EditCoverButton(CoverTarget.playlist(p.id), R.drawable.ms_image)
        else {
            BoxButton(R.drawable.ms_keyboard_arrow_up, "Move selected to top", { moveSelected(top = true) })
            BoxButton(R.drawable.ms_keyboard_arrow_down, "Move selected to bottom", { moveSelected(top = false) })
            BoxButton(R.drawable.ms_delete, "Remove selected", { rows.removeAll { it.index in selected }; selected.clear() }, tint = Aether.colors.danger)
        }
        BoxButton(R.drawable.ms_check, "Save", ::save, active = true, enabled = !saving && name.isNotBlank())
    }) {
        LazyColumn(Modifier.fillMaxSize().imePadding(), state, contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(name, { name = it }, "Name")
                    Field(comment, { comment = it }, "Description", singleLine = false)
                    SwitchRow("Public", "Everyone on this server can see and play it", public) { public = it }
                }
            }
            itemsIndexed(rows, key = { _, r -> r.index }) { i, row ->
                ReorderableItem(reorder, key = row.index) {
                    SongRow(
                        row.value, i, onPlay = { if (!selected.remove(row.index)) selected += row.index }, onMore = null, selected = row.index in selected, subtitle = row.value.artist, length = songLength(row.value.duration),
                        leading = { Sym(R.drawable.ms_drag_indicator, "Move ${row.value.title}", Modifier.draggableHandle().padding(end = 6.dp), size = 34.dp) },
                        trailing = { SymButton(R.drawable.ms_delete, "Remove ${row.value.title}", { rows.remove(row); selected -= row.index }, tint = Aether.colors.danger) },
                    )
                }
            }
        }
    }
    if (asking) ConfirmDialog("Discard your changes?", "This playlist was changed and not saved.", "Discard", { asking = false }) { onDone() }
}
