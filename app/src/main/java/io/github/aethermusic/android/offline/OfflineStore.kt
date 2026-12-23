package io.github.aethermusic.android.offline

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import io.github.aethermusic.android.core.Settings
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineStart
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/** What is on the phone right now. */
data class OfflineContents(
    /** Keys of the songs that are here from the first byte to the last. */
    val complete: Set<String> = emptySet(),
    val bytes: Long = 0,
    /** The phone has too little free space for the limit the user chose. */
    val short: Boolean = false,
)

/**
 * The songs on the phone. The player reads through [playback]: a stored song never touches the
 * network, and a streamed one is stored on the way. The storage limit holds at every write, not
 * only when a background job looks.
 */
@OptIn(UnstableApi::class)
class OfflineStore(
    context: Context,
    private val settings: Settings,
    scope: CoroutineScope,
    http: OkHttpClient,
    plainHttp: OkHttpClient,
    private val streamUrl: (String) -> String?,
) {
    private val evictor = CapacityEvictor()

    /**
     * The bytes the phone has left. Tests replace it to fill the phone. getAllocatableBytes would
     * count the caches of other apps as free, and a database write cannot use those.
     */
    @SuppressLint("UsableSpace")
    @VisibleForTesting
    var freeSpace: () -> Long = { context.filesDir.usableSpace }

    /**
     * The limit the user chose, or less when the phone has no room for it. A full phone crashes
     * every app that writes to a database, this one included, so the songs give way first.
     */
    fun capacity(): Long =
        minOf(settings.offlineCapacity.value, cache.cacheSpace + freeSpace() - RESERVE).coerceAtLeast(0)

    // Not in cacheDir: the system empties that when space runs low, and "offline" would be gone.
    private val cache by lazy {
        SimpleCache(File(context.filesDir, "songs"), evictor, StandaloneDatabaseProvider(context))
    }

    private val touched = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _contents = MutableStateFlow(OfflineContents())
    val contents: StateFlow<OfflineContents> = _contents

    /** The server answers a refused stream with JSON and status 200, which must never be stored as music. */
    private val upstream = OkHttpDataSource.Factory(http)
        .setContentTypePredicate { type -> type == null || !(type.contains("json") || type.contains("xml") || type.contains("html")) }
    private val radio = OkHttpDataSource.Factory(plainHttp).setUserAgent("Aether")

    init {
        scope.launch(Dispatchers.IO) {
            touched.tryEmit(Unit)
            @kotlin.OptIn(FlowPreview::class)
            touched.sample(500).collect { recount() }
        }
        scope.launch(Dispatchers.IO) { settings.offlineCapacity.flow.collect { trim() } }
    }

    private fun recount() {
        val keys = cache.keys.toSet()
        _contents.value = OfflineContents(
            complete = keys.filter(::isComplete).toSet(),
            bytes = cache.cacheSpace,
            short = capacity() < settings.offlineCapacity.value,
        )
    }

    private fun isComplete(key: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length != C.LENGTH_UNSET.toLong() && cache.isCached(key, 0, length)
    }

    fun has(song: Song): Boolean = song.cacheKey() in _contents.value.complete

    fun setRanking(keys: List<String>) {
        evictor.ranking = keys.withIndex().associate { (i, key) -> key to i }
    }

    /** The song being played stays, whatever its rank. */
    fun protect(songs: List<Song>) {
        evictor.untouchable = songs.map { it.cacheKey() }.toSet()
    }

    /** The player stores these itself, and holds a lock on them that a download would wait for. */
    fun isInPlayer(song: Song): Boolean = song.cacheKey() in evictor.untouchable

    /** Applies a smaller limit, or a fuller phone, at once. */
    fun trim() = evictor.makeRoom(cache, 0, null)

    suspend fun clear() = withContext(Dispatchers.IO) {
        cache.keys.toList().forEach(cache::removeResource)
        recount()
    }

    /** Fetches the whole song, or what is missing of it. */
    suspend fun download(song: Song) = withContext(Dispatchers.IO) {
        if (isComplete(song.cacheKey())) return@withContext
        val source = cached(CacheDataSource.FLAG_BLOCK_ON_CACHE)
        val writer = CacheWriter(source, routed(DataSpec(song.playbackUri())), null, null)
        coroutineScope {
            // cache() blocks its thread, so a second coroutine has to pass a cancellation on.
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    writer.cancel()
                }
            }
            writer.cache()
            watcher.cancel()
        }
    }

    private fun cached(flags: Int): CacheDataSource = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(upstream)
        .setFlags(flags)
        .createDataSource()

    /** Turns the app's own song address into the server's, at the last moment. */
    private fun routed(spec: DataSpec): DataSpec {
        val id = spec.uri.getQueryParameter("id").orEmpty()
        val url = streamUrl(id) ?: throw IOException("Not signed in")
        return spec.buildUpon().setUri(url).setKey(spec.uri.getQueryParameter("key")).build()
    }

    /** Where the player reads from: this store for songs, the open network for radio. */
    val playback = DataSource.Factory { Router() }

    private inner class Router : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var current: DataSource? = null

        override fun addTransferListener(listener: TransferListener) {
            listeners += listener
        }

        override fun open(dataSpec: DataSpec): Long {
            val isSong = dataSpec.uri.scheme == SCHEME
            val key = dataSpec.uri.takeIf { isSong }?.getQueryParameter("key")
            val source = when {
                !isSong -> radio.createDataSource()
                // Switched off, or a song larger than the whole limit: play it, keep nothing new.
                !isStorable(key.orEmpty()) && !isComplete(key.orEmpty()) -> upstream.createDataSource()
                else -> cached(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            }
            listeners.forEach(source::addTransferListener)
            current = source
            return source.open(if (isSong) routed(dataSpec) else dataSpec)
        }

        private fun isStorable(key: String): Boolean =
            settings.offlineEnabled.value && key.substringAfter('@').toLong() in 1..capacity()

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = checkNotNull(current).read(buffer, offset, length)
        override fun getUri(): Uri? = current?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
        override fun close() {
            current?.close()
            current = null
        }
    }

    private inner class CapacityEvictor : CacheEvictor {
        @Volatile var ranking: Map<String, Int> = emptyMap()
        @Volatile var untouchable: Set<String> = emptySet()

        override fun requiresCacheSpanTouches() = false
        override fun onCacheInitialized() {}
        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) =
            makeRoom(cache, length.coerceAtLeast(0), key)

        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            touched.tryEmit(Unit)
            makeRoom(cache, 0, span.key)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            touched.tryEmit(Unit)
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {}

        fun makeRoom(cache: Cache, incoming: Long, writing: String?) {
            val excess = cache.cacheSpace + incoming - capacity()
            if (excess <= 0) return
            val stored = cache.keys.associateWith { key -> cache.getCachedSpans(key).sumOf { it.length } }
            val keep = if (writing == null) untouchable else untouchable + writing
            victims(stored, ranking, excess, keep).forEach { key -> cache.getCachedSpans(key).toList().forEach(cache::removeSpan) }
        }
    }

    companion object {
        private const val SCHEME = "aether"

        /** Android calls storage low at 5% free or 500 MiB, whichever is less. */
        private const val RESERVE = 500 * Settings.MIB
    }
}

/** The size is part of the key: when the file on the server changes, the old copy no longer matches. */
fun Song.cacheKey(): String = "$id@${size ?: 0}"

/** The address the player gets. It names the song, not the server, and holds no credential. */
fun Song.playbackUri(): Uri = streamUrl?.toUri()
    ?: Uri.Builder().scheme("aether").authority("song").appendQueryParameter("id", id).appendQueryParameter("key", cacheKey()).build()
