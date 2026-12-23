package io.github.aethermusic.android.player

import android.content.Context
import android.os.SystemClock
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder.UnshuffledShuffleOrder
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import io.github.aethermusic.android.core.Connectivity
import io.github.aethermusic.android.core.Messages
import io.github.aethermusic.android.core.OfflineException
import io.github.aethermusic.android.data.Catalog
import io.github.aethermusic.android.data.TrackDao
import io.github.aethermusic.android.offline.OfflineStore
import io.github.aethermusic.android.offline.OfflineSync
import io.github.aethermusic.android.offline.playbackUri
import io.github.aethermusic.opensubsonic.RadioStation
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/** One slot of the queue. The same song can sit in several, so a slot has an identity of its own. */
data class QueueEntry(val uid: Long, val song: Song)

data class PlayerState(
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Boolean = false,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
) {
    val current: Song? get() = queue.getOrNull(index)?.song
}

@Serializable
private data class StoredQueue(
    val songs: List<Song>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeat: Boolean,
    val savedAt: Long,
    /** The slots' numbers before shuffling, which is how switching shuffle off finds the old order. */
    val uids: List<Long> = emptyList(),
)

fun RadioStation.toSong() =
    Song(id = "radio-$name", title = name, artist = "Internet Radio", streamUrl = streamUrl, coverArt = coverArt)

/**
 * The one player of the app. The screens and the media session both drive this object, on the main
 * thread; [PlaybackService] only keeps it alive and puts it on the lock screen.
 */
