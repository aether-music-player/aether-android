package io.github.aethermusic.android.player

import kotlin.random.Random

/** A play order over [count] slots that starts with [first], so turning shuffle on never replays or skips. */
fun shuffledFrom(first: Int, count: Int, random: Random = Random): IntArray {
    val rest = (0 until count).filter { it != first }.shuffled(random)
    return (if (first in 0 until count) listOf(first) + rest else rest).toIntArray()
}

/** Which slot is playing, and how the kept slots are numbered, once a queue is reduced to [kept]. */
fun indexAfterFilter(current: Int, kept: List<Int>): Int =
    kept.indexOfFirst { it >= current }.let { if (it == -1) 0 else it }
