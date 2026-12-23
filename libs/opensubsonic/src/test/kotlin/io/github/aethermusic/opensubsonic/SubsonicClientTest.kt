package io.github.aethermusic.opensubsonic

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SubsonicClientTest {
    private val server = MockWebServer()
    private val stored = mutableMapOf<String, String>()
    private val store = object : AnswerStore {
        override fun put(key: String, json: String) { stored[key] = json }
        override fun get(key: String) = stored[key]
    }
    private lateinit var client: SubsonicClient

    @Before fun start() {
        server.start()
        client = SubsonicClient(OkHttpClient(), "test", store) { server.url("/music").toString() }
    }

    @After fun stop() = server.close()

    private fun answer(body: String, status: Int = 200) =
        server.enqueue(MockResponse(code = status, body = """{"subsonic-response":$body}"""))

    @Test fun `reads an album and keeps the server's sub path`() = runTest {
        answer("""{"status":"ok","album":{"id":"al-1","name":"The Slip","year":0,"unknown":1,"song":[{"id":"tr-1","title":"One","size":12}]}}""")
        val album = client.album("al-1").fetch()
        assertEquals("The Slip", album.name)
        assertEquals(12L, album.song.single().size)
        val url = server.takeRequest().url
        assertEquals("/music/rest/getAlbum", url.encodedPath)
        assertEquals("al-1", url.queryParameter("id"))
        assertNull(url.queryParameter("apiKey"))
    }

    @Test fun `a failed answer becomes an exception with the server's code`() {
        answer("""{"status":"failed","error":{"code":70,"message":"not found"}}""")
        val e = assertThrows(SubsonicException::class.java) { kotlinx.coroutines.runBlocking { client.album("al-9").fetch() } }
        assertEquals(70, e.code)
        assertTrue("a refusal must not be remembered", stored.isEmpty())
    }

    @Test fun `html from a proxy is no subsonic answer`() {
        server.enqueue(MockResponse(code = 200, body = "<html>sign in</html>"))
        assertThrows(BadResponseException::class.java) { kotlinx.coroutines.runBlocking { client.ping() } }
    }

    @Test fun `remembers the last good answer per parameter set`() = runTest {
        answer("""{"status":"ok","albumList2":{"album":[{"id":"al-1","name":"A"}]}}""")
        client.albumList("newest", 10).fetch()
        assertEquals("A", client.albumList("newest", 10).remembered()!!.single().name)
        assertNull(client.albumList("newest", 20).remembered())
    }

    @Test fun `saving a queue sends every slot in order, clearing sends none`() = runTest {
        answer("""{"status":"ok"}""")
        client.saveQueue(listOf("tr-2", "tr-1", "tr-2"), 2, 1500)
        val url = server.takeRequest().url
        assertEquals(listOf("tr-2", "tr-1", "tr-2"), url.queryParameterValues("id"))
        assertEquals("2", url.queryParameter("currentIndex"))
        answer("""{"status":"ok"}""")
        client.saveQueue(emptyList(), 0, 0)
        assertNull(server.takeRequest().url.queryParameter("currentIndex"))
    }

    @Test fun `artists are flattened in index order`() = runTest {
        answer("""{"status":"ok","artists":{"index":[{"name":"A","artist":[{"id":"ar-1","name":"Abba"}]},{"name":"B","artist":[{"id":"ar-2","name":"Beck"}]}]}}""")
        assertEquals(listOf("Abba", "Beck"), client.artists(null).fetch().map { it.name })
    }

    /** Sends [call] and returns the address it asked for. */
    private suspend fun sent(content: String = "", call: suspend () -> Unit): okhttp3.HttpUrl {
        answer("""{"status":"ok"$content}""")
        call()
        return server.takeRequest().url
    }

    @Test fun `reads name their endpoint and leave out what is not asked for`() = runTest {
        suspend fun check(query: SubsonicClient.Query<*>, path: String, vararg params: Pair<String, String?>) {
            val url = sent { query.fetch() }
            assertEquals("/music/rest/$path", url.encodedPath)
            params.forEach { (name, value) -> assertEquals("$path $name", value, url.queryParameter(name)) }
        }
        check(client.musicFolders(), "getMusicFolders")
        check(client.albumTotal(3, "EP"), "getAlbumList2Index", "musicFolderId" to "3", "releaseType" to "EP")
        check(client.releaseTypes(null), "getReleaseTypes", "musicFolderId" to null)
        check(client.starred(), "getStarred2", "musicFolderId" to null)
        check(client.discovery(20, 40, 7, null), "getDiscovery", "size" to "20", "offset" to "40", "seed" to "7")
        check(client.artists(1), "getArtists", "musicFolderId" to "1")
        check(client.groupings(null), "getGroupings", "musicFolderId" to null)
        check(client.genres(), "getGenres")
        check(client.songsByGenre("R&B", 50, 0), "getSongsByGenre", "genre" to "R&B", "count" to "50")
        check(client.search("a b", 1, 2, 3, 4), "search3", "query" to "a b", "artistCount" to "1", "albumCount" to "2", "songCount" to "3", "genreCount" to "4")
        check(client.playlists(), "getPlaylists")
        check(client.radioStations(), "getInternetRadioStations")
    }

    @Test fun `one thing that is missing is an error, an empty list is not`() = runTest {
        assertTrue(client.run { answer("""{"status":"ok"}"""); genres().fetch() }.isEmpty())
        for (query in listOf(client.artist("1"), client.grouping("1"), client.playlist("1"))) {
            answer("""{"status":"ok"}""")
            assertTrue(runCatching { query.fetch() }.exceptionOrNull() is SubsonicException)
        }
    }

    @Test fun `changes send what they change`() = runTest {
        assertEquals("/music/rest/star", sent { client.setStarred("tr-1", true) }.encodedPath)
        assertEquals("/music/rest/unstar", sent { client.setStarred("tr-1", false) }.encodedPath)
        assertEquals("99", sent { client.scrobble("tr-1", 99) }.queryParameter("time"))
        assertEquals(listOf("a", "b"), sent { client.createPlaylist("New", listOf("a", "b")) }.queryParameterValues("songId"))
        assertEquals("pl-1", sent { client.replacePlaylistTracks("pl-1", listOf("a")) }.queryParameter("playlistId"))
        assertEquals(listOf("a"), sent { client.addToPlaylist("pl-1", listOf("a")) }.queryParameterValues("songIdToAdd"))
        assertEquals("true", sent { client.updatePlaylist("pl-1", "N", "", true) }.queryParameter("public"))
        assertEquals("/music/rest/deletePlaylist", sent { client.deletePlaylist("pl-1") }.encodedPath)
        assertNull(sent { client.createStation("Jazz", "http://s", null) }.queryParameter("homepageUrl"))
        assertEquals("http://h", sent { client.updateStation("ra-1", "Jazz", "http://s", "http://h") }.queryParameter("homepageUrl"))
        assertEquals("ra-1", sent { client.deleteStation("ra-1") }.queryParameter("id"))
    }

    @Test fun `reads the session, the saved queue and the cover candidates`() = runTest {
        answer("""{"status":"ok","serverVersion":"0.9"}""")
        assertEquals("0.9", client.ping())
        answer("""{"status":"ok","user":{"username":"ann","adminRole":true}}""")
        assertTrue(client.user().adminRole)
        answer("""{"status":"ok","playQueueByIndex":{"entry":[{"id":"a","title":"A"}],"currentIndex":0,"position":5}}""")
        assertEquals(5L, client.savedQueue()!!.position)
        answer("""{"status":"ok"}""")
        assertNull(client.savedQueue())
        answer("""{"status":"ok","generatedCoverCandidates":{"candidate":[{"style":"wave","variation":2}]}}""")
        assertEquals(listOf(CoverCandidate("wave", 2)), client.coverCandidates("al-1", 6))
    }

    @Test fun `a cover change is one form with exactly one instruction`() = runTest {
        suspend fun body(change: CoverChange): String {
            answer("""{"status":"ok"}""")
            client.changeCover("updateAlbum", "id", "al-1", change, mapOf("name" to "N"))
            return server.takeRequest().body!!.utf8()
        }
        assertTrue("coverClear" in body(CoverChange.Clear))
        assertTrue(body(CoverChange.Generate("wave", 2)).let { "wave" in it && "coverClear" !in it })
        assertTrue(body(CoverChange.Upload(CoverUpload(byteArrayOf(1), "image/png"))).let { "image/png" in it && "al-1" in it })
    }

    @Test fun `addresses for media hold no secret, and none exist without a server`() {
        assertTrue(client.streamUrl("tr-1")!!.startsWith(server.url("/music/rest/stream").toString()))
        assertTrue("size=256" in client.coverUrl("al-1", 256)!!)
        assertTrue("style=wave" in client.coverPreviewUrl("al-1", CoverCandidate("wave", 2), 256)!!)
        val nowhere = SubsonicClient(OkHttpClient(), "test") { null }
        assertNull(nowhere.streamUrl("tr-1"))
        assertThrows(java.io.IOException::class.java) { kotlinx.coroutines.runBlocking { nowhere.ping() } }
    }

    @Test fun `an interceptor can tell a refusal from anything else`() {
        assertEquals(44, SubsonicClient.errorIn("""{"subsonic-response":{"status":"failed","error":{"code":44}}}""")!!.code)
        assertNull(SubsonicClient.errorIn("""{"subsonic-response":{"status":"ok"}}"""))
        assertNull(SubsonicClient.errorIn("<html>"))
        assertEquals("aether", SubsonicClient.serverTypeIn("""{"subsonic-response":{"status":"failed","type":"aether"}}"""))
        assertNull(SubsonicClient.serverTypeIn("[]"))
    }
}
