package io.github.aethermusic.android.offline

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import io.github.aethermusic.android.core.Settings
import io.github.aethermusic.android.testing.AppTest
import io.github.aethermusic.android.testing.FakeServer
import io.github.aethermusic.android.testing.song
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(UnstableApi::class)
class OfflineTest : AppTest() {
    private val store get() = parts.offline
    private val sync get() = parts.offlineSync
    private val a = song("a")
    private val b = song("b")
    private val c = song("c")

    @Before
    fun open() {
        signIn()
        server.answer("/rest/stream") { FakeServer.bytes(ByteArray(1000) { 7 }, "audio/mpeg") }
    }

    /** Reads a song the way the player does. */
    private fun play(song: Song): Int = run {
        withContext(Dispatchers.IO) {
            val source = store.playback.createDataSource()
            try {
                source.open(DataSpec(song.playbackUri()))
                DataSourceUtil.readToEnd(source).size
            } finally {
                source.close()
            }
        }
    }

    private fun kept(vararg songs: Song) = until("${songs.map { it.id }} on the phone, not ${store.contents.value.complete}") {
        store.contents.value.complete == songs.map { it.cacheKey() }.toSet()
    }

    private fun streams() = server.sent("/rest/stream").map { it.url.queryParameter("id") }

    // --- the store -----------------------------------------------------------

    @Test
    fun `a downloaded song plays without a server and is not fetched twice`() {
        run { store.download(a) }
        run { store.download(a) }
        kept(a)
        assertTrue(store.has(a))
        assertEquals(1000, store.contents.value.bytes)
        loseServer()
        assertEquals(1000, play(a))
        assertEquals(listOf("a"), streams())
        assertFalse("another size is another file", store.has(a.copy(size = 999)))
    }

    @Test
    fun `a streamed song is stored on the way, unless that is switched off`() {
        assertEquals(1000, play(a))
        kept(a)
        parts.settings.offlineEnabled.value = false
        play(b)
        kept(a)
        assertEquals("what is here still plays from here", 1000, play(a))
        assertEquals(listOf("a", "b"), streams())
        run { store.clear() }
        kept()
    }

    @Test
    fun `a refusal is never stored as music`() {
        server.refuseRest("stream", 70)
        refused<IOException> { store.download(a) }
        kept()
    }

    @Test
    fun `the limit holds at every write, and the worst ranked song goes`() {
        parts.settings.offlineCapacity.value = 2500
        store.setRanking(listOf(c, a, b).map { it.cacheKey() })
        for (song in listOf(a, b, c)) run { store.download(song) }
        kept(a, c)
        store.protect(listOf(a))
        assertTrue(store.isInPlayer(a))
        parts.settings.offlineCapacity.value = 1500
        kept(a)
        assertEquals("larger than the limit: played, not kept", 1000, play(b.copy(size = 9000)))
        kept(a)
    }

    /** A phone with room for [songs] songs above the space that must stay free. */
    private fun phoneWithRoomFor(songs: Int) {
        val room = songs * 1000L + 500
        store.freeSpace = { 500 * Settings.MIB + room - store.contents.value.bytes }
    }

    @Test
    fun `a phone that fills up keeps its reserve, whatever the limit says`() {
        store.setRanking(listOf(c, a, b).map { it.cacheKey() })
        run { store.download(a) }
        run { store.download(b) }
        kept(a, b)
        store.freeSpace = { 500 * Settings.MIB - 500 }
        store.trim()
        kept(a)
        assertEquals("no room: played, not kept", 1000, play(c.copy(size = 5000)))
        kept(a)
    }

    @Test
    fun `the sync wants no more than the phone has room for`() {
        parts.settings.offlineServerHistory.value = false
        phoneWithRoomFor(1)
        run { parts.tracks.recordPlay(a, 2) }
        run { parts.tracks.recordPlay(b, 1) }
        assertTrue(run { sync.run() })
        kept(a)
        assertEquals("b is not fetched only to be removed", listOf("a"), streams())
    }

