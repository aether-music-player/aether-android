package io.github.aethermusic.android.data

import io.github.aethermusic.android.core.OfflineException
import io.github.aethermusic.android.testing.AppTest
import io.github.aethermusic.android.testing.FakeServer
import io.github.aethermusic.android.testing.song
import io.github.aethermusic.opensubsonic.CoverChange
import io.github.aethermusic.opensubsonic.CoverUpload
import io.github.aethermusic.opensubsonic.SubsonicException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class CatalogTest : AppTest() {
    private val catalog get() = parts.catalog
    private val changes = mutableListOf<Change>()

    @Before
    fun open() {
        signIn()
        parts.scope.launch { catalog.changes.collect { changes += it } }
    }

    private fun pages() = run { catalog.load(parts.client.playlists()).toList() }

    @Test
    fun `a page shows the old answer first and keeps it when the server is gone`() {
        server.answerRest("getPlaylists", """"playlists":{"playlist":[{"id":"pl-1","name":"One"}]}""")
        assertEquals(listOf(null, "One"), pages().map { it.data?.single()?.name })
        server.answerRest("getPlaylists", """"playlists":{"playlist":[{"id":"pl-1","name":"Two"}]}""")
        assertEquals(listOf("One", "Two"), pages().map { it.data?.single()?.name })
        loseServer()
        assertEquals(listOf(Loaded(run { parts.client.playlists().remembered() })), pages())
        assertEquals("Two", run { catalog.get(parts.client.playlists()) }.single().name)
        refused<IOException> { catalog.get(parts.client.genres()) }
        assertEquals("You are offline", run { catalog.load(parts.client.genres()).toList() }.last().error)
    }

    @Test
    fun `hearts and plays made offline arrive in order once the server is back`() {
        loseServer()
        catalog.setStarred("tr-1", true)
        run { catalog.played(song("tr-2"), 1234) }
        catalog.setStarred("tr-1", false)
        until("the taps") { catalog.stars.value["tr-1"] == false && changes.size == 2 }
        assertTrue(server.sent("/rest/star").isEmpty())
        findServer()
        until("the last one") { server.sent("/rest/unstar").isNotEmpty() }
        val sent = server.requests.map { it.url.encodedPath }.filter { it in setOf("/rest/star", "/rest/unstar", "/rest/scrobble") }
        assertEquals(listOf("/rest/star", "/rest/scrobble", "/rest/unstar"), sent)
        assertEquals("1234", server.sent("/rest/scrobble").single().url.queryParameter("time"))
    }

    @Test
    fun `a refused heart falls back and is not sent again`() {
        server.refuseRest("star", 70)
        catalog.setStarred("tr-1", true)
        assertEquals(true, catalog.stars.value["tr-1"])
        until("the refusal") { "tr-1" !in catalog.stars.value }
        run { catalog.flushPending() }
        assertEquals(1, server.sent("/rest/star").size)
    }

    @Test
    fun `playlist changes reach the server and the open pages`() {
        server.answerRest("createPlaylist", """"playlist":{"id":"pl-9","name":"New"}""")
        val radio = song("radio").copy(streamUrl = "http://radio.example")
        assertEquals("pl-9", run { catalog.createPlaylist("New", listOf(song("tr-1"), radio)) }!!.id)
        assertEquals("radio has no place in a playlist", listOf("tr-1"), server.sent("/rest/createPlaylist").last().url.queryParameterValues("songId"))
        run { catalog.addToPlaylist("pl-9", listOf(song("tr-2"))) }
        run { catalog.savePlaylist("pl-9", "Name", "Text", true, listOf("tr-2", "tr-1")) }
        assertEquals(listOf("tr-2", "tr-1"), server.sent("/rest/createPlaylist").last().url.queryParameterValues("songId"))
        assertEquals("a generated cover carries the name", 1, catalog.coverVersions.value["pl-9"])
        run { catalog.deletePlaylist("pl-9") }
        catalog.playedPlaylist("pl-9")
        until("the play") { server.sent("/rest/scrobble").isNotEmpty() }
        assertEquals(List(4) { Change.Playlists }, changes)
        run { catalog.forget() }
        assertTrue(catalog.coverVersions.value.isEmpty())
    }

    @Test
    fun `a new station gets the logo that was picked for it`() {
        var stations = """{"id":"ra-1","name":"Old","streamUrl":"http://s"}"""
        server.answer("/rest/getInternetRadioStations") { FakeServer.rest(""""status":"ok","internetRadioStations":{"internetRadioStation":[$stations]}""") }
        server.answer("/rest/createInternetRadioStation") {
            stations += """,{"id":"ra-2","name":"New","streamUrl":"http://s"}"""
            FakeServer.rest(""""status":"ok"""")
        }
        run { catalog.saveStation(null, "New", "http://s", null, CoverUpload(byteArrayOf(1), "image/png")) }
        assertTrue("the new one, although both share an address", server.sent("/rest/updateInternetRadioStation").single().body!!.utf8().contains("ra-2"))
        run { catalog.saveStation("ra-2", "Renamed", "http://s", "http://home") }
        assertNotNull(catalog.coverVersions.value["ra-2"])
        run { catalog.deleteStation("ra-2") }
        assertEquals("ra-2", server.sent("/rest/deleteInternetRadioStation").single().url.queryParameter("id"))
    }

    @Test
    fun `each kind of entity has its own cover endpoint`() {
        for (target in listOf(CoverTarget.album("al-1"), CoverTarget.artist("ar-1"), CoverTarget.genre("ge-1"), CoverTarget.playlist("pl-1"))) {
            run { catalog.changeCover(target, CoverChange.Clear) }
            val body = server.sent("/rest/${target.endpoint}").last().body!!.utf8()
            assertTrue(target.toString(), target.id in body && "\"${target.idParam}\"" in body)
        }
        assertEquals(List(4) { Change.Covers }, changes)
        assertNull(catalog.coverVersions.value["al-2"])
    }

    @Test
    fun `errors are put in words`() {
        assertEquals("You are offline", OfflineException().describe())
        assertEquals("no", SubsonicException(0, "no").describe())
        assertEquals("Could not reach the server", IOException("ECONNRESET").describe())
        assertEquals("Something went wrong", RuntimeException().describe())
    }
}
