package io.github.aethermusic.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.CoverSize
import io.github.aethermusic.android.player.PlayerState
import io.github.aethermusic.android.ui.components.Cover
import io.github.aethermusic.android.ui.components.Heart
import io.github.aethermusic.android.ui.components.Heading
import io.github.aethermusic.android.ui.components.Menu
import io.github.aethermusic.android.ui.components.MenuEntry
import io.github.aethermusic.android.ui.components.NewPlaylistDialog
import io.github.aethermusic.android.ui.components.Sym
import io.github.aethermusic.android.ui.components.SymButton
import io.github.aethermusic.android.ui.components.canPlay
import io.github.aethermusic.android.ui.components.starred
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.android.ui.theme.LightStatusIcons
import io.github.aethermusic.android.ui.theme.PlayerColors
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.math.roundToInt

private const val CLOSED = 0
private const val PLAYING = 1
private const val QUEUE = 2
private const val FLING = 900f
private val Glide = tween<Float>(280, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))

/** Where the player stands: put away, showing the song, or showing the queue. Fingers move it in between. */
@Stable
class PlayerSheet(private val scope: CoroutineScope) {
    /** From 0 to 2, in the stops' own scale. A plain value, so a release always sees the last move. */
    var position by mutableFloatStateOf(0f)
        private set
    private var motion: Job? = null
    var stop by mutableIntStateOf(CLOSED)
        private set
    var height by mutableFloatStateOf(1f)

    fun go(to: Int) {
        stop = to.coerceIn(CLOSED, QUEUE)
        motion?.cancel()
        motion = scope.launch { animate(position, stop.toFloat(), animationSpec = Glide) { value, _ -> position = value } }
    }

    fun openPlaying() = go(PLAYING)

    fun drag(deltaY: Float, min: Int = CLOSED, max: Int = QUEUE) {
        motion?.cancel()
        position = (position - deltaY / height).coerceIn(min.toFloat(), max.toFloat())
    }

    /** A flick goes on in its direction; a slow release falls to the nearest stop. */
    fun release(velocityY: Float) = go(
        when {
            velocityY < -FLING -> kotlin.math.ceil(position).toInt()
            velocityY > FLING -> kotlin.math.floor(position).toInt()
            else -> position.roundToInt()
        },
    )
}

@Composable
fun MiniPlayer(sheet: PlayerSheet) = PlayerColors {
    val app = LocalApp.current
    val state by app.player.state.collectAsStateWithLifecycle()
    val song = state.current ?: return@PlayerColors
    val c = Aether.colors
    Column(Modifier.fillMaxWidth().background(c.background)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(c.playerTrack)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress(song)).background(c.accent))
        }
        Row(
            Modifier.fillMaxWidth().height(56.dp).clickable(onClickLabel = "Open player", role = Role.Button) { sheet.openPlaying() }
                .draggable(rememberDraggableState { sheet.drag(it, max = PLAYING) }, Orientation.Vertical, onDragStopped = { sheet.release(it) })
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(song.coverArt, Modifier.size(38.dp), shape = RoundedCornerShape(4.dp))
            Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
                Text(song.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (song.artist != null) Text(song.artist.orEmpty(), color = c.textDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SymButton(if (state.playing) R.drawable.ms_pause else R.drawable.ms_play_arrow, if (state.playing) "Pause" else "Play", app.player::toggle, tint = c.text, size = 24.dp)
            SymButton(R.drawable.ms_skip_next, "Next", app.player::next, tint = c.text, size = 24.dp, enabled = state.hasNext)
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun progress(song: Song): Float {
    val position by LocalApp.current.player.positionMs.collectAsStateWithLifecycle()
    val total = (song.duration ?: 0) * 1000f
    return if (total <= 0) 0f else (position / total).coerceIn(0f, 1f)
}

@Composable
fun NowPlaying(sheet: PlayerSheet) = PlayerColors {
    val app = LocalApp.current
    val state by app.player.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.queue.isEmpty()) { if (state.queue.isEmpty() && sheet.stop != CLOSED) sheet.go(CLOSED) }
    BackHandler(sheet.stop != CLOSED) { sheet.go(sheet.stop - 1) }
    val c = Aether.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val height = with(density) { maxHeight.toPx() }
        LaunchedEffect(height) { sheet.height = height }
        val song = state.current ?: return@BoxWithConstraints
        val position = sheet.position
        if (position <= 0f) return@BoxWithConstraints
        if (position > 0.5f) LightStatusIcons()
        Box(
            Modifier.fillMaxSize().offset { IntOffset(0, ((1 - sheet.position.coerceAtMost(1f)) * height).roundToInt()) }
                .background(c.background).draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.release(it) })
                .clickable(interactionSource = null, indication = null) {},
        ) { Face(song, state, sheet) }
        if (position > 1f) {
            Box(
                Modifier.fillMaxSize().offset { IntOffset(0, ((2 - sheet.position) * height).roundToInt()) }.background(c.background)
                    .clickable(interactionSource = null, indication = null) {},
            ) { Queue(state, sheet) }
        }
    }
}

