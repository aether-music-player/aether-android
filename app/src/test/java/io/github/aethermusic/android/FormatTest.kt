package io.github.aethermusic.android

import io.github.aethermusic.android.player.indexAfterFilter
import io.github.aethermusic.android.player.shuffledFrom
import io.github.aethermusic.android.ui.ago
import io.github.aethermusic.android.ui.clock
import io.github.aethermusic.android.ui.groupByType
import io.github.aethermusic.android.ui.matches
import io.github.aethermusic.android.ui.splitAppearances
import io.github.aethermusic.android.ui.totalLength
import io.github.aethermusic.android.ui.typeLabel
import io.github.aethermusic.android.ui.typeTag
import io.github.aethermusic.opensubsonic.Album
import io.github.aethermusic.opensubsonic.ArtistRef
import io.github.aethermusic.opensubsonic.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FormatTest {
    private fun album(name: String, year: Int = 2000, vararg types: String) = Album(name, name, year = year, releaseTypes = types.toList())

    @Test
    fun `lengths read as in the web UI`() {
        assertEquals("3:05", clock(185))
        assertEquals("1:01:01", clock(3661))
        assertEquals("30 sec", totalLength(30))
        assertEquals("43 min", totalLength(43 * 60 + 20))
        assertEquals("1 hr 5 min", totalLength(3900))
        assertEquals("2 hr", totalLength(7200))
    }

    @Test
    fun `a stored song is found by words of its title, artist and album in any order`() {
        val song = Song("1", "The Kids Aren't Alright", artist = "The Offspring", album = "Americana")
        assertTrue(song.matches("offspring kids"))
        assertTrue(song.matches("AMERIC"))
        assertFalse(song.matches("offspring feelings"))
    }

    @Test
    fun `ages are relative`() {
        val now = Instant.parse("2026-01-10T12:00:00Z")
        assertEquals("2 days ago", ago("2026-01-08T11:00:00Z", now))
        assertEquals("1 hour ago", ago("2026-01-10T12:00:00+01:00", now))
        assertEquals("", ago("not a date", now))
    }

    @Test
    fun `a discography has its types in order, newest first, with rare types folded`() {
        val groups = groupByType(listOf(album("old", 1990), album("new", 2020, "Album"), album("ep", 2001, "EP"), album("single", 2002, "Single")))
        assertEquals(listOf("Albums", "EPs", "Other"), groups.map { it.label })
        assertEquals(listOf("new", "old"), groups.first().albums.map { it.name })
        val singles = List(4) { album("s$it", 2000, "Single") }
        assertEquals(listOf("Singles"), groupByType(singles).map { it.label })
    }

    @Test
    fun `an album by others counts as an appearance`() {
        val own = Album("1", "Own", artists = listOf(ArtistRef("me", "Me")))
        val other = Album("2", "Sampler", artists = listOf(ArtistRef("va", "Various")))
        assertEquals(listOf(own) to listOf(other), splitAppearances(listOf(own, other), "me"))
    }

    @Test
    fun `types are named with the primary one first`() {
        assertEquals("Album · Soundtrack", album("x", 2000, "Soundtrack", "Album").typeLabel())
        assertEquals("Soundtrack", album("x", 2000, "Album", "Soundtrack").typeTag())
        assertEquals("", album("x", 2000, "Album").typeTag())
    }

    @Test
    fun `shuffling starts with the current song and keeps every song`() {
        val order = shuffledFrom(3, 10)
        assertEquals(3, order.first())
        assertEquals((0 until 10).toList(), order.sorted())
    }

    @Test
    fun `a filtered queue goes on at the next song that was kept`() {
        assertEquals(1, indexAfterFilter(3, listOf(0, 4, 5)))
        assertEquals(1, indexAfterFilter(4, listOf(0, 4, 5)))
        assertEquals(0, indexAfterFilter(9, listOf(0, 4, 5)))
    }
}
