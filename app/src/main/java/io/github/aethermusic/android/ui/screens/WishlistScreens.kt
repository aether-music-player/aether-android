package io.github.aethermusic.android.ui.screens

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.data.WishlistItem
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.apiQuery
import io.github.aethermusic.android.ui.components.ActionDialog
import io.github.aethermusic.android.ui.components.BoxButton
import io.github.aethermusic.android.ui.components.Busy
import io.github.aethermusic.android.ui.components.Choice
import io.github.aethermusic.android.ui.components.ConfirmDialog
import io.github.aethermusic.android.ui.components.Corner
import io.github.aethermusic.android.ui.components.Cover
import io.github.aethermusic.android.ui.components.Field
import io.github.aethermusic.android.ui.components.Gutter
import io.github.aethermusic.android.ui.components.HScroll
import io.github.aethermusic.android.ui.components.Heading
import io.github.aethermusic.android.ui.components.Page
import io.github.aethermusic.android.ui.components.PrimaryButton
import io.github.aethermusic.android.ui.components.QuietButton
import io.github.aethermusic.android.ui.components.SearchBox
import io.github.aethermusic.android.ui.components.Segments
import io.github.aethermusic.android.ui.components.Tile
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.theme.Aether
import kotlinx.coroutines.launch
import java.io.IOException

private enum class Kind(val id: String, val label: String, val icon: Int, val musicBrainz: String) {
    Artist("artist", "Artists", R.drawable.ms_artist, "artist"),
    Album("album", "Albums", R.drawable.ms_album, "release-group"),
    Song("song", "Songs", R.drawable.ms_music_note, "recording"),
}

private val WishlistItem.shape get() = Kind.entries.find { it.id == kind } ?: Kind.Song
private val WishlistItem.coverId: String?
    get() = when {
        !inLibrary -> null
        kind == "artist" -> matchId?.let { "ar-$it" }
        kind == "album" -> matchId?.let { "al-$it" }
        else -> matchAlbumId?.let { "al-$it" }
    }

private fun WishlistItem.about() = joined(artist.takeIf { kind != "artist" }, album.takeIf { kind == "song" }, date.take(4), type, disambiguation)

fun wishlistSummary(items: List<WishlistItem>): String {
    val found = items.count { it.inLibrary }
    return count(items.size, "item") + if (found > 0) " · $found in library" else ""
}

@Composable
private fun wishlistTile(item: WishlistItem, onOpen: () -> Unit) = Tile(
    "${item.id}", item.title, item.about(), item.coverId, item.shape.icon, onOpen, round = item.kind == "artist",
    listSubtitle = if (item.mbid.isEmpty()) item.note else item.about(), meta = listOf(if (item.inLibrary) "In library" else "Wanted"),
)

@Composable
fun WishlistScreen() {
    val nav = LocalNav.current
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var open by remember { mutableStateOf<WishlistItem?>(null) }
    val wishlist = apiQuery("wishlist", Change.Wishlist) { api.wishlist() }
    val shown = wishlist.pick { all -> all.filter { kind == null || it.kind == kind?.id } }
    Page("Wishlist", shown.data?.let(::wishlistSummary).orEmpty(), actions = {
        Segments(listOf(Choice<Kind?>(null, "All")) + Kind.entries.map { Choice(it, it.label) }, kind, { kind = it })
        BoxButton(R.drawable.ms_add, "Add to wishlist", { nav.navigate("wishlist/add") })
    }) {
        Tiles(shown, list = true, { it.id }, "Your wishlist is empty. Add an artist, album or song you want; a scan marks it once it is in your library.") { item ->
            wishlistTile(item) { open = item }
        }
    }
    open?.let { WishlistDialog(it) { open = null } }
}

@Composable
private fun WishlistDialog(item: WishlistItem, onClose: () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val c = Aether.colors
    val manual = item.mbid.isEmpty()
    var title by remember { mutableStateOf(item.title) }
    var note by remember { mutableStateOf(item.note) }
    var kind by remember { mutableStateOf(item.shape) }
    var removing by remember { mutableStateOf(false) }
    if (removing) {
        return ConfirmDialog("Remove from wishlist?", "Remove “${item.title}” from the wishlist?", "Remove", onClose) {
            app.api.deleteWishlist(item.id)
            app.catalog.changed(Change.Wishlist)
        }
    }
    ActionDialog(item.title, "Save", onClose, enabled = title.isNotBlank(), action = {
        app.api.updateWishlist(item.copy(title = title.trim(), note = note.trim(), kind = kind.id))
        app.catalog.changed(Change.Wishlist)
    }) {
        val about = item.about()
        if (about.isNotEmpty()) Text(about, color = c.textDim)
        Text(
            when {
                item.inLibrary -> "In your library"
                manual -> "Added by hand — with no MusicBrainz id, a scan cannot mark it found."
                else -> "Not in your library yet — a scan marks it found once it is."
            },
            color = if (item.inLibrary) c.accent else c.textDim, fontSize = 14.sp,
        )
        if (manual) {
            HScroll { Segments(Kind.entries.map { Choice(it, it.label.dropLast(1)) }, kind, { kind = it }) }
            Field(title, { title = it }, "Title")
        }
        Field(note, { note = it }, "Description", singleLine = false, placeholder = "Which edition, where to buy it…")
        item.libraryRoute?.let { route -> QuietButton("Open in library", R.drawable.ms_library_music) { onClose(); nav.navigate(route) } }
        if (!manual) {
            QuietButton("MusicBrainz", R.drawable.ms_open_in_new) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "https://musicbrainz.org/${item.shape.musicBrainz}/${item.mbid}".toUri())) }
            }
        }
        QuietButton("Remove from wishlist", R.drawable.ms_delete, danger = true) { removing = true }
    }
}