    @Test
    fun `radio goes straight to the station`() {
        server.answer("/live") { FakeServer.bytes(ByteArray(10), "audio/mpeg") }
        assertEquals(10, play(Song("radio-x", "X", streamUrl = "${server.url}/live")))
        assertNull("the key stays with the server", server.sent("/live").single().url.queryParameter("apiKey"))
        kept()
    }

    // --- the sync ------------------------------------------------------------

    private fun history() {
        server.answerRest("getAlbumList2", """"albumList2":{"album":[{"id":"al-1","name":"A"}]}""")
        server.answerRest("getAlbum", """"album":{"id":"al-1","name":"A","song":[{"id":"c","title":"C","size":1000}]}""")
    }

    @Test
    fun `songs played here come first, albums played elsewhere fill the rest`() {
        history()
        run { parts.tracks.recordPlay(a, 1) }
        assertTrue(run { sync.run() })
        kept(a, c)
        assertEquals(listOf("a", "c"), streams())
        assertTrue("covers come along", server.sent("/rest/getCoverArt").isNotEmpty())
        assertNull(sync.progress.value)
    }

    @Test
    fun `without server history only plays on this phone count`() {
        history()
        parts.settings.offlineServerHistory.value = false
        run { parts.tracks.recordPlay(a, 1) }
        run { parts.tracks.remember(b) }
        run { sync.run() }
        kept(a)
        assertNull("a song passing by is forgotten", run { parts.tracks.find("b") })
    }

    @Test
    fun `a song the server lost does not stop the others, a lost server does`() {
        parts.settings.offlineServerHistory.value = false
        run { parts.tracks.recordPlay(a, 2) }
        run { parts.tracks.recordPlay(b, 1) }
        server.answer("/rest/stream") { r ->
            if (r.url.queryParameter("id") == "a") FakeServer.json("", 404) else FakeServer.bytes(ByteArray(1000), "audio/mpeg")
        }
        assertTrue(run { sync.run() })
        kept(b)
        run { parts.tracks.recordPlay(c, 3) }
        server.down = true
        assertFalse(run { sync.run() })
    }

    @Test
    fun `switched off or offline there is nothing to do`() {
        run { parts.tracks.recordPlay(a, 1) }
        parts.settings.offlineEnabled.value = false
        assertTrue(run { sync.run() })
        parts.settings.offlineEnabled.value = true
        loseServer()
        assertTrue(run { sync.run() })
        assertTrue(streams().isEmpty())
    }

    // --- the background job --------------------------------------------------

    private fun jobs(name: String) = WorkManager.getInstance(app).getWorkInfosForUniqueWork(name).get()

    @Test
    fun `the job waits for Wi-Fi unless the user allows any network`() {
        until("the jobs of the sign-in") { jobs("offline-now").isNotEmpty() && jobs("offline-periodic").isNotEmpty() }
        assertEquals(NetworkType.UNMETERED, jobs("offline-now").single().constraints.requiredNetworkType)
        parts.settings.offlineWifiOnly.value = false
        sync.scheduleNow(restart = true)
        val now = jobs("offline-now").single { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(NetworkType.CONNECTED, now.constraints.requiredNetworkType)
        sync.scheduleRest()
        sync.cancel()
        until("all cancelled") { jobs("offline-now").all { it.state.isFinished } }
        parts.settings.offlineEnabled.value = false
        sync.scheduleNow()
        assertTrue(jobs("offline-now").all { it.state.isFinished })
    }

    @Test
    fun `the job runs a sync and does nothing without an account`() {
        fun work() = run { TestListenableWorkerBuilder<OfflineWorker>(app).build().doWork() }
        run { parts.tracks.recordPlay(a, 1) }
        assertEquals(ListenableWorker.Result.success(), work())
        kept(a)
        run { parts.session.signOut() }
        assertEquals(ListenableWorker.Result.success(), work())
        kept()
    }
}