@OptIn(UnstableApi::class)
class PlayerConnection(
    context: Context,
    private val store: OfflineStore,
    private val catalog: Catalog,
    private val tracks: TrackDao,
    private val offlineSync: OfflineSync,
    private val connectivity: Connectivity,
    private val messages: Messages,
    private val scope: CoroutineScope,
) {
    val exo: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(store.playback).setLoadErrorHandlingPolicy(PatientPolicy()))
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(50_000, 120_000, 1_500, 3_000).build())
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs

    private val uids = AtomicLong()
    private val file = File(context.filesDir, "queue.json")
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    // Unstarted, so that the player's first events do not find a queue still to be loaded.
    private val restored: Job = scope.launch(start = CoroutineStart.LAZY) { restore() }
    private var counted = false
    private var countedUid: Long? = null
    private var saving: Job? = null
    private var pushing: Job? = null
    private var pushed: Pair<List<String>, Int>? = null

    /**
     * When playback stopped because the server went away, or null. It goes on when the server is back soon,
     * unless the user paused: music that starts by itself hours later is a shock.
     */
    private var stoppedAt: Long? = null

    init {
        exo.setShuffleOrder(UnshuffledShuffleOrder(0))
        exo.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = publish()

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                val uid = (item?.localConfiguration?.tag as? QueueEntry)?.uid
                if (uid != countedUid || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) counted = false
                countedUid = uid
                songAt(exo.currentMediaItemIndex)?.let { song ->
                    note("Now ${song.title}")
                    if (song.streamUrl == null) scope.launch { tracks.remember(song) }
                }
                store.protect(listOfNotNull(songAt(exo.currentMediaItemIndex), songAt(exo.nextMediaItemIndex)))
                queueChanged()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) queueChanged()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    stoppedAt = null
                    retried = false
                } else {
                    save()
                    push(force = true)
                }
            }

            /** A pause can come from the app, a headset or the notification. */
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) stoppedAt = null
            }

            /** The flag can also come from the system, so the work hangs on the flag and not on the button. */
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (restored.isCompleted) afterEvents { reorder(exo.shuffleModeEnabled) }
            }

            override fun onPlayerError(error: PlaybackException) = afterEvents { recover(error) }
        })
        restored.start()
        scope.launch { tick() }
        scope.launch {
            connectivity.reconnected.collect {
                stoppedAt?.let { if (SystemClock.elapsedRealtime() - it < RESUME_WITHIN_MS) play() }
                stoppedAt = null
                push(force = false)
            }
        }
    }

    /**
     * Runs [change] once the player has told everyone about the current event. Changing the queue from
     * inside a callback shows the media session, which listens too, a queue and a position that do not fit.
     */
    private fun afterEvents(change: () -> Unit) {
        scope.launch(Dispatchers.Main) { change() }
    }

    private fun songAt(index: Int): Song? =
        if (index in 0 until exo.mediaItemCount) (exo.getMediaItemAt(index).localConfiguration?.tag as? QueueEntry)?.song else null

    private fun publish() {
        val old = _state.value
        val count = exo.mediaItemCount
        val unchanged = old.queue.size == count &&
            old.queue.indices.all { exo.getMediaItemAt(it).localConfiguration?.tag === old.queue[it] }
        _state.value = PlayerState(
            queue = if (unchanged) old.queue else List(count) { exo.getMediaItemAt(it).localConfiguration!!.tag as QueueEntry },
            index = exo.currentMediaItemIndex,
            playing = exo.playWhenReady && exo.playbackState != Player.STATE_ENDED && exo.playbackState != Player.STATE_IDLE,
            buffering = exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady,
            shuffle = exo.shuffleModeEnabled,
            repeat = exo.repeatMode == Player.REPEAT_MODE_ALL,
            hasNext = exo.hasNextMediaItem(),
            hasPrevious = exo.hasPreviousMediaItem(),
        )
        _positionMs.value = exo.currentPosition
    }

    private suspend fun tick() {
        var ticks = 0
        while (scope.isActive) {
            delay(500)
            if (!exo.isPlaying) continue
            _positionMs.value = exo.currentPosition
            countPlay()
            // Twice a second, so 20 ticks are 10 seconds and 60 are 30.
            ticks++
            if (ticks % 20 == 0) save()
            if (ticks % 60 == 0) push(force = true)
        }
    }

    /** A song counts as played after half of it, or four minutes; one under 30 seconds never does. */
    private fun countPlay() {
        val song = _state.value.current ?: return
        if (counted || song.streamUrl != null) return
        val total = exo.duration.takeIf { it > 0 } ?: ((song.duration ?: 0) * 1000L)
        if (total < 30_000 || exo.currentPosition < min(total / 2, 240_000)) return
        counted = true
        val now = System.currentTimeMillis()
        scope.launch {
            tracks.recordPlay(song, now)
            offlineSync.scheduleNow()
            runCatching { catalog.played(song, now) }
        }
    }

    // --- the queue -----------------------------------------------------------

    private fun Song.toItem(uid: Long = uids.incrementAndGet()): MediaItem {
        val entry = QueueEntry(uid, this)
        return MediaItem.Builder()
            .setMediaId(id)
            .setUri(playbackUri())
            .setTag(entry)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title).setArtist(artist).setAlbumTitle(album)
                    .setArtworkUri(coverArt?.let { "$COVER_SCHEME:$it".toUri() })
                    .setIsPlayable(true).setIsBrowsable(false)
                    .setExtras(Bundle())
                    .build(),
            )
            .build()
    }

    /** Without a server only stored songs can play, so the rest is left out instead of failing one by one. */
    private fun playable(songs: List<Song>, start: Int = 0): Pair<List<Song>, Int>? {
        if (songs.isEmpty()) return null
        if (!connectivity.isOffline) return songs to start
        val kept = songs.indices.filter { songs[it].streamUrl != null || store.has(songs[it]) }
        if (kept.isEmpty()) {
            messages.show("Not on this phone. You are offline.")
            return null
        }
        return kept.map(songs::get) to indexAfterFilter(start, kept)
    }

    fun playAll(songs: List<Song>, start: Int = 0) {
        val (list, index) = playable(songs, start) ?: return
        val items = list.map { it.toItem() }
        if (exo.shuffleModeEnabled) exo.setMediaItems(shuffledFrom(index, items.size).map(items::get), 0, 0)
        else exo.setMediaItems(items, index, 0)
        play()
    }

    fun enqueue(songs: List<Song>) {
        val (list, _) = playable(songs) ?: return
        exo.addMediaItems(list.map { it.toItem() })
        messages.show(if (list.size == 1) "Added to queue" else "Added ${list.size} songs to the queue")
    }

    fun play() {
        if (exo.mediaItemCount == 0) return
        if (exo.playbackState == Player.STATE_ENDED) exo.seekToDefaultPosition(exo.currentMediaItemIndex)
        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
        exo.play()
    }

    fun toggle() = if (_state.value.playing) exo.pause() else play()

    fun next() {
        if (exo.hasNextMediaItem()) {
            exo.seekToNextMediaItem()
            play()
        }
    }

    /** Restarts the song when it is past its first seconds, like every player does. */
    fun previous() {
        exo.seekToPrevious()
        play()
    }

    fun seekTo(ms: Long) {
        exo.seekTo(ms)
        _positionMs.value = ms
    }

    fun playAt(index: Int) {
        exo.seekToDefaultPosition(index)
        play()
    }

    fun remove(indices: Collection<Int>) = indices.sortedDescending().forEach { exo.removeMediaItem(it) }

    fun move(from: Int, to: Int) = exo.moveMediaItem(from, to)

    fun clear() {
        exo.stop()
        exo.clearMediaItems()
    }

    fun toggleShuffle() {
        exo.shuffleModeEnabled = !exo.shuffleModeEnabled
    }

    /**
     * Shuffling moves the songs themselves instead of using the player's hidden play order: what the
     * queue shows, what plays next and what the server is told are then the same thing.
     */
    private fun reorder(shuffled: Boolean) {
        val count = exo.mediaItemCount
        if (count < 2) return
        val current = exo.currentMediaItemIndex
        val items = List(count) { exo.getMediaItemAt(it) }
        fun uid(i: Int) = (items[i].localConfiguration?.tag as QueueEntry).uid
        val order = if (shuffled) shuffledFrom(current, count).toList() else items.indices.sortedBy(::uid)
        val at = order.indexOf(current)
        // Everything around the current song is replaced; the song itself plays on undisturbed.
        exo.removeMediaItems(current + 1, count)
        exo.removeMediaItems(0, current)
        exo.addMediaItems(0, order.take(at).map(items::get))
        exo.addMediaItems(order.drop(at + 1).map(items::get))
    }

    fun toggleRepeat() {
        exo.repeatMode = if (exo.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
    }

    // --- trouble -------------------------------------------------------------

    private var retried = false

    private fun recover(error: PlaybackException) {
        val index = exo.currentMediaItemIndex
        val position = exo.currentPosition
        val song = songAt(index)
        note("Error ${error.errorCodeName} in ${song?.title}")
        // Paused while the song was loading: nothing may start by itself. The next play tries this song again.
        if (!exo.playWhenReady) return
        val after = (index + 1 until exo.mediaItemCount) + if (exo.repeatMode == Player.REPEAT_MODE_ALL) 0 until index else emptyList()
        if (connectivity.isOffline && song?.streamUrl == null) {
            // Go on with what is here; come back to this song only if nothing is.
            val next = after.firstOrNull { i -> songAt(i)?.let { it.streamUrl == null && store.has(it) } == true }
            if (next != null) return playAt(next)
            stoppedAt = SystemClock.elapsedRealtime()
            exo.seekTo(index, position)
            messages.show("Playback stopped: the server cannot be reached")
            return
        }
        // The network failed while this song loaded and is back by now: the song deserves a second try.
        if (error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT && !retried) {
            retried = true
            exo.seekTo(index, position)
            return play()
        }
        messages.show("Could not play ${song?.title ?: "this song"}")
        // A repeating queue of broken songs would go round forever, so this never wraps.
        if (index + 1 < exo.mediaItemCount) playAt(index + 1)
    }

    /** Rides out a short gap in the network before giving a song up. */
    private class PatientPolicy : DefaultLoadErrorHandlingPolicy(6) {
        override fun getRetryDelayMsFor(info: LoadErrorInfo): Long {
            val hopeless = generateSequence<Throwable>(info.exception) { it.cause }
                .any { it is OfflineException || it is HttpDataSource.InvalidContentTypeException }
            if (hopeless || super.getRetryDelayMsFor(info) == C.TIME_UNSET) return C.TIME_UNSET
            return min(1000L * info.errorCount, 5000L)
        }
    }

    private val _log = MutableStateFlow<List<String>>(emptyList())

    /** The last things the player did, for the About page. */
    val log: StateFlow<List<String>> = _log

    private fun note(text: String) {
        val time = LocalTime.now().truncatedTo(ChronoUnit.SECONDS)
        _log.value = (listOf("$time  $text") + _log.value).take(LOG_LINES)
    }

    // --- remembering the queue -----------------------------------------------

    private fun queueChanged() {
        if (!restored.isCompleted) return
        save()
        pushing?.cancel()
        pushing = scope.launch {
            delay(1_000)
            push(force = false)
        }
    }

    private fun save() {
        if (!restored.isCompleted) return
        // Read from the player: the published state is one event behind while a callback runs.
        val entries = List(exo.mediaItemCount) { exo.getMediaItemAt(it).localConfiguration!!.tag as QueueEntry }
        val stored = StoredQueue(
            entries.map { it.song }, exo.currentMediaItemIndex, exo.currentPosition,
            exo.shuffleModeEnabled, exo.repeatMode == Player.REPEAT_MODE_ALL, System.currentTimeMillis(), entries.map { it.uid },
        )
        saving?.cancel()
        saving = scope.launch {
            delay(300)
            withContext(Dispatchers.IO) { file.writeText(json.encodeToString(stored)) }
        }
    }

    /** Hands the queue to the server, so another device can go on from here. Radio has no place in it. */
    private fun push(force: Boolean) {
        if (!restored.isCompleted || connectivity.isOffline) return
        val songs = List(exo.mediaItemCount) { songAt(it)!! }
        val kept = songs.indices.filter { songs[it].streamUrl == null }
        if (songs.isNotEmpty() && kept.isEmpty()) return
        val ids = kept.map { songs[it].id }
        val index = indexAfterFilter(exo.currentMediaItemIndex, kept)
        if (!force && pushed == ids to index) return
        val position = exo.currentPosition.coerceAtLeast(0)
        scope.launch {
            try {
                catalog.client.saveQueue(ids, index, position)
                pushed = ids to index
            } catch (_: IOException) {
                // The next change or the next tick brings a newer one anyway.
            }
        }
    }

    /** What played here last, unless another device moved on since. */
    private suspend fun restore() {
        val local = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<StoredQueue>(file.readText()) }.getOrNull()
        }
        if (local != null) {
            exo.repeatMode = if (local.repeat) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            exo.shuffleModeEnabled = local.shuffle
            val known = local.uids.takeIf { it.size == local.songs.size }
            known?.maxOrNull()?.let(uids::set)
            show(local.songs, local.index, local.positionMs, known)
        }
    }

    /** Takes over the queue another device left on the server. Called once there is a session. */
    suspend fun adoptServerQueue() {
        restored.join()
        val local = withContext(Dispatchers.IO) { runCatching { json.decodeFromString<StoredQueue>(file.readText()) }.getOrNull() }
        val remote = try {
            catalog.client.savedQueue()
        } catch (_: IOException) {
            return
        } ?: return
        val changed = remote.changed?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0
        // This phone's own last save comes back a little later than it was stored here.
        val newer = local == null || local.songs.isEmpty() || changed > local.savedAt + OWN_SAVE_MS
        if (!newer || remote.entry.isEmpty() || _state.value.playing) return
        pushed = remote.entry.map { it.id } to remote.currentIndex
        show(remote.entry, remote.currentIndex, remote.position)
    }

    private fun show(songs: List<Song>, index: Int, positionMs: Long, uids: List<Long>? = null) {
        if (songs.isEmpty()) return
        exo.setMediaItems(songs.mapIndexed { i, s -> if (uids == null) s.toItem() else s.toItem(uids[i]) }, index.coerceIn(songs.indices), positionMs.coerceAtLeast(0))
    }

    /** Drops the queue of an account that is leaving, without telling the server it was emptied. */
    suspend fun forget() {
        pushing?.cancel()
        clear()
        pushing?.cancel()
        saving?.cancel()
        pushed = null
        withContext(Dispatchers.IO) { file.delete() }
    }

    suspend fun awaitRestored() = restored.join()

    companion object {
        /** Artwork addresses handed to the system: resolved in the app, so the server's key stays inside. */
        const val COVER_SCHEME = "aether-cover"
        private const val OWN_SAVE_MS = 15_000L
        private const val RESUME_WITHIN_MS = 10 * 60 * 1000L
        const val LOG_LINES = 100
    }
}
