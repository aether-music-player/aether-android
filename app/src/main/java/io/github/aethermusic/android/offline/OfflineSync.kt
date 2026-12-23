package io.github.aethermusic.android.offline

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.aethermusic.android.AetherApp
import io.github.aethermusic.android.core.Connectivity
import io.github.aethermusic.android.core.Settings
import io.github.aethermusic.android.data.Catalog
import io.github.aethermusic.android.data.Track
import io.github.aethermusic.android.data.TrackDao
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Duration

/** Keeps the most deserving songs on the phone: decides which they are and fetches what is missing. */
class OfflineSync(
    private val context: Context,
    private val settings: Settings,
    private val store: OfflineStore,
    private val tracks: TrackDao,
    private val catalog: Catalog,
    private val connectivity: Connectivity,
    private val fetchCover: suspend (Song) -> Unit,
    scope: CoroutineScope,
) {
    private val _progress = MutableStateFlow<Pair<Int, Int>?>(null)

    /** Songs fetched and songs wanted while a sync runs, else null. */
    val progress: StateFlow<Pair<Int, Int>?> = _progress

    init {
        scope.launch {
            @OptIn(FlowPreview::class)
            combine(tracks.observeAll(), settings.offlineKeep.flow, settings.offlineServerHistory.flow) { all, _, _ -> all }
                .debounce(500)
                .collect { applyRanking(it) }
        }
    }

    private fun applyRanking(all: List<Track>): List<Pair<Candidate, Song>> {
        val songs = all.associate { it.toSong().let { s -> s.cacheKey() to (it to s) } }
        val candidates = songs.map { (key, v) ->
            val (t, s) = v
            Candidate(key, s.size ?: 0, t.playCount, t.lastPlayed, t.serverRecent, t.serverFrequent)
        }
        val ranked = rank(candidates, settings.offlineKeep.value, settings.offlineServerHistory.value)
        store.setRanking(ranked.map { it.key })
        return ranked.map { it to songs.getValue(it.key).second }
    }

    private val running = Mutex()

    /** Returns true when everything wanted is on the phone. */
    suspend fun run(): Boolean = running.withLock { sync() }

    private suspend fun sync(): Boolean {
        catalog.flushPending()
        if (!settings.offlineEnabled.value || connectivity.isOffline) return true
        try {
            if (settings.offlineServerHistory.value) askServer()
            val ranked = applyRanking(tracks.all()).toMap()
            store.trim()
            val wanted = select(ranked.keys.toList(), store.capacity()).map(ranked::getValue)
            wanted.forEachIndexed { i, song ->
                _progress.value = i to wanted.size
                if (store.has(song) || store.isInPlayer(song)) return@forEachIndexed
                try {
                    store.download(song)
                    fetchCover(song)
                } catch (e: IOException) {
                    // One song missing on the server must not stop the rest; a lost server must.
                    if (connectivity.isOffline) throw e
                }
            }
            forgetPassersBy()
            return true
        } catch (_: IOException) {
            return false
        } finally {
            _progress.value = null
        }
    }

    /** Songs streamed once and removed since, which neither this phone nor the server ranks. */
    private suspend fun forgetPassersBy() = tracks.drop(
        tracks.all().filter { it.playCount == 0 && it.serverRecent == null && it.serverFrequent == null && !store.has(it.toSong()) },
    )

    private suspend fun askServer() {
        suspend fun songs(type: String): Map<Song, Int> {
            val ranks = LinkedHashMap<Song, Int>()
            catalog.client.albumList(type, SERVER_ALBUMS).fetch().forEachIndexed { rank, album ->
                catalog.get(catalog.client.album(album.id)).song.forEach { ranks.putIfAbsent(it, rank) }
            }
            return ranks
        }
        tracks.setServerRanks(recent = songs("recent"), frequent = songs("frequent"))
    }

    // --- scheduling ----------------------------------------------------------

    private val constraints: Constraints
        get() = Constraints.Builder()
            .setRequiredNetworkType(if (settings.offlineWifiOnly.value) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresStorageNotLow(true)
            .build()

    fun schedulePeriodic() {
        val work = PeriodicWorkRequestBuilder<OfflineWorker>(Duration.ofHours(6)).setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("offline-periodic", ExistingPeriodicWorkPolicy.UPDATE, work)
    }

    /** @param restart true when the settings changed, which makes a running sync pointless. */
    fun scheduleNow(restart: Boolean = false) {
        if (!settings.offlineEnabled.value) return
        val work = OneTimeWorkRequestBuilder<OfflineWorker>().setConstraints(constraints).build()
        val policy = if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, policy, work)
    }

    fun scheduleRest() {
        val work = OneTimeWorkRequestBuilder<OfflineWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
    }

    fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(NOW)
    }

    private companion object {
        const val NOW = "offline-now"
        const val SERVER_ALBUMS = 20
    }
}

class OfflineWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = (applicationContext as AetherApp).container
        if (app.session.session == null) return Result.success()
        // The system stops a worker after ten minutes; stopping first lets the rest be scheduled.
        val done = withTimeoutOrNull(Duration.ofMinutes(9).toMillis()) { app.offlineSync.run() }
        if (done == null) app.offlineSync.scheduleRest()
        return if (done == false) Result.retry() else Result.success()
    }
}
