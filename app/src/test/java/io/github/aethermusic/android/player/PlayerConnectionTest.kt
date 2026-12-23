package io.github.aethermusic.android.player

import androidx.media3.common.Player
import io.github.aethermusic.android.testing.AppTest
import io.github.aethermusic.android.testing.FakeServer
import io.github.aethermusic.android.testing.song
import io.github.aethermusic.opensubsonic.RadioStation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class PlayerConnectionTest : AppTest() {
    private val player get() = parts.player
    private val songs = listOf("a", "b", "c", "d", "e").map { song(it) }
    private val notices = mutableListOf<String>()

    @Before
    fun open() {
        server.answer("/rest/stream") { FakeServer.bytes(FakeServer.wav(40), "audio/wav") }
        parts.scope.launch { parts.messages.messages.collect { notices += it } }
        run { player.awaitRestored() }
        signIn()
    }

    private fun ids(of: PlayerConnection = player) = of.state.value.queue.map { it.song.id }

    /** Lets the phone's clock and the player's own threads run until [condition] holds. */
    private fun playUntil(what: String, condition: () -> Boolean) = until(what) { pass(100); condition() }

    // --- the queue -----------------------------------------------------------

    @Test
    fun `an album plays from the tapped song and can be walked through`() {
        player.playAll(songs, 1)
        pass(0)
        assertEquals(listOf("a", "b", "c", "d", "e"), ids())
        assertEquals("b", player.state.value.current?.id)
        assertTrue(player.state.value.playing)
        player.next()
        player.next()
        player.previous()
        pass(0)
        assertEquals(2, player.state.value.index)
        player.playAt(4)
        pass(0)
        assertFalse(player.state.value.hasNext)
        player.toggle()
        pass(0)
        assertFalse(player.state.value.playing)
        player.toggleRepeat()
        pass(0)
        assertTrue("a repeating queue goes on", player.state.value.hasNext && player.state.value.repeat)
    }

    @Test
    fun `songs can be added, moved and removed`() {
        player.enqueue(songs.take(1))
        player.enqueue(songs.drop(1))
        player.move(0, 4)
        player.remove(listOf(0, 2))
        pass(0)
        assertEquals(listOf("c", "e", "a"), ids())
        assertEquals(listOf("Added to queue", "Added 4 songs to the queue"), notices)
        player.clear()
        pass(0)
        assertTrue(ids().isEmpty())
        player.play()
        assertFalse(player.state.value.playing)
    }

    @Test
    fun `shuffle keeps the current song and switching it off brings the old order back`() {
        player.playAll(songs, 2)
        player.toggleShuffle()
        pass(0)
        assertEquals("c" to 0, player.state.value.let { it.current?.id to it.index })
        assertEquals(songs.map { it.id }.toSet(), ids().toSet())
        player.toggleShuffle()
        pass(0)
        assertEquals(songs.map { it.id }, ids())
        assertEquals(2, player.state.value.index)
    }

    @Test
    fun `offline only stored songs are queued`() {
        run { parts.offline.download(songs[3]) }
        until("stored") { parts.offline.has(songs[3]) }
        loseServer()
        player.playAll(songs)
        pass(0)
        assertEquals(listOf("d"), ids())
        player.enqueue(songs.take(2))
        pass(0)
        assertEquals(listOf("d"), ids())
        assertEquals("Not on this phone. You are offline.", notices.single())
    }

    // --- remembering it ------------------------------------------------------

    @Test
    fun `the next start finds the queue, the order before shuffling included`() {
        player.toggleRepeat()
        player.playAll(songs, 1)
        player.toggleShuffle()
        pass(0)
        val shuffled = ids()
        val file = File(app.filesDir, "queue.json")
        playUntil("the file") { file.exists() && file.readText().contains("\"shuffle\":true") }
        val next = PlayerConnection(app, parts.offline, parts.catalog, parts.tracks, parts.offlineSync, parts.connectivity, parts.messages, parts.scope)
        run { next.awaitRestored() }
        pass(0)
        assertEquals(shuffled, ids(next))
        assertTrue(next.state.value.repeat && next.state.value.shuffle)
        assertFalse("it does not start by itself", next.state.value.playing)
        next.toggleShuffle()
        pass(0)
        assertEquals(songs.map { it.id }, ids(next))
        next.exo.release()
    }

    @Test
    fun `the server gets the queue without radio`() {
        val radio = RadioStation("ra-1", "Jazz", "http://127.0.0.1:1/live").toSong()
        player.playAll(listOf(radio, songs[0], songs[1]), 1)
        player.exo.pause()
        playUntil("the queue on the server") { server.sent("/rest/savePlayQueueByIndex").isNotEmpty() }
        val url = server.sent("/rest/savePlayQueueByIndex").last().url
        assertEquals(listOf("a", "b"), url.queryParameterValues("id"))
        assertEquals("0", url.queryParameter("currentIndex"))
    }

    @Test
    fun `a queue left on another device is taken over, but never while music plays`() {
        fun remote(id: String) = server.answerRest(
            "getPlayQueueByIndex",
            """"playQueueByIndex":{"entry":[{"id":"x","title":"X"},{"id":"$id","title":"Y"}],"currentIndex":1,"position":7000,"changed":"2999-01-01T00:00:00Z"}""",
        )
        remote("y")
        run { player.adoptServerQueue() }
        pass(0)
        assertEquals(listOf("x", "y"), ids())
        assertEquals(1 to 7000L, player.state.value.index to player.positionMs.value)
        player.play()
        pass(0)
        remote("z")
        run { player.adoptServerQueue() }
        assertEquals(listOf("x", "y"), ids())
        run { player.forget() }
        pass(1_000)
        assertTrue(ids().isEmpty())
        assertFalse(File(app.filesDir, "queue.json").exists())
    }

    // --- playing -------------------------------------------------------------

    @Test
    fun `a song counts as played after half of it, once`() {
        server.answer("/rest/stream") { FakeServer.bytes(FakeServer.wav(600), "audio/wav") }
        player.playAll(songs.take(1))
        listenAt(200_000)
        assertTrue("four minutes are not over", server.sent("/rest/scrobble").isEmpty())
        // Silence can rush through the buffer between two looks of the app, so it may take more than one try.
        until("the report") { listenAt(400_000); server.sent("/rest/scrobble").isNotEmpty() }
        listenAt(400_000)
        assertEquals(1, run { parts.tracks.find("a") }!!.playCount)
        assertEquals("a", server.sent("/rest/scrobble").single().url.queryParameter("id"))
        assertTrue(player.log.value.any { "Now Song a" in it })
        player.seekTo(599_000)
        playUntil("the end") { !player.state.value.playing }
        assertEquals(1, server.sent("/rest/scrobble").size)
        player.play()
        pass(0)
        assertTrue("play after the end starts again", player.state.value.playing)
    }

    private fun listenAt(ms: Long) {
        player.exo.pause()
        var at = ms
        var dry = 0
        player.seekTo(at)
        playUntil("the song at $ms") {
            // The simulated audio device takes everything that is loaded at once, where a real one holds less
            // than a second. The player then waits for more while its buffer counts as full; a jump ends that.
            dry = if (player.exo.playbackState == Player.STATE_BUFFERING && !player.exo.isLoading && player.exo.bufferedPosition > at) dry + 1 else 0
            if (dry == 100) {
                dry = 0
                player.seekTo(++at)
            }
            player.exo.playbackState == Player.STATE_READY
        }
        player.play()
        pass(500)
    }

    @Test
    fun `a song that cannot be played is skipped with a word`() {
        server.answer("/rest/stream") { r ->
            if (r.url.queryParameter("id") == "a") FakeServer.json("{}") else FakeServer.bytes(FakeServer.wav(40), "audio/wav")
        }
        player.playAll(songs.take(2))
        playUntil("the next song") { player.state.value.current?.id == "b" }
        assertEquals("Could not play Song a", notices.single())
    }

    @Test
    fun `playback that stopped with the server goes on when it is back`() {
        stopWithServer()
        findServer()
        playUntil("the music again") { player.state.value.playing }
    }

    @Test
    fun `after a pause or a long time the music does not start by itself`() {
        stopWithServer()
        pass(11 * 60_000)
        findServer()
        pass(1_000)
        assertFalse(player.state.value.playing)
        player.play()
        player.exo.pause()
        loseServer()
        findServer()
        pass(1_000)
        assertFalse(player.state.value.playing)
    }

    @Test
    fun `a song that fails while paused starts nothing, neither itself nor the next`() {
        server.answer("/rest/stream") { FakeServer.json("{}") }
        player.playAll(songs.take(2))
        failWhilePaused()
        assertEquals("a", player.state.value.current?.id)
        assertTrue(notices.isEmpty())
        server.answer("/rest/stream") { FakeServer.bytes(FakeServer.wav(40), "audio/wav") }
        player.play()
        playUntil("the song after all") { player.exo.isPlaying }
        assertEquals("a", player.state.value.current?.id)
    }

    @Test
    fun `a pause holds when the server goes away and comes back`() {
        server.down = true
        player.playAll(songs.take(2))
        failWhilePaused()
        loseServer()
        findServer()
        pass(1_000)
        assertFalse(player.state.value.playing)
    }

    private fun failWhilePaused() {
        player.exo.pause()
        playUntil("the error") { player.log.value.any { "Error" in it } }
        pass(1_000)
        assertFalse(player.state.value.playing)
    }

    private fun stopWithServer() {
        // The app only finds out when it asks for the first song.
        server.down = true
        player.playAll(songs.take(2))
        playUntil("the stop") { notices.any { "server cannot be reached" in it } }
        assertFalse(player.state.value.playing)
        assertEquals("a", player.state.value.current?.id)
    }

    @Test
    fun `a station becomes a song that is played as is`() {
        val song = RadioStation("ra-1", "Jazz", "http://s", coverArt = "ra-1").toSong()
        assertEquals("http://s", song.streamUrl)
        assertNull(song.size)
    }
}