@Composable
private fun Face(song: Song, state: PlayerState, sheet: PlayerSheet) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = Aether.colors
    val isStarred = starred(song.id, song.starred)
    fun open(route: String) {
        sheet.go(CLOSED)
        nav.navigate(route)
    }
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SymButton(R.drawable.ms_keyboard_arrow_down, "Close player", { sheet.go(CLOSED) })
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            Box(Modifier.widthIn(max = 480.dp).aspectRatio(1f)) {
                Cover(
                    song.coverArt,
                    Modifier.fillMaxSize().pointerInput(song.id, isStarred) {
                        detectTapGestures(onDoubleTap = { if (song.streamUrl == null) app.catalog.setStarred(song.id, !isStarred) })
                    },
                    CoverSize.Large, description = song.album,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(48.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    song.title, Modifier.clip(RoundedCornerShape(4.dp)).clickable(song.albumId != null, "Go to album") { open("album/${song.albumId}") }.padding(4.dp),
                    color = c.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    song.artist.orEmpty(), Modifier.clip(RoundedCornerShape(4.dp)).clickable(song.artistId != null, "Go to artist") { open("artist/${song.artistId}") }.padding(4.dp),
                    color = c.textDim, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (song.streamUrl == null) Heart(song.id, song.starred) else Spacer(Modifier.width(48.dp))
        }
        Spacer(Modifier.height(24.dp))
        Seek(song)
        Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
            SymButton(R.drawable.ms_skip_previous, "Previous", app.player::previous, tint = c.text, size = 28.dp)
            Box(Modifier.size(60.dp).clip(CircleShape).background(c.accent).clickable(role = Role.Button, onClick = app.player::toggle), Alignment.Center) {
                Sym(if (state.playing) R.drawable.ms_pause else R.drawable.ms_play_arrow, if (state.playing) "Pause" else "Play", size = 32.dp, tint = c.playerBackground)
            }
            SymButton(R.drawable.ms_skip_next, "Next", app.player::next, tint = c.text, size = 28.dp, enabled = state.hasNext)
        }
        SymButton(R.drawable.ms_keyboard_arrow_up, "Show queue", { sheet.go(QUEUE) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Seek(song: Song) {
    val app = LocalApp.current
    val c = Aether.colors
    val total = (song.duration ?: 0) * 1000L
    if (song.streamUrl != null || total <= 0) {
        Text("Live", Modifier.padding(vertical = 20.dp), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        return
    }
    val position by app.player.positionMs.collectAsStateWithLifecycle()
    var dragged by remember(song.id) { mutableStateOf<Float?>(null) }
    val shown = dragged ?: position.toFloat().coerceIn(0f, total.toFloat())
    Slider(
        shown, { dragged = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Position in the song" }, valueRange = 0f..total.toFloat(),
        onValueChangeFinished = { dragged?.let { app.player.seekTo(it.toLong()) }; dragged = null },
        thumb = { Box(Modifier.size(16.dp).clip(CircleShape).background(c.accent)) },
        track = { SliderDefaults.Track(it, Modifier.height(6.dp), colors = SliderDefaults.colors(activeTrackColor = c.accent, inactiveTrackColor = c.playerTrack), drawStopIndicator = null, thumbTrackGapSize = 0.dp) },
    )
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(clock(shown.toLong() / 1000), color = c.textDim, fontSize = 13.sp)
        Text(clock(total / 1000), color = c.textDim, fontSize = 13.sp)
    }
}

/** Pulling the list down from its top drags the whole queue away. */
private class PullDown(private val sheet: PlayerSheet) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y >= 0 || sheet.position >= QUEUE || source != NestedScrollSource.UserInput) return Offset.Zero
        sheet.drag(available.y, min = PLAYING)
        return Offset(0f, available.y)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
        sheet.drag(available.y, min = PLAYING)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (sheet.position >= QUEUE) return Velocity.Zero
        sheet.release(available.y)
        return available
    }
}

@Composable
private fun Queue(state: PlayerState, sheet: PlayerSheet) {
    val app = LocalApp.current
    val c = Aether.colors
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val picked = remember { mutableStateSetOf<Long>() }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = state.index)
    val reorder = rememberReorderableLazyListState(list) { from, to -> app.player.move(from.index, to.index) }
    val pull = remember(sheet) { PullDown(sheet) }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .draggable(rememberDraggableState { sheet.drag(it, min = PLAYING) }, Orientation.Vertical, onDragStopped = { sheet.release(it) }).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Heading("Queue", size = 19.sp)
                Text(joined(count(state.queue.size, "track"), totalLength(state.queue.sumOf { it.song.duration ?: 0 })), color = c.textDim, fontSize = 14.sp)
            }
            if (editing) {
                SymButton(R.drawable.ms_delete, "Remove selected", {
                    app.player.remove(state.queue.indices.filter { state.queue[it].uid in picked })
                    picked.clear()
                }, tint = c.danger, enabled = picked.isNotEmpty())
                SymButton(R.drawable.ms_check, "Done editing", { editing = false; picked.clear() }, tint = c.accent)
            } else {
                Toggle(R.drawable.ms_swap_horiz, "Shuffle", state.shuffle, app.player::toggleShuffle)
                Toggle(R.drawable.ms_refresh, "Repeat", state.repeat, app.player::toggleRepeat)
                Box {
                    SymButton(R.drawable.ms_more_vert, "Queue menu", { menu = true }, tint = c.accent)
                    Menu(menu, { menu = false }, listOf(
                        MenuEntry("Edit queue", R.drawable.ms_edit) { editing = true },
                        MenuEntry("Save as playlist", R.drawable.ms_save) { naming = true },
                        MenuEntry("Clear queue", R.drawable.ms_delete, divided = true, danger = true) { app.player.clear() },
                    ))
                }
            }
        }
        HorizontalDivider(color = c.border)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().nestedScroll(pull), list) {
            itemsIndexed(state.queue, key = { _, e -> e.uid }) { i, entry ->
                ReorderableItem(reorder, key = entry.uid, enabled = editing) {
                    if (i == state.index && !editing) return@ReorderableItem Current(entry.song, i + 1)
                    Row(
                        Modifier.fillMaxWidth().background(if (i == state.index) c.accentSoft else c.background)
                            .clickable { if (!editing) app.player.playAt(i) else if (!picked.remove(entry.uid)) picked.add(entry.uid) }
                            .alpha(if (!canPlay(entry.song)) 0.35f else if (i < state.index && !editing) 0.5f else 1f)
                            .heightIn(min = 54.dp).padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (editing) Checkbox(entry.uid in picked, null, Modifier.padding(12.dp))
                        else Text("${i + 1}", Modifier.width(44.dp), color = c.textDim, fontSize = 14.sp, textAlign = TextAlign.Center)
                        Cover(entry.song.coverArt, Modifier.size(40.dp), shape = RoundedCornerShape(4.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(entry.song.title, color = c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(entry.song.artist.orEmpty(), color = c.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (editing) Sym(R.drawable.ms_drag_indicator, "Move ${entry.song.title}", Modifier.draggableHandle(), size = 28.dp)
                        else Text(songLength(entry.song.duration), color = c.textDim, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    if (naming) NewPlaylistDialog(state.queue.map { it.song }, "Save as playlist", onClose = { naming = false })
}

@Composable
private fun Toggle(icon: Int, name: String, on: Boolean, onClick: () -> Unit) {
    val c = Aether.colors
    Box(Modifier.clip(CircleShape).background(if (on) c.accentSoft else Color.Transparent)) {
        SymButton(icon, "$name ${if (on) "on" else "off"}", onClick, tint = if (on) c.accent else c.textDim)
    }
}

@Composable
private fun Current(song: Song, number: Int) {
    val c = Aether.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(164.dp).background(c.accentSoft), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(c.accent))
        Text("$number", Modifier.width(41.dp), color = c.textDim, fontSize = 14.sp, textAlign = TextAlign.Center)
        Cover(song.coverArt, Modifier.size(140.dp), CoverSize.Large)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(song.title, color = c.accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(song.artist.orEmpty(), color = c.accent, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.album.orEmpty(), color = c.accent.copy(alpha = 0.8f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (song.streamUrl == null) Heart(song.id, song.starred, Modifier.offset(x = (-12).dp))
        }
    }
}
