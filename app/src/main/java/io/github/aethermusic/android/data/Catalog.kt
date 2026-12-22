package io.github.aethermusic.android.data

import io.github.aethermusic.android.core.Connectivity
import io.github.aethermusic.android.core.OfflineException
import io.github.aethermusic.opensubsonic.CoverChange
import io.github.aethermusic.opensubsonic.CoverUpload
import io.github.aethermusic.opensubsonic.RadioStation
import io.github.aethermusic.opensubsonic.Song
import io.github.aethermusic.opensubsonic.SubsonicClient
import io.github.aethermusic.opensubsonic.SubsonicException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** A page's data on its way: first what the server said last time, then what it says now. */
data class Loaded<out T>(val data: T? = null, val loading: Boolean = false, val error: String? = null)

/** What a change touched, so that open pages know to load again. */
enum class Change { Playlists, Radio, Stars, Wishlist, Covers }

/**
 * The music on the server as the app sees it: reads that survive losing the network, and the
 * user's own changes. Favorites and plays made offline wait here until the server can take them.
 */
class Catalog(
    val client: SubsonicClient,
    private val pending: PendingDao,
    private val connectivity: Connectivity,
    private val scope: CoroutineScope,
) {
    private val _changes = MutableSharedFlow<Change>(extraBufferCapacity = 16)
    val changes: SharedFlow<Change> = _changes

    private val _stars = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Hearts the user touched. They win over loaded pages, which may be older than the tap. */
    val stars: StateFlow<Map<String, Boolean>> = _stars

    private val _coverVersions = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Bumped when a cover changes: its URL stays the same, so caches have to be told. */
    val coverVersions: StateFlow<Map<String, Int>> = _coverVersions

    private val flushing = Mutex()

    init {
        scope.launch { connectivity.reconnected.collect { flushPending() } }
    }

    fun <T> load(query: SubsonicClient.Query<T>): Flow<Loaded<T>> = flow {
        val old = query.remembered()
        if (connectivity.isOffline && old != null) return@flow emit(Loaded(old))
        emit(Loaded(old, loading = true))
        try {
            emit(Loaded(query.fetch()))
        } catch (e: IOException) {
            // Known offline, an old page is simply the page; the banner says the rest.
            emit(Loaded(old, error = if (old != null && connectivity.isOffline) null else e.describe()))
        }
    }

    /** For code that needs the answer itself: fresh when possible, else the remembered one. */
    suspend fun <T> get(query: SubsonicClient.Query<T>): T = try {
        query.fetch()
    } catch (e: IOException) {
        query.remembered() ?: throw e
    }

    fun changed(change: Change) {
        _changes.tryEmit(change)
    }

    // --- favorites and plays -------------------------------------------------

    fun setStarred(id: String, starred: Boolean) {
        val before = _stars.value[id]
        _stars.update { it + (id to starred) }
        scope.launch {
            try {
                report(Pending(action = if (starred) Pending.STAR else Pending.UNSTAR, target = id, at = System.currentTimeMillis()))
                changed(Change.Stars)
            } catch (_: SubsonicException) {
                _stars.update { if (before == null) it - id else it + (id to before) }
            }
        }
    }

    suspend fun played(song: Song, at: Long) = report(Pending(action = Pending.PLAYED, target = song.id, at = at))

    /** Counts a playlist as played; only a statistic, so a failure is not worth a word. */
    fun playedPlaylist(id: String) {
        scope.launch { runCatching { played(Song(id, ""), System.currentTimeMillis()) } }
    }

    /** Stored first and sent from storage: the order of taps survives, and so does a crash. */
    private suspend fun report(what: Pending) {
        pending.add(what)
        flushPending(refused = what)
    }

    /** Sends what waited. An entry the server refuses is dropped: it would be refused forever. */
    suspend fun flushPending(refused: Pending? = null): Unit = flushing.withLock {
        if (connectivity.isOffline) return
        for (p in pending.all()) {
            try {
                when (p.action) {
                    Pending.PLAYED -> client.scrobble(p.target, p.at)
                    Pending.STAR -> client.setStarred(p.target, true)
                    Pending.UNSTAR -> client.setStarred(p.target, false)
                }
                pending.remove(p.id)
            } catch (e: SubsonicException) {
                if (e.code == 40 || e.code == 44) return
                pending.remove(p.id)
                if (refused != null && p.target == refused.target && p.at == refused.at) throw e
            } catch (_: IOException) {
                return
            }
        }
    }

    // --- playlists and radio -------------------------------------------------

    suspend fun createPlaylist(name: String, songs: List<Song>) = changing(Change.Playlists) {
        client.createPlaylist(name, songs.filter { it.streamUrl == null }.map { it.id })
    }

    suspend fun addToPlaylist(id: String, songs: List<Song>) =
        changing(Change.Playlists) { client.addToPlaylist(id, songs.map { it.id }) }

    suspend fun savePlaylist(id: String, name: String, comment: String, public: Boolean, songs: List<String>?) =
        changing(Change.Playlists) {
            client.updatePlaylist(id, name, comment, public)
            if (songs != null) client.replacePlaylistTracks(id, songs)
            // A generated cover carries the name.
            coverChanged(id)
        }

    suspend fun deletePlaylist(id: String) = changing(Change.Playlists) { client.deletePlaylist(id) }

    /** @param logo the cover of a new station */
    suspend fun saveStation(id: String?, name: String, url: String, homepage: String?, logo: CoverUpload? = null) = changing(Change.Radio) {
        if (id == null) {
            val before = if (logo == null) emptySet() else client.radioStations().fetch().map { it.id }.toSet()
            client.createStation(name, url, homepage)
            if (logo != null) {
                // The station is saved by now, so a logo the server does not take is no reason to report a failure.
                try {
                    client.radioStations().fetch().find { it.id !in before && it.streamUrl == url }?.let { changeCover(CoverTarget.station(it), CoverChange.Upload(logo)) }
                } catch (_: IOException) {
                }
            }
        } else {
            client.updateStation(id, name, url, homepage)
            coverChanged(id)
        }
    }

    suspend fun deleteStation(id: String) = changing(Change.Radio) { client.deleteStation(id) }

    suspend fun changeCover(target: CoverTarget, change: CoverChange) = changing(Change.Covers) {
        client.changeCover(target.endpoint, target.idParam, target.id, change, target.extra)
        coverChanged(target.id)
    }

    suspend fun setArtistPicture(id: String, set: suspend () -> Unit) = changing(Change.Covers) {
        set()
        coverChanged(id)
    }

    private fun coverChanged(id: String) = _coverVersions.update { it + (id to (it[id] ?: 0) + 1) }

    private suspend fun <T> changing(change: Change, block: suspend () -> T): T = block().also { changed(change) }

    suspend fun forget() {
        pending.clear()
        _stars.value = emptyMap()
        _coverVersions.value = emptyMap()
    }
}

/** An entity whose cover can be changed, and the extension endpoint that does it. */
data class CoverTarget(val id: String, val endpoint: String, val idParam: String = "id", val extra: Map<String, String> = emptyMap()) {
    companion object {
        fun album(id: String) = CoverTarget(id, "updateAlbum")
        fun artist(id: String) = CoverTarget(id, "updateArtist")
        fun genre(coverId: String) = CoverTarget(coverId, "updateGenre")
        fun playlist(id: String) = CoverTarget(id, "updatePlaylist", "playlistId")
        fun station(s: RadioStation) = CoverTarget(
            s.id, "updateInternetRadioStation",
            extra = mapOf("name" to s.name, "streamUrl" to s.streamUrl, "homepageUrl" to s.homepageUrl.orEmpty()),
        )
    }
}

/** An error in words for the user. */
fun Throwable.describe(): String = when (this) {
    is CancellationException -> throw this
    is OfflineException -> "You are offline"
    is SubsonicException, is ApiException -> message ?: "The server refused"
    is IOException -> "Could not reach the server"
    else -> message ?: "Something went wrong"
}
