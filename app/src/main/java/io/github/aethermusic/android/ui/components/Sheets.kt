package io.github.aethermusic.android.ui.components

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.data.CoverTarget
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.query
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.opensubsonic.CoverCandidate
import io.github.aethermusic.opensubsonic.CoverChange
import io.github.aethermusic.opensubsonic.CoverUpload
import io.github.aethermusic.opensubsonic.Playlist
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Opens the action sheet of a song from anywhere. */
class SongSheet {
    var song by mutableStateOf<Song?>(null)
        private set
    private var play: () -> Unit = {}

    fun open(song: Song, onPlay: () -> Unit) {
        play = onPlay
        this.song = song
    }

    fun close() {
        song = null
    }

    fun play() = play.invoke()
}

val LocalSongSheet = staticCompositionLocalOf { SongSheet() }

@Composable
private fun SheetAction(label: String, @DrawableRes icon: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Sym(icon, null)
        Text(label, color = Aether.colors.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongSheetHost(sheet: SongSheet) {
    val song = sheet.song ?: return
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = Aether.colors
    var choosing by remember(song) { mutableStateOf(false) }
    ModalBottomSheet(sheet::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.surface) {
        Text(song.title, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
        HorizontalDivider(Modifier.padding(top = 8.dp), color = c.border)
        Column(Modifier.navigationBarsPadding()) {
            if (choosing) {
                PlaylistChooser(listOf(song), onBack = { choosing = false }, onDone = sheet::close)
                return@Column
            }
            fun then(block: () -> Unit) = { sheet.close(); block() }
            SheetAction("Play", R.drawable.ms_play_arrow, then(sheet::play))
            SheetAction("Add to queue", R.drawable.ms_add, then { app.player.enqueue(listOf(song)) })
            if (song.streamUrl == null) {
                val on = starred(song.id, song.starred)
                SheetAction(
                    if (on) "Remove from favorites" else "Add to favorites", if (on) R.drawable.ms_favorite else R.drawable.mso_favorite,
                    then { app.catalog.setStarred(song.id, !on) },
                )
                SheetAction("Add to playlist", R.drawable.ms_queue_music) { choosing = true }
            }
            song.albumId?.let { SheetAction("Go to album", R.drawable.ms_album, then { nav.navigate("album/$it") }) }
            song.artistId?.let { SheetAction("Go to artist", R.drawable.ms_artist, then { nav.navigate("artist/$it") }) }
        }
    }
}

@Composable
private fun PlaylistChooser(songs: List<Song>, onBack: () -> Unit, onDone: () -> Unit) {
    val app = LocalApp.current
    val playlists = query("sheet-playlists", Change.Playlists) { playlists() }
    val own = playlists.data.orEmpty().filter { it.owner == null || it.owner == app.session.session?.login }
    var naming by remember { mutableStateOf(false) }
    SheetAction("Back", R.drawable.ms_arrow_back, onBack)
    SheetAction("New playlist", R.drawable.ms_add) { naming = true }
    fun add(p: Playlist) {
        onDone()
        app.scope.launch {
            try {
                app.catalog.addToPlaylist(p.id, songs)
                app.messages.show("Added to ${p.name}")
            } catch (e: IOException) {
                app.messages.show(e.describe())
            }
        }
    }
    LazyColumn(Modifier.heightIn(max = 420.dp)) { items(own, key = { it.id }) { p -> SheetAction(p.name, R.drawable.ms_queue_music) { add(p) } } }
    playlists.state.error?.let { Text(it, Modifier.padding(24.dp), color = Aether.colors.danger) }
    if (naming) NewPlaylistDialog(songs, onClose = { naming = false }, onCreated = onDone)
}

@Composable
fun NewPlaylistDialog(songs: List<Song>, title: String = "New playlist", onClose: () -> Unit, onCreated: () -> Unit = {}) {
    val app = LocalApp.current
    var name by remember { mutableStateOf("") }
    ActionDialog(title, "Create", onClose, enabled = name.isNotBlank(), action = {
        app.catalog.createPlaylist(name.trim(), songs)
        app.messages.show("Created ${name.trim()}" + if (songs.isEmpty()) "" else " with ${count(songs.size, "song")}")
        onCreated()
    }) { Field(name, { name = it }, "Name") }
}

// --- covers --------------------------------------------------------------------

private const val MAX_COVER_BYTES = 5 * 1024 * 1024
private const val MAX_COVER_SIDE = 2048

/** Lets the user upload a picture, take one of the server's generated designs, or drop the current cover. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverEditor(target: CoverTarget, onClose: () -> Unit, onSearch: (() -> Unit)? = null) {
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Aether.colors
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun apply(change: suspend () -> CoverChange) {
        busy = true
        error = null
        scope.launch {
            try {
                app.catalog.changeCover(target, change())
                onClose()
            } catch (e: IOException) {
                error = e.describe()
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) apply { CoverChange.Upload(withContext(Dispatchers.IO) { readCover(context, uri) }) }
    }
    val designs by produceState<List<CoverCandidate>?>(null) {
        value = try {
            app.client.coverCandidates(target.id, 12)
        } catch (_: IOException) {
            emptyList()
        }
    }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.surface) {
        Column(Modifier.navigationBarsPadding()) {
            Heading("Change cover", Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            SheetAction("Choose a picture", R.drawable.ms_image) {
                if (!busy) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            if (onSearch != null) SheetAction("Search online", R.drawable.ms_public, onSearch)
            SheetAction("Remove the custom cover", R.drawable.ms_delete) { if (!busy) apply { CoverChange.Clear } }
            error?.let { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = c.danger) }
            if (busy || designs == null) Busy()
            else if (designs!!.isNotEmpty()) {
                Text("Or use a generated design", Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = c.textDim, fontSize = 14.sp)
                LazyVerticalGrid(
                    GridCells.Fixed(3), Modifier.padding(horizontal = 24.dp).heightIn(max = 420.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(designs!!) { d ->
                        AsyncImage(
                            app.client.coverPreviewUrl(target.id, d, 256), "Design ${d.style}",
                            Modifier.fillMaxWidth().aspectRatio(1f).clip(Corner).border(1.dp, c.border, Corner)
                                .clickable(role = Role.Button) { apply { CoverChange.Generate(d.style, d.variation) } },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }
    }
}

/** The picture as the server takes it: PNG or JPEG up to 5 MB. Anything else is converted. */
private fun readCover(context: android.content.Context, uri: Uri): CoverUpload {
    val resolver = context.contentResolver
    val type = resolver.getType(uri)
    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Cannot read the picture")
    if ((type == "image/jpeg" || type == "image/png") && bytes.size <= MAX_COVER_BYTES) return CoverUpload(bytes, type)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_COVER_SIDE) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: throw IOException("This file is not a picture")
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
    return CoverUpload(out.toByteArray(), "image/jpeg")
}