private const val MIN_QUERY = 2

@Composable
fun WishlistAddScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val c = Aether.colors
    var text by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var results by remember { mutableStateOf<List<WishlistItem>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateMapOf<String, WishlistItem>() }
    var byHand by remember { mutableStateOf(false) }

    // Only on request, never while typing: MusicBrainz allows one search per second.
    fun search() {
        if (busy || text.trim().length < MIN_QUERY) return
        busy = true
        error = null
        scope.launch {
            try {
                results = (kind?.let(::listOf) ?: Kind.entries).flatMap { app.api.searchWishlist(it.id, text.trim()) }
            } catch (e: IOException) {
                error = e.describe()
            } finally {
                busy = false
            }
        }
    }

    fun add(items: List<WishlistItem>) {
        scope.launch {
            try {
                app.api.addToWishlist(items)
                app.catalog.changed(Change.Wishlist)
                nav.popBackStack()
            } catch (e: IOException) {
                app.messages.show(e.describe())
            }
        }
    }

    Page("Add to wishlist", detail = true, titleActions = {
        if (picked.isNotEmpty()) PrimaryButton("Add ${picked.size}", icon = R.drawable.ms_add) { add(picked.values.toList()) }
    }) {
        LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(Gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    SearchBox(text, { text = it }, "Search MusicBrainz…", onSubmit = ::search)
                    HScroll { Segments(listOf(Choice<Kind?>(null, "All")) + Kind.entries.map { Choice(it, it.label, it.icon) }, kind, { kind = it; if (results != null) search() }) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Search", icon = R.drawable.ms_search, enabled = !busy && text.trim().length >= MIN_QUERY, onClick = ::search)
                        QuietButton("Add by hand", R.drawable.ms_edit) { byHand = true }
                    }
                    error?.let { Text(it, color = c.danger) }
                }
            }
            if (busy) item { Busy() }
            else if (results?.isEmpty() == true) item { Text("No matches on MusicBrainz", Modifier.padding(24.dp), color = c.textDim) }
            else Kind.entries.forEach { k ->
                val of = results.orEmpty().filter { it.kind == k.id }
                if (of.isEmpty()) return@forEach
                item("label-${k.id}") { Heading(k.label, Modifier.padding(top = 12.dp)) }
                items(of, key = { it.pickKey }) { r ->
                    Result(r, k, r.pickKey in picked) { if (picked.remove(r.pickKey) == null) picked[r.pickKey] = r }
                }
            }
        }
    }
    if (byHand) ByHandDialog(text, kind ?: Kind.Album, { byHand = false }) { add(listOf(it)) }
}

private val WishlistItem.pickKey get() = "$kind:$mbid"

@Composable
private fun Result(item: WishlistItem, kind: Kind, picked: Boolean, onClick: () -> Unit) {
    val c = Aether.colors
    val already = item.wishlistId != null
    Row(
        Modifier.fillMaxWidth().alpha(if (already) 0.5f else 1f).clip(Corner)
            .clickable(enabled = !already, onClick = onClick).padding(vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Cover(item.coverId, Modifier.size(48.dp), shape = if (kind == Kind.Artist) CircleShape else Corner, placeholder = kind.icon)
        Column(Modifier.weight(1f)) {
            Text(item.title, color = c.text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(joined(item.about(), if (already) "on your wishlist" else if (item.inLibrary) "in your library" else ""), color = c.textDim, fontSize = 13.sp, maxLines = 2)
        }
        Checkbox(already || picked, null, enabled = !already)
    }
}

@Composable
private fun ByHandDialog(searched: String, kind: Kind, onClose: () -> Unit, add: (WishlistItem) -> Unit) {
    var title by remember { mutableStateOf(searched) }
    var note by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(kind) }
    ActionDialog("Add by hand", "Add", onClose, enabled = title.isNotBlank(), action = { add(WishlistItem(kind = type.id, title = title.trim(), note = note.trim())) }) {
        Text("For music MusicBrainz doesn't list. Without a MusicBrainz id a scan can't mark it found.", color = Aether.colors.textDim, fontSize = 14.sp)
        HScroll { Segments(Kind.entries.map { Choice(it, it.label.dropLast(1)) }, type, { type = it }) }
        Field(title, { title = it }, "Title")
        Field(note, { note = it }, "Description (optional)", singleLine = false)
    }
}
