package io.github.aethermusic.android.offline

import org.junit.Assert.assertEquals
import org.junit.Test

class CachePlanTest {
    private val often = Candidate("often", 10, playCount = 9, lastPlayed = 1)
    private val lately = Candidate("lately", 10, playCount = 1, lastPlayed = 9)
    private val middle = Candidate("middle", 10, playCount = 5, lastPlayed = 5)
    private val elsewhere = Candidate("elsewhere", 10, serverRecent = 0)
    private val all = listOf(elsewhere, middle, lately, often)

    private fun keys(keep: Keep, history: Boolean = false) = rank(all, keep, history).map { it.key }

    @Test
    fun `each mode ranks by its own measure`() {
        assertEquals(listOf("often", "middle", "lately"), keys(Keep.MostPlayed))
        assertEquals(listOf("lately", "middle", "often"), keys(Keep.Recent))
        assertEquals(listOf("often", "lately", "middle"), keys(Keep.Both))
    }

    @Test
    fun `songs played on other devices come after those played here`() {
        assertEquals(listOf("often", "lately", "middle", "elsewhere"), keys(Keep.Both, history = true))
    }

    @Test
    fun `a selection never exceeds the capacity and fills gaps with smaller songs`() {
        val songs = listOf(Candidate("a", 60), Candidate("b", 50), Candidate("c", 40), Candidate("unknown", 0))
        assertEquals(listOf("a", "c"), select(songs, 100).map { it.key })
    }

    @Test
    fun `unranked songs go first, then the worst ranked, and only as many as needed`() {
        val stored = mapOf("best" to 10L, "worst" to 10L, "stray" to 10L)
        val ranking = mapOf("best" to 0, "worst" to 1)
        assertEquals(listOf("stray"), victims(stored, ranking, 5, emptySet()))
        assertEquals(listOf("stray", "worst"), victims(stored, ranking, 15, emptySet()))
        assertEquals(emptyList<String>(), victims(stored, ranking, 0, emptySet()))
    }

    @Test
    fun `the song being played is never removed`() {
        assertEquals(listOf("b"), victims(mapOf("a" to 10L, "b" to 10L), emptyMap(), 100, setOf("a")))
    }
}
