package io.github.aethermusic.opensubsonic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** The server answered, and the answer is a refusal. */
class SubsonicException(val code: Int, message: String) : IOException(message)

/** The server answered something that is not a Subsonic response. */
class BadResponseException(val status: Int) : IOException("Unexpected answer from the server (HTTP $status)")

/** An image to upload as a cover. */
class CoverUpload(val bytes: ByteArray, val mimeType: String)

/** What to do with an entity's cover: exactly one of the fields is set. */
sealed interface CoverChange {
    data class Upload(val file: CoverUpload) : CoverChange
    data object Clear : CoverChange
    data class Generate(val style: String, val variation: Int) : CoverChange
}

/** Remembers successful answers of read requests, so they can be shown again without a server. */
interface AnswerStore {
    fun put(key: String, json: String)
    fun get(key: String): String?
}

/**
 * An OpenSubsonic client. It builds and parses requests and nothing else: credentials are the
 * job of [http]'s interceptors, so a URL built here never carries a secret.
 *
 * @param baseUrl read on every call, because the user can move to another server.
 */
class SubsonicClient(
    private val http: OkHttpClient,
    private val clientName: String,
    private val answers: AnswerStore? = null,
    private val baseUrl: () -> String?,
) {
    /** A read request: it can be sent, or answered from what the server said last time. */
    inner class Query<T> internal constructor(
        private val endpoint: String,
        private val params: List<Pair<String, String?>>,
        private val pick: (Body) -> T?,
    ) {
        private val key = endpoint + "?" + params.filter { it.second != null }.joinToString("&") { "${it.first}=${it.second}" }

        suspend fun fetch(): T {
            val json = send(Request.Builder().url(url(endpoint, params)).build())
            val value = extract(json)
            answers?.put(key, json)
            return value
        }

        /** The last successful answer, or null when there is none. */
        suspend fun remembered(): T? = runInterruptible(Dispatchers.IO) {
            answers?.get(key)?.let { runCatching { extract(it) }.getOrNull() }
        }

        private fun extract(json: String): T = pick(parse(json)) ?: throw SubsonicException(0, "Empty answer")
    }

    // --- browsing ----------------------------------------------------------

    fun musicFolders() = Query("getMusicFolders", emptyList()) { it.musicFolders ?: MusicFolders() }

    fun albumList(type: String, size: Int, offset: Int = 0, folder: Int? = null, releaseType: String? = null) =
        Query(
            "getAlbumList2",
            listOf(
                "type" to type,
                "size" to size.toString(),
                "offset" to offset.toString(),
                "musicFolderId" to folder?.toString(),
                "releaseType" to releaseType,
            ),
        ) { it.albumList2?.album.orEmpty() }

    /** How many albums [albumList] has in all, which it does not say itself (`albumList2Index` extension). */
    fun albumTotal(folder: Int?, releaseType: String?) = Query(
        "getAlbumList2Index",
        listOf("musicFolderId" to folder?.toString(), "releaseType" to releaseType),
    ) { it.albumList2Index?.total ?: 0 }

    fun releaseTypes(folder: Int?) =
        Query("getReleaseTypes", listOf("musicFolderId" to folder?.toString())) { it.releaseTypes?.releaseType.orEmpty() }

    fun starred(folder: Int? = null) =
        Query("getStarred2", listOf("musicFolderId" to folder?.toString())) { it.starred2 ?: Starred() }

    fun discovery(size: Int, offset: Int, seed: Long, folder: Int?) = Query(
        "getDiscovery",
        listOf(
            "size" to size.toString(),
            "offset" to offset.toString(),
            "seed" to seed.toString(),
            "musicFolderId" to folder?.toString(),
        ),
    ) { it.discovery ?: DiscoveryPage() }

    fun album(id: String) = Query("getAlbum", listOf("id" to id)) { it.album }

    fun artist(id: String) = Query("getArtist", listOf("id" to id)) { it.artist }

    fun artists(folder: Int?) = Query("getArtists", listOf("musicFolderId" to folder?.toString())) { b ->
        b.artists?.index.orEmpty().flatMap { it.artist }
    }

    fun groupings(folder: Int?) = Query("getGroupings", listOf("musicFolderId" to folder?.toString())) { b ->
        b.groupings?.index.orEmpty().flatMap { it.grouping }
    }

    fun grouping(id: String) = Query("getGrouping", listOf("id" to id)) { it.grouping }

    fun genres() = Query("getGenres", emptyList()) { it.genres?.genre.orEmpty() }

    fun songsByGenre(genre: String, count: Int, offset: Int) = Query(
        "getSongsByGenre",
        listOf("genre" to genre, "count" to count.toString(), "offset" to offset.toString()),
    ) { it.songsByGenre?.song.orEmpty() }

    fun search(query: String, artists: Int, albums: Int, songs: Int, genres: Int) = Query(
        "search3",
        listOf(
            "query" to query,
            "artistCount" to artists.toString(),
            "albumCount" to albums.toString(),
            "songCount" to songs.toString(),
            "genreCount" to genres.toString(),
        ),
    ) { it.searchResult3 ?: SearchResult() }

    fun playlists() = Query("getPlaylists", emptyList()) { it.playlists?.playlist.orEmpty() }

    fun playlist(id: String) = Query("getPlaylist", listOf("id" to id)) { it.playlist }

    fun radioStations() =
        Query("getInternetRadioStations", emptyList()) { it.internetRadioStations?.internetRadioStation.orEmpty() }

    // --- session -----------------------------------------------------------

    /** Returns the server's version; throws when it is unreachable or refuses us. */
    suspend fun ping(): String? = call("ping").serverVersion

    suspend fun user(): SubsonicUser = call("getUser").user ?: throw SubsonicException(0, "Empty answer")

    // --- annotations -------------------------------------------------------

    suspend fun setStarred(id: String, starred: Boolean) {
        call(if (starred) "star" else "unstar", "id" to id)
    }

    suspend fun scrobble(id: String, atMillis: Long) {
        call("scrobble", "id" to id, "submission" to "true", "time" to atMillis.toString())
    }

    // --- playlists ---------------------------------------------------------

    suspend fun createPlaylist(name: String, songIds: List<String> = emptyList()): Playlist? =
        call("createPlaylist", listOf("name" to name) + songIds.map { "songId" to it }).playlist

    suspend fun replacePlaylistTracks(id: String, songIds: List<String>) {
        call("createPlaylist", listOf("playlistId" to id) + songIds.map { "songId" to it })
    }

    suspend fun addToPlaylist(id: String, songIds: List<String>) {
        call("updatePlaylist", listOf("playlistId" to id) + songIds.map { "songIdToAdd" to it })
    }

    suspend fun updatePlaylist(id: String, name: String, comment: String, public: Boolean) {
        call("updatePlaylist", "playlistId" to id, "name" to name, "comment" to comment, "public" to public.toString())
    }

    suspend fun deletePlaylist(id: String) {
        call("deletePlaylist", "id" to id)
    }

    // --- radio -------------------------------------------------------------

    suspend fun createStation(name: String, streamUrl: String, homepage: String?) {
        call("createInternetRadioStation", "name" to name, "streamUrl" to streamUrl, "homepageUrl" to homepage)
    }

    suspend fun updateStation(id: String, name: String, streamUrl: String, homepage: String?) {
        call(
            "updateInternetRadioStation",
            "id" to id, "name" to name, "streamUrl" to streamUrl, "homepageUrl" to homepage,
        )
    }

    suspend fun deleteStation(id: String) {
        call("deleteInternetRadioStation", "id" to id)
    }

    // --- play queue (indexBasedQueue extension) ------------------------------

    /** The queue saved on the server, or null when nothing is saved. */
    suspend fun savedQueue(): SavedQueue? = call("getPlayQueueByIndex").playQueueByIndex

    /** An empty [ids] clears the saved queue. */
    suspend fun saveQueue(ids: List<String>, index: Int, positionMs: Long) {
        val params = ids.map { "id" to it } +
            if (ids.isEmpty()) emptyList() else listOf("currentIndex" to index.toString(), "position" to positionMs.toString())
        call("savePlayQueueByIndex", params)
    }

    // --- cover art ---------------------------------------------------------

    /**
     * Changes the cover of an entity through its `*CoverArt` extension.
     * @param extra parameters the endpoint demands besides the id (a station's name and URL).
     */
    suspend fun changeCover(endpoint: String, idParam: String, id: String, change: CoverChange, extra: Map<String, String> = emptyMap()) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart(idParam, id)
        extra.forEach { (k, v) -> body.addFormDataPart(k, v) }
        when (change) {
            is CoverChange.Clear -> body.addFormDataPart("coverClear", "true")
            is CoverChange.Generate -> {
                body.addFormDataPart("generateStyle", change.style)
                body.addFormDataPart("generateVariation", change.variation.toString())
            }
            is CoverChange.Upload -> body.addFormDataPart(
                "coverFile", "cover", change.file.bytes.toRequestBody(change.file.mimeType.toMediaType()),
            )
        }
        parse(send(Request.Builder().url(url(endpoint, emptyList())).post(body.build()).build()))
    }

    suspend fun coverCandidates(id: String, count: Int): List<CoverCandidate> =
        call("getGeneratedCoverCandidates", "id" to id, "count" to count.toString()).generatedCoverCandidates?.candidate.orEmpty()

    fun coverUrl(id: String, size: Int): String? = urlOrNull("getCoverArt", listOf("id" to id, "size" to size.toString()))

    fun coverPreviewUrl(id: String, candidate: CoverCandidate, size: Int): String? = urlOrNull(
        "getGeneratedCoverPreview",
        listOf("id" to id, "style" to candidate.style, "variation" to candidate.variation.toString(), "size" to size.toString()),
    )

    fun streamUrl(id: String): String? = urlOrNull("stream", listOf("id" to id))

    // --- transport ---------------------------------------------------------

    private suspend fun call(endpoint: String, vararg params: Pair<String, String?>): Body = call(endpoint, params.toList())

    private suspend fun call(endpoint: String, params: List<Pair<String, String?>>): Body =
        parse(send(Request.Builder().url(url(endpoint, params)).build()))

    private suspend fun send(request: Request): String = runInterruptible(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw BadResponseException(response.code)
            response.body.string()
        }
    }

    private fun parse(json: String): Body {
        val body = try {
            JSON.decodeFromString<Envelope>(json).body
        } catch (_: IllegalArgumentException) {
            throw BadResponseException(200)
        }
        if (body.status != "ok") {
            val error = body.error ?: SubsonicError(0, "Unknown error")
            throw SubsonicException(error.code, error.message)
        }
        return body
    }

    private fun url(endpoint: String, params: List<Pair<String, String?>>): HttpUrl =
        build(endpoint, params) ?: throw IOException("No server configured")

    private fun urlOrNull(endpoint: String, params: List<Pair<String, String?>>): String? = build(endpoint, params)?.toString()

    private fun build(endpoint: String, params: List<Pair<String, String?>>): HttpUrl? {
        val base = baseUrl()?.toHttpUrlOrNull() ?: return null
        return base.newBuilder()
            .addPathSegment("rest").addPathSegment(endpoint)
            .addQueryParameter("v", API_VERSION)
            .addQueryParameter("c", clientName)
            .addQueryParameter("f", "json")
            .apply { params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) } }
            .build()
    }

    companion object {
        const val API_VERSION = "1.16.1"
        private val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

        /**
         * The error in a Subsonic answer, or null when [json] is a success or no Subsonic answer.
         * For callers that see raw responses, such as an interceptor that watches for expired keys.
         */
        fun errorIn(json: String): SubsonicError? =
            runCatching { JSON.decodeFromString<Envelope>(json).body }.getOrNull()?.takeIf { it.status == "failed" }?.error

        /** The `type` a server names itself by ("Aether"), or null when [json] is no Subsonic answer. */
        fun serverTypeIn(json: String): String? =
            runCatching { JSON.decodeFromString<Envelope>(json).body.type }.getOrNull()
    }
}
