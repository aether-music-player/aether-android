package io.github.aethermusic.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.CoverSize
import io.github.aethermusic.android.offline.cacheKey
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.opensubsonic.Song

/** The state of a heart: what the user did last wins over what the page was loaded with. */
@Composable
fun starred(id: String, loaded: String?): Boolean {
    val stars by LocalApp.current.catalog.stars.collectAsStateWithLifecycle()
    return stars[id] ?: (loaded != null)
}

/** False for a song that cannot play now: no server, and not on the phone. */
@Composable
fun canPlay(song: Song): Boolean {
    val app = LocalApp.current
    val offline by app.connectivity.offline.collectAsStateWithLifecycle()
    val contents by app.offline.contents.collectAsStateWithLifecycle()
    return !offline || song.cacheKey() in contents.complete
}

@Composable
fun Cover(
    id: String?, modifier: Modifier = Modifier, size: CoverSize = CoverSize.Small, shape: Shape = Corner,
    @DrawableRes placeholder: Int = R.drawable.ms_music_note, description: String? = null,
) {
    val app = LocalApp.current
    val versions by app.catalog.coverVersions.collectAsStateWithLifecycle()
    Box(modifier.clip(shape).background(Aether.colors.subtle), Alignment.Center) {
        var shown by remember(id) { mutableStateOf(false) }
        if (!shown) Sym(placeholder, null, Modifier.fillMaxSize(0.4f), size = 64.dp, tint = Aether.colors.textDim.copy(alpha = 0.6f))
        if (id != null) {
            val request = remember(id, size, versions[id]) { app.covers.request(id, size) }
            AsyncImage(request, description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { shown = true })
        }
    }
}

@Composable
fun Heart(id: String, loaded: String?, modifier: Modifier = Modifier, tint: Color = Aether.colors.textDim, on: Color = Aether.colors.accent) {
    val app = LocalApp.current
    val isOn = starred(id, loaded)
    SymButton(
        if (isOn) R.drawable.ms_favorite else R.drawable.mso_favorite, if (isOn) "Remove from favorites" else "Add to favorites",
        { app.catalog.setStarred(id, !isOn) }, modifier, tint = if (isOn) on else tint,
    )
}

/** What a card, a list row or a shelf shows of an item, whatever kind it is. */
class Tile(
    val id: String,
    val title: String,
    val subtitle: String,
    val cover: String?,
    @param:DrawableRes val placeholder: Int,
    val onOpen: () -> Unit,
    val onPlay: (() -> Unit)? = null,
    /** Null: this kind has no favorites. */
    val star: StarState? = null,
    val round: Boolean = false,
    val listSubtitle: String = subtitle,
    val meta: List<String> = emptyList(),
    val details: List<String> = emptyList(),
    val locked: Boolean = false,
)

class StarState(val loaded: String?)

