package io.github.aethermusic.opensubsonic

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ArtistRef(val id: String, val name: String)

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val albumCount: Int? = null,
    val songCount: Int? = null,
    val starred: String? = null,
    val coverArt: String? = null,
    val album: List<Album> = emptyList(),
)

@Serializable
data class Album(
    val id: String,
    val name: String,
    val artist: String? = null,
    val artistId: String? = null,
    val artists: List<ArtistRef> = emptyList(),
    val coverArt: String? = null,
    val songCount: Int? = null,
    val duration: Int? = null,
    val created: String? = null,
    val year: Int? = null,
    val genre: String? = null,
    val starred: String? = null,
    val releaseTypes: List<String> = emptyList(),
    val isCompilation: Boolean = false,
    val grouping: ArtistRef? = null,
    val song: List<Song> = emptyList(),
    /** `discovery` extension: the absolute position in the ranked feed. */
    val rank: Int? = null,
)

@Serializable
data class Song(
    val id: String,
    val title: String,
    val album: String? = null,
    val albumId: String? = null,
    val artist: String? = null,
    val artistId: String? = null,
    val coverArt: String? = null,
    val duration: Int? = null,
    val bitRate: Int? = null,
    val track: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val size: Long? = null,
    val contentType: String? = null,
    val suffix: String? = null,
    val starred: String? = null,
    /** Set for internet radio only: the station's own URL, played as is. */
    val streamUrl: String? = null,
)

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val comment: String? = null,
    val owner: String? = null,
    val public: Boolean = false,
    val songCount: Int = 0,
    val duration: Int = 0,
    val changed: String? = null,
    val coverArt: String? = null,
    val starred: String? = null,
    val played: String? = null,
    val entry: List<Song> = emptyList(),
    val rank: Int? = null,
)

@Serializable
data class Genre(
    val value: String,
    val songCount: Int = 0,
    val albumCount: Int = 0,
    val coverArt: String? = null,
)

@Serializable
data class Grouping(
    val id: String,
    val name: String,
    val albumCount: Int? = null,
    val songCount: Int? = null,
    val duration: Int? = null,
    val year: Int? = null,
    val coverArt: String? = null,
    val album: List<Album> = emptyList(),
)

@Serializable
data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val homepageUrl: String? = null,
    val coverArt: String? = null,
)

@Serializable
data class MusicFolder(
    val id: Int,
    val name: String,
    val views: List<String> = emptyList(),
    val defaultView: String? = null,
    val icon: String? = null,
)

@Serializable
data class CatalogView(val views: List<String> = emptyList(), val defaultView: String? = null)

@Serializable
data class MusicFolders(
    val catalog: CatalogView? = null,
    @SerialName("musicFolder") val folders: List<MusicFolder> = emptyList(),
)

@Serializable
data class ReleaseTypeCount(val name: String, val albumCount: Int = 0)

@Serializable
data class SearchResult(
    val artist: List<Artist> = emptyList(),
    val album: List<Album> = emptyList(),
    val song: List<Song> = emptyList(),
    val genre: List<Genre> = emptyList(),
)

@Serializable
data class Starred(
    val artist: List<Artist> = emptyList(),
    val album: List<Album> = emptyList(),
    val song: List<Song> = emptyList(),
    val playlist: List<Playlist> = emptyList(),
)

@Serializable
data class DiscoveryPage(
    val album: List<Album> = emptyList(),
    val playlist: List<Playlist> = emptyList(),
)

@Serializable
data class SavedQueue(
    val entry: List<Song> = emptyList(),
    val currentIndex: Int = -1,
    val position: Long = 0,
    val changedBy: String? = null,
    val changed: String? = null,
)

@Serializable
data class SubsonicUser(val username: String, val adminRole: Boolean = false)

@Serializable
data class CoverCandidate(val style: String, val variation: Int)

@Serializable
data class SubsonicError(val code: Int = 0, val message: String = "")

// --- wire containers -------------------------------------------------------

@Serializable
internal data class AlbumListBox(val album: List<Album> = emptyList())

@Serializable
internal data class AlbumIndexBox(val total: Int = 0)

@Serializable
internal data class ArtistIndexGroup(val name: String = "", val artist: List<Artist> = emptyList())

@Serializable
internal data class ArtistsBox(val index: List<ArtistIndexGroup> = emptyList())

@Serializable
internal data class GroupingIndexGroup(val name: String = "", val grouping: List<Grouping> = emptyList())

@Serializable
internal data class GroupingsBox(val index: List<GroupingIndexGroup> = emptyList())

@Serializable
internal data class GenresBox(val genre: List<Genre> = emptyList())

@Serializable
internal data class SongsBox(val song: List<Song> = emptyList())

@Serializable
internal data class PlaylistsBox(val playlist: List<Playlist> = emptyList())

@Serializable
internal data class StationsBox(val internetRadioStation: List<RadioStation> = emptyList())

@Serializable
internal data class ReleaseTypesBox(val releaseType: List<ReleaseTypeCount> = emptyList())

@Serializable
internal data class CandidatesBox(val candidate: List<CoverCandidate> = emptyList())

@Serializable
internal data class Envelope(@SerialName("subsonic-response") val body: Body = Body())

@Serializable
internal data class Body(
    val status: String = "failed",
    val type: String? = null,
    val serverVersion: String? = null,
    val error: SubsonicError? = null,
    val user: SubsonicUser? = null,
    val musicFolders: MusicFolders? = null,
    val albumList2: AlbumListBox? = null,
    val albumList2Index: AlbumIndexBox? = null,
    val releaseTypes: ReleaseTypesBox? = null,
    val starred2: Starred? = null,
    val discovery: DiscoveryPage? = null,
    val album: Album? = null,
    val artist: Artist? = null,
    val artists: ArtistsBox? = null,
    val groupings: GroupingsBox? = null,
    val grouping: Grouping? = null,
    val genres: GenresBox? = null,
    val songsByGenre: SongsBox? = null,
    val searchResult3: SearchResult? = null,
    val playlists: PlaylistsBox? = null,
    val playlist: Playlist? = null,
    val internetRadioStations: StationsBox? = null,
    val playQueueByIndex: SavedQueue? = null,
    val generatedCoverCandidates: CandidatesBox? = null,
)
