package io.github.aethermusic.android.offline

/** Which songs deserve the space. */
enum class Keep(val label: String) { Both("Both"), MostPlayed("Most played"), Recent("Recent") }

/** A song that could be kept on the phone, with everything the ranking looks at. */
data class Candidate(
    val key: String,
    val size: Long,
    val playCount: Int = 0,
    val lastPlayed: Long = 0,
    val serverRecent: Int? = null,
    val serverFrequent: Int? = null,
)

/**
 * Orders songs from the one to keep longest to the first to go. Songs played on this phone come
 * first, because those plays are counted per song. The server only tells which *albums* the user
 * plays elsewhere, so songs known from there fill what is left.
 */
fun rank(candidates: List<Candidate>, keep: Keep, useServerHistory: Boolean): List<Candidate> {
    val (here, elsewhere) = candidates.partition { it.playCount > 0 }
    val most = here.sortedWith(compareByDescending<Candidate> { it.playCount }.thenByDescending { it.lastPlayed })
    val recent = here.sortedByDescending { it.lastPlayed }
    val local = merge(keep, most, recent)
    if (!useServerHistory) return local
    val fill = merge(
        keep,
        elsewhere.filter { it.serverFrequent != null }.sortedBy { it.serverFrequent },
        elsewhere.filter { it.serverRecent != null }.sortedBy { it.serverRecent },
    )
    return local + fill
}

private fun merge(keep: Keep, most: List<Candidate>, recent: List<Candidate>): List<Candidate> = when (keep) {
    Keep.MostPlayed -> most
    Keep.Recent -> recent
    // Taking turns gives both lists the same share, however different their scales are.
    Keep.Both -> buildList {
        for (i in 0 until maxOf(most.size, recent.size)) {
            most.getOrNull(i)?.let(::add)
            recent.getOrNull(i)?.let(::add)
        }
    }.distinctBy { it.key }
}

/** The best-ranked songs that fit in [capacity]. One too large for the rest leaves room for the next. */
fun select(ranked: List<Candidate>, capacity: Long): List<Candidate> {
    var left = capacity
    return ranked.filter { c -> (c.size in 1..left).also { if (it) left -= c.size } }
}

/**
 * The keys to remove, in order, to free [needed] bytes: songs without a rank first, then from the
 * worst-ranked up. [untouchable] keys stay even when that frees too little.
 */
fun victims(stored: Map<String, Long>, ranking: Map<String, Int>, needed: Long, untouchable: Set<String>): List<String> {
    if (needed <= 0) return emptyList()
    var freed = 0L
    return stored.entries
        .filter { it.key !in untouchable }
        .sortedByDescending { ranking[it.key] ?: Int.MAX_VALUE }
        .takeWhile { e -> (freed < needed).also { freed += e.value } }
        .map { it.key }
}