@Composable
fun CardView(tile: Tile, modifier: Modifier = Modifier) {
    val c = Aether.colors
    Column(modifier.clip(Corner).clickable(onClick = tile.onOpen).padding(4.dp)) {
        Cover(tile.cover, Modifier.fillMaxWidth().aspectRatio(1f), placeholder = tile.placeholder)
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(tile.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (tile.subtitle.isNotEmpty()) Text(tile.subtitle, color = c.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val dim = c.textDim.copy(alpha = 0.6f)
            if (tile.star != null) Heart(tile.id, tile.star.loaded, Modifier.width(38.dp), tint = dim)
            if (tile.onPlay != null) SymButton(R.drawable.ms_play_arrow, "Play ${tile.title}", tile.onPlay, Modifier.width(40.dp), size = 34.dp, tint = dim)
        }
    }
}

@Composable
fun ListView(tile: Tile, modifier: Modifier = Modifier) {
    val c = Aether.colors
    Row(
        modifier.fillMaxWidth().clip(Corner).clickable(onClick = tile.onOpen).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(tile.cover, Modifier.size(96.dp), shape = if (tile.round) CircleShape else RoundedCornerShape(4.dp), placeholder = tile.placeholder)
        Column(Modifier.weight(1f)) {
            Text(tile.title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (tile.listSubtitle.isNotEmpty()) Text(tile.listSubtitle, color = c.listSubtitle, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = tile.meta.filter { it.isNotEmpty() }
            if (meta.isNotEmpty()) {
                Text(meta.joinToString(" • "), Modifier.padding(top = 4.dp), color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val details = tile.details.filter { it.isNotEmpty() }
            if (details.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tile.locked) Sym(R.drawable.ms_lock, "View only", Modifier.padding(end = 4.dp), size = 13.dp)
                    Text(details.joinToString(" • "), color = c.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (tile.star != null) Heart(tile.id, tile.star.loaded)
    }
}

/** Items as cards or as rows. [header] and [footer] scroll along and take the full width. */
@Composable
fun <T> TileGrid(
    items: List<T>, list: Boolean, key: (T) -> Any, tile: @Composable (T) -> Tile,
    state: LazyGridState = rememberLazyGridState(),
    onEnd: (() -> Unit)? = null,
    header: LazyGridScope.() -> Unit = {},
    footer: LazyGridScope.() -> Unit = {},
) {
    if (onEnd != null) {
        LaunchedEffect(state, items.size) {
            snapshotFlow { state.layoutInfo.run { (visibleItemsInfo.lastOrNull()?.index ?: 0) >= totalItemsCount - 12 } }.collect { if (it) onEnd() }
        }
    }
    LazyVerticalGrid(
        if (list) GridCells.Adaptive(340.dp) else GridCells.Adaptive(156.dp), Modifier.fillMaxSize(), state,
        contentPadding = PaddingValues(horizontal = Gutter, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (list) 8.dp else 22.dp), verticalArrangement = Arrangement.spacedBy(if (list) 4.dp else 12.dp),
    ) {
        header()
        tiles(items, list, key, tile)
        footer()
    }
}

fun <T> LazyGridScope.tiles(items: List<T>, list: Boolean, key: (T) -> Any, tile: @Composable (T) -> Tile) =
    items(items.size, key = { key(items[it]) }, contentType = { list }) { i -> tile(items[i]).let { if (list) ListView(it) else CardView(it) } }

fun LazyGridScope.wide(key: Any? = null, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

// --- songs -------------------------------------------------------------------

@Composable
fun SongTableHeader(numbered: Boolean) {
    val c = Aether.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (numbered) "#" else "", Modifier.width(if (numbered) 30.dp else 40.dp), color = c.textDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        Text("TITLE", Modifier.weight(1f).padding(start = if (numbered) 14.dp else 16.dp), color = c.textDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
        Sym(R.drawable.ms_schedule, "Length", Modifier.padding(end = 44.dp), size = 16.dp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    song: Song, index: Int, onPlay: () -> Unit, onMore: (() -> Unit)?,
    number: Int? = null, subtitle: String? = null, playing: Boolean = false, selected: Boolean = false, length: String,
    leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    val c = Aether.colors
    val here = canPlay(song)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(2.dp))
            .background(if (playing || selected) c.accentSoft else if (index % 2 == 1) c.text.copy(alpha = 0.035f) else Color.Transparent)
            .combinedClickable(onLongClick = onMore, onLongClickLabel = "More", onClick = onPlay)
            .alpha(if (here) 1f else 0.45f).padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        if (number != null) {
            Box(Modifier.width(30.dp), Alignment.CenterEnd) {
                if (playing) Sym(R.drawable.ms_volume_up, "Playing", size = 18.dp, tint = c.accent)
                else Text(if (number > 0) "$number" else "", color = c.textDim, fontSize = 15.sp)
            }
            Spacer(Modifier.width(14.dp))
        } else {
            Cover(song.coverArt, Modifier.size(40.dp), shape = RoundedCornerShape(4.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(song.title, color = if (playing) c.accent else c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, color = c.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(length, Modifier.padding(start = 8.dp), color = c.textDim, fontSize = 13.sp)
        if (trailing != null) trailing()
        else if (onMore != null) SymButton(R.drawable.ms_more_vert, "More for ${song.title}", onMore, Modifier.width(44.dp), size = 20.dp)
        else Spacer(Modifier.width(12.dp))
    }
}

// --- the head of a detail page -------------------------------------------------

private val HeroCyan = Color(0xFF7FDCEB)

@Composable
fun Hero(
    cover: String?, eyebrow: String, title: String, meta: List<String>,
    round: Boolean = false, @DrawableRes placeholder: Int = R.drawable.ms_album,
    link: String? = null, onLink: () -> Unit = {},
    secondLink: String? = null, onSecondLink: () -> Unit = {},
    note: String? = null,
    onPlay: (() -> Unit)?, onQueue: (() -> Unit)?, star: Pair<String, String?>? = null,
) {
    Box(Modifier.fillMaxWidth().background(Color(0xFF0B0F15))) {
        Backdrop(cover, Modifier.matchParentSize())
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val shape: Shape = if (round) CircleShape else Corner
            Cover(cover, Modifier.size(250.dp).shadow(16.dp, shape), CoverSize.Large, shape, placeholder)
            Text(eyebrow.uppercase(), Modifier.padding(top = 18.dp), color = HeroCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp, textAlign = TextAlign.Center)
            Text(title, Modifier.padding(top = 6.dp), color = Color.White, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (link != null) Text(link, Modifier.clip(Corner).clickable(onClick = onLink).padding(horizontal = 8.dp, vertical = 3.dp), color = HeroCyan, fontSize = 19.sp, textAlign = TextAlign.Center)
            if (secondLink != null) Text(secondLink, Modifier.clip(Corner).clickable(onClick = onSecondLink).padding(horizontal = 8.dp, vertical = 3.dp), color = HeroCyan, fontSize = 15.sp, textAlign = TextAlign.Center)
            if (!note.isNullOrBlank()) Text(note, Modifier.padding(top = 4.dp), color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, textAlign = TextAlign.Center)
            val facts = meta.filter { it.isNotEmpty() }
            if (facts.isNotEmpty()) Text(facts.joinToString("   •   "), Modifier.padding(top = 2.dp), color = Color.White.copy(alpha = 0.78f), fontSize = 14.sp, textAlign = TextAlign.Center)
            Row(
                Modifier.padding(top = 20.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(12.dp)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PrimaryButton("Play", icon = R.drawable.ms_play_arrow, enabled = onPlay != null) { onPlay?.invoke() }
                if (onQueue != null) {
                    Row(
                        Modifier.height(44.dp).clip(Corner).clickable(role = Role.Button, onClick = onQueue).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Sym(R.drawable.ms_add, null, size = 18.dp, tint = Color.White)
                        Text("Add to queue", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (star != null) Heart(star.first, star.second, tint = Color.White, on = Color.White)
            }
        }
    }
}

/** The cover, blurred. It is a tiny image scaled up, which looks the same on every Android version. */
@Composable
fun Backdrop(cover: String?, modifier: Modifier) {
    val app = LocalApp.current
    Box(modifier) {
        if (cover != null) {
            val request = remember(cover) { app.covers.blurred(cover) }
            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.7f)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.6f)))))
    }
}
