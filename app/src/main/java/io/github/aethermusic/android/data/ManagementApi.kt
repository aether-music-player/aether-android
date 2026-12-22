package io.github.aethermusic.android.data

import io.github.aethermusic.android.core.Connectivity
import io.github.aethermusic.android.core.OfflineException
import io.github.aethermusic.android.session.SessionManager
import io.github.aethermusic.opensubsonic.CoverUpload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import java.io.IOException

@Serializable
data class ApiToken(
    val tokenId: String,
    val name: String,
    val kind: String,
    val type: String = "",
    val createdAt: String? = null,
    val lastUsedAt: String? = null,
)

@Serializable
data class CreatedToken(val token: String = "", val username: String? = null, val password: String? = null)

@Serializable
data class WishlistItem(
    val id: Int = 0,
    val kind: String,
    val mbid: String = "",
    val title: String,
    val artist: String = "",
    val album: String = "",
    val date: String = "",
    val type: String = "",
    val disambiguation: String = "",
    val note: String = "",
    @SerialName("in_library") val inLibrary: Boolean = false,
    @SerialName("match_id") val matchId: Int? = null,
    @SerialName("match_album_id") val matchAlbumId: Int? = null,
    @SerialName("wishlist_id") val wishlistId: Int? = null,
) {
    /** Where the entry lives in the catalog once a scan found it. */
    val libraryRoute: String?
        get() = when {
            !inLibrary || matchId == null -> null
            kind == "artist" -> "artist/ar-$matchId"
            kind == "album" -> "album/al-$matchId"
            else -> matchAlbumId?.let { "album/al-$it" }
        }
}

/** What the wishlist accepts as a new entry: the MusicBrainz snapshot, or a title typed by hand. */
@Serializable
private data class WishlistAdd(
    val kind: String, val mbid: String, val title: String, val artist: String, val album: String,
    val date: String, val type: String, val disambiguation: String, val note: String,
)

@Serializable private data class WishlistAdds(val items: List<WishlistAdd>)
@Serializable private data class WishlistItems(val items: List<WishlistItem> = emptyList())
@Serializable private data class WishlistResults(val results: List<WishlistItem> = emptyList())
@Serializable private data class WishlistPatch(val note: String, val title: String? = null, val kind: String? = null)
@Serializable private data class Tokens(val tokens: List<ApiToken> = emptyList())
@Serializable private data class NewToken(val name: String, val type: String)
@Serializable private data class PasswordChange(val currentPassword: String, val newPassword: String)
@Serializable private data class Problem(val detail: String? = null, val title: String? = null)

/** A station in the radio-browser.info directory. */
@Serializable
data class DirectoryStation(
    val name: String, val streamUrl: String, val homepage: String = "", val favicon: String = "", val tags: String = "",
    val country: String = "", val codec: String = "", val bitrate: Int = 0, val uuid: String = "",
)

@Serializable
data class ArtistMatch(
    val mbid: String, val name: String, val type: String = "", val disambiguation: String = "",
    val lifeSpanBegin: String = "", val lifeSpanEnd: String = "",
)

@Serializable data class ArtistPicture(val url: String, val thumbUrl: String, val provider: String = "")
@Serializable private data class ArtistPictureChoice(val mbid: String, val url: String)

class ApiException(val status: Int, message: String) : IOException(message)

/** The part of Aether's own `/api/v0` a phone needs. Everything about music goes through `/rest`. */
class ManagementApi(private val session: SessionManager, private val connectivity: Connectivity) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    suspend fun changePassword(current: String, new: String) {
        send("PUT", "auth/password", json.encodeToString(PasswordChange(current, new)))
    }

    suspend fun tokens(): List<ApiToken> = json.decodeFromString<Tokens>(send("GET", "auth/tokens")).tokens

    suspend fun createToken(name: String, type: String): CreatedToken =
        json.decodeFromString(send("POST", "auth/tokens", json.encodeToString(NewToken(name, type))))

    suspend fun revokeToken(id: String) {
        send("DELETE", "auth/tokens/$id")
    }

    suspend fun wishlist(): List<WishlistItem> = json.decodeFromString<WishlistItems>(send("GET", "wishlist")).items

    suspend fun searchWishlist(kind: String, query: String): List<WishlistItem> =
        json.decodeFromString<WishlistResults>(send("GET", "wishlist/search", query = mapOf("kind" to kind, "q" to query))).results

    suspend fun addToWishlist(items: List<WishlistItem>) {
        val adds = items.map { WishlistAdd(it.kind, it.mbid, it.title, it.artist, it.album, it.date, it.type, it.disambiguation, it.note) }
        send("POST", "wishlist", json.encodeToString(WishlistAdds(adds)))
    }

    /** The server refuses a new title or kind for an entry that came from MusicBrainz. */
    suspend fun updateWishlist(item: WishlistItem) {
        val manual = item.mbid.isEmpty()
        val patch = WishlistPatch(item.note, item.title.takeIf { manual }, item.kind.takeIf { manual })
        send("PUT", "wishlist/${item.id}", json.encodeToString(patch))
    }

    suspend fun deleteWishlist(id: Int) {
        send("DELETE", "wishlist/$id")
    }

    suspend fun searchStations(query: String): List<DirectoryStation> =
        json.decodeFromString(send("GET", "radiobrowser/search", query = mapOf("q" to query, "limit" to "25")))

    suspend fun stationLogo(url: String): CoverUpload =
        exchange("GET", "radiobrowser/favicon", null, mapOf("url" to url)) { CoverUpload(it.bytes(), it.contentType()?.toString() ?: "image/png") }

    suspend fun searchArtists(name: String): List<ArtistMatch> = json.decodeFromString(send("GET", "musicbrainz/search", query = mapOf("q" to name)))

    suspend fun artistPictures(mbid: String): List<ArtistPicture> =
        json.decodeFromString(send("GET", "artists/image-candidates", query = mapOf("mbid" to mbid)))

    /** @param id the artist's id in the music API, such as `ar-12` */
    suspend fun setArtistPicture(id: String, mbid: String, url: String) {
        send("PUT", "artists/${id.substringAfterLast('-')}/image-from-search", json.encodeToString(ArtistPictureChoice(mbid, url)))
    }

    private suspend fun send(method: String, path: String, body: String? = null, query: Map<String, String> = emptyMap()): String =
        exchange(method, path, body, query) { it.string() }

    private suspend fun <T> exchange(method: String, path: String, body: String?, query: Map<String, String>, read: (ResponseBody) -> T): T =
        runInterruptible(Dispatchers.IO) {
            if (connectivity.isOffline) throw OfflineException()
            val server = session.session?.server ?: throw IOException("Not signed in")
            val url = "$server/api/v0/$path".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val request = Request.Builder().url(url).method(method, body?.toRequestBody("application/json".toMediaType())).build()
            session.cookieClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) return@use read(response.body)
                val text = response.body.string()
                if (response.code == 401) session.markExpired()
                val problem = runCatching { json.decodeFromString<Problem>(text) }.getOrNull()
                throw ApiException(response.code, problem?.detail ?: problem?.title ?: "HTTP ${response.code}")
            }
        }
}
