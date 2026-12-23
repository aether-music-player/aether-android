package io.github.aethermusic.android.data

import android.graphics.Bitmap
import io.github.aethermusic.android.testing.AppTest
import io.github.aethermusic.android.testing.FakeServer
import io.github.aethermusic.android.testing.song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream

/** What the app keeps on the phone: answers, plays, covers. */
class DataTest : AppTest() {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `answers are found again, the oldest go at the limit`() {
        val files = AnswerFiles(folder.root, maxBytes = 1000)
        files.put("old", "x".repeat(600))
        folder.root.listFiles()!!.single().setLastModified(1)
        assertNull(files.get("other"))
        // The limit is checked every 50 writes.
        repeat(50) { files.put("new", "y".repeat(600)) }
        assertNull(files.get("old"))
        assertEquals(600, files.get("new")!!.length)
        files.clear()
        assertNull(files.get("new"))
    }

    @Test
    fun `plays are counted per song and server ranks replaced as a whole`() {
        val tracks = parts.tracks
        run {
            tracks.recordPlay(song("a"), 10)
            tracks.recordPlay(song("a"), 20)
            tracks.remember(song("a"))
            tracks.setServerRanks(recent = mapOf(song("a") to 0, song("b") to 1), frequent = mapOf(song("b") to 0))
        }
        val a = run { tracks.find("a") }!!
        assertEquals(2 to 20L, a.playCount to a.lastPlayed)
        assertEquals(0, a.serverRecent)
        assertEquals(song("a"), a.toSong())
        assertEquals(1 to 0, run { tracks.find("b") }!!.let { it.serverRecent to it.serverFrequent })
        run { tracks.setServerRanks(emptyMap(), emptyMap()) }
        assertNull(run { tracks.find("b") }!!.serverRecent)
        assertEquals("plays outlive the ranks", 2, run { tracks.find("a") }!!.playCount)
    }

    private fun picture(): ByteArray =
        ByteArrayOutputStream().also { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Test
    fun `a kept cover shows without a server`() {
        signIn()
        server.answer("/rest/getCoverArt") { FakeServer.bytes(picture(), "image/png") }
        run { parts.covers.keep("al-1") }
        assertEquals("both sizes", 2, server.sent("/rest/getCoverArt").size)
        loseServer()
        assertNotNull(run { parts.covers.bitmap("al-1", CoverSize.Small) })
        assertNull(run { parts.covers.bitmap("al-2", CoverSize.Small) })
        parts.covers.clear()
        assertNull(run { parts.covers.bitmap("al-1", CoverSize.Small) })
    }

    @Test
    fun `a cover is not asked for twice, unless it changed`() {
        signIn()
        server.answer("/rest/getCoverArt") { FakeServer.bytes(picture(), "image/png") }
        repeat(2) { run { parts.covers.bitmap("al-1", CoverSize.Small) } }
        assertEquals(1, server.sent("/rest/getCoverArt").size)
        run { parts.catalog.setArtistPicture("al-1") {} }
        run { parts.covers.bitmap("al-1", CoverSize.Small) }
        assertEquals(2, server.sent("/rest/getCoverArt").size)
        assertFalse(parts.covers.blurred("al-1").memoryCacheKey == parts.covers.request("al-1", CoverSize.Small).memoryCacheKey)
        assertTrue(parts.covers.blurred("al-1").memoryCacheKey!!.contains("blur"))
    }
}
