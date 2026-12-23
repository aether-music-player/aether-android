package io.github.aethermusic.android.ui

import io.github.aethermusic.opensubsonic.Album
import io.github.aethermusic.opensubsonic.Song
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime

fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun songLength(seconds: Int?): String = if (seconds == null || seconds <= 0) "" else clock(seconds.toLong())

fun totalLength(seconds: Int?): String {
    if (seconds == null || seconds <= 0) return ""
    if (seconds < 60) return "$seconds sec"
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    return when {
        h == 0 -> "$m min"
        m > 0 -> "$h hr $m min"
        else -> "$h hr"
    }
}

fun count(n: Int?, one: String, many: String = one + "s"): String = when (n) {
    null, 0 -> ""
    1 -> "1 $one"
    else -> "$n $many"
}

fun joined(vararg parts: String?): String = parts.filter { !it.isNullOrBlank() }.joinToString(" • ")

fun bytes(n: Long): String = when {
    n >= 1L shl 30 -> "%.1f GB".format(n / (1L shl 30).toDouble()).replace(".0 ", " ").replace(",0 ", " ")
    n >= 1L shl 20 -> "${n shr 20} MB"
    n > 0 -> "${(n shr 10).coerceAtLeast(1)} KB"
    else -> "0 MB"
}

fun ago(timestamp: String?, now: Instant = Instant.now()): String {
    val then = timestamp?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } ?: return ""
    val d = Duration.between(then, now)
    return when {
        d.toMinutes() < 1 -> "just now"
        d.toHours() < 1 -> count(d.toMinutes().toInt(), "minute") + " ago"
        d.toDays() < 1 -> count(d.toHours().toInt(), "hour") + " ago"
        d.toDays() < 30 -> count(d.toDays().toInt(), "day") + " ago"
        d.toDays() < 365 -> count((d.toDays() / 30).toInt(), "month") + " ago"
        else -> count((d.toDays() / 365).toInt(), "year") + " ago"
    }
}

// --- release types (webui/src/lib/releaseTypes.ts and releaseGrouping.ts) ------

private val PRIMARY = listOf("Album", "EP", "Single", "Broadcast", "Other")
val RELEASE_TYPE_LABELS = linkedMapOf("Album" to "Albums", "Single" to "Singles", "EP" to "EPs", "Broadcast" to "Broadcast", "Other" to "Other")
private const val FOLD_BELOW = 4

private fun Album.primaryType(): String? = releaseTypes.firstNotNullOfOrNull { t -> PRIMARY.find { it.equals(t, ignoreCase = true) } }

/** "Album · Soundtrack": the primary type first. */
fun Album.typeLabel(): String {
    val primary = primaryType()
    val rest = releaseTypes.filter { t -> PRIMARY.none { it.equals(t, ignoreCase = true) } }
    return (listOfNotNull(primary) + rest).joinToString(" · ").ifEmpty { "Album" }
}

/** What a list says about an album's type: nothing for a plain album. */
fun Album.typeTag(): String {
    val rest = releaseTypes.filter { t -> PRIMARY.none { it.equals(t, ignoreCase = true) } }
    val tags = listOfNotNull(primaryType().takeIf { it != "Album" }) + rest
    return (if (isCompilation && "Compilation" !in tags) tags + "Compilation" else tags).joinToString(" · ")
}

data class ReleaseGroup(val label: String, val albums: List<Album>)

/** Albums the artist made, and those with only a track by them. */
fun splitAppearances(albums: List<Album>, artistId: String): Pair<List<Album>, List<Album>> =
    albums.partition { a -> a.artists.isEmpty() || a.artists.any { it.id == artistId } }

/** The discography in sections, newest first. A type with only a few releases goes to "Other". */
fun groupByType(albums: List<Album>): List<ReleaseGroup> {
    val buckets = albums.groupBy { it.primaryType() ?: "Album" }.toMutableMap()
    val folded = buckets.filter { (type, list) -> type !in listOf("Album", "EP", "Other") && list.size < FOLD_BELOW }
    if (folded.isNotEmpty()) {
        folded.keys.forEach(buckets::remove)
        buckets["Other"] = buckets["Other"].orEmpty() + folded.values.flatten()
    }
    return PRIMARY.mapNotNull { type ->
        buckets[type]?.let { list -> ReleaseGroup(RELEASE_TYPE_LABELS.getValue(type), list.sortedByDescending { it.year ?: 0 }) }
    }
}

/** True when every word of [term] is somewhere in the song's title, artist or album. */
fun Song.matches(term: String): Boolean {
    val text = joined(title, artist, album)
    return term.split(' ').filter { it.isNotEmpty() }.all { text.contains(it, ignoreCase = true) }
}
