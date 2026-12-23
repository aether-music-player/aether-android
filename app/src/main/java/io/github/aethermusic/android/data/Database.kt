package io.github.aethermusic.android.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.aethermusic.opensubsonic.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

private val JSON = Json { ignoreUnknownKeys = true; explicitNulls = false }

/** A track this phone knows about: how often it played here, and how the server ranks its album. */
@Entity(tableName = "tracks")
data class Track(
    @PrimaryKey val id: String,
    val song: String,
    val playCount: Int = 0,
    val lastPlayed: Long = 0,
    /** Position among the albums the user played last anywhere, or null. */
    val serverRecent: Int? = null,
    /** Position among the albums the user played most anywhere, or null. */
    val serverFrequent: Int? = null,
) {
    fun toSong(): Song = JSON.decodeFromString(song)
}

fun Song.toJson(): String = JSON.encodeToString(this)

/** Something the user did while the server could not hear it. */
@Entity(tableName = "pending")
data class Pending(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val action: String,
    val target: String,
    val at: Long,
) {
    companion object {
        const val PLAYED = "played"
        const val STAR = "star"
        const val UNSTAR = "unstar"
    }
}

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks")
    fun observeAll(): Flow<List<Track>>

    @Query("SELECT * FROM tracks")
    suspend fun all(): List<Track>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun find(id: String): Track?

    @Upsert
    suspend fun put(tracks: List<Track>)

    @Query("UPDATE tracks SET serverRecent = NULL, serverFrequent = NULL")
    suspend fun forgetServerRanks()

    @Delete
    suspend fun drop(tracks: List<Track>)

    /** Makes the track known without counting a play: it is on the phone because it was streamed. */
    @Transaction
    suspend fun remember(song: Song) {
        put(listOf((find(song.id) ?: Track(song.id, "")).copy(song = song.toJson())))
    }

    @Transaction
    suspend fun recordPlay(song: Song, at: Long) {
        val old = find(song.id)
        put(listOf((old ?: Track(song.id, "")).copy(song = song.toJson(), playCount = (old?.playCount ?: 0) + 1, lastPlayed = at)))
    }

    @Transaction
    suspend fun setServerRanks(recent: Map<Song, Int>, frequent: Map<Song, Int>) {
        forgetServerRanks()
        val known = all().associateBy { it.id }
        val recentById = recent.mapKeys { it.key.id }
        val frequentById = frequent.mapKeys { it.key.id }
        put((recent.keys + frequent.keys).distinctBy { it.id }.map { song ->
            (known[song.id] ?: Track(song.id, "")).copy(
                song = song.toJson(), serverRecent = recentById[song.id], serverFrequent = frequentById[song.id],
            )
        })
    }

    @Query("DELETE FROM tracks")
    suspend fun clear()
}

@Dao
interface PendingDao {
    @Query("SELECT * FROM pending ORDER BY id")
    suspend fun all(): List<Pending>

    @Upsert
    suspend fun add(pending: Pending)

    @Query("DELETE FROM pending WHERE id = :id")
    suspend fun remove(id: Long)

    @Query("DELETE FROM pending")
    suspend fun clear()
}

@Database(entities = [Track::class, Pending::class], version = 1)
abstract class AetherDatabase : RoomDatabase() {
    abstract fun tracks(): TrackDao
    abstract fun pending(): PendingDao
}
