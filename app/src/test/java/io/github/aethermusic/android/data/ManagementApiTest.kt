package io.github.aethermusic.android.data

import io.github.aethermusic.android.core.OfflineException
import io.github.aethermusic.android.testing.AppTest
import io.github.aethermusic.android.testing.FakeServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ManagementApiTest : AppTest() {
    private val api get() = parts.api

    @Before
    fun open() = signIn()

    private fun answer(path: String, body: String) = server.answer("/api/v0/$path", body = body)
    private fun last(path: String) = server.sent("/api/v0/$path").last()

    @Test
    fun `password and keys`() {
        answer("auth/password", "")
        run { api.changePassword("old", "new") }
        assertEquals("""{"currentPassword":"old","newPassword":"new"}""", last("auth/password").body!!.utf8())
        answer("auth/tokens", """{"tokens":[{"tokenId":"t1","name":"Car","kind":"api"}]}""")
        assertEquals("Car", run { api.tokens() }.single().name)
        answer("auth/tokens", """{"token":"abc"}""")
        assertEquals("abc", run { api.createToken("Car", "apikey") }.token)
        answer("auth/tokens/t1", "")
        run { api.revokeToken("t1") }
        assertEquals("DELETE", last("auth/tokens/t1").method)
    }

    @Test
    fun `an entry from MusicBrainz only changes its note, one typed by hand everything`() {
        answer("wishlist/3", "")
        val item = WishlistItem(3, "album", mbid = "m", title = "Title", note = "soon")
        run { api.updateWishlist(item) }
        assertEquals("""{"note":"soon"}""", last("wishlist/3").body!!.utf8())
        run { api.updateWishlist(item.copy(mbid = "")) }
        assertEquals("""{"note":"soon","title":"Title","kind":"album"}""", last("wishlist/3").body!!.utf8())
        run { api.deleteWishlist(3) }
        assertEquals("DELETE", last("wishlist/3").method)
    }

    @Test
    fun `the wishlist knows where a found entry lives`() {
        answer("wishlist", """{"items":[{"id":1,"kind":"song","title":"S","in_library":true,"match_id":5,"match_album_id":7}]}""")
        val song = run { api.wishlist() }.single()
        assertEquals("album/al-7", song.libraryRoute)
        assertEquals("artist/ar-5", song.copy(kind = "artist").libraryRoute)
        assertEquals("album/al-5", song.copy(kind = "album").libraryRoute)
        assertNull(song.copy(inLibrary = false).libraryRoute)
        run { api.addToWishlist(listOf(song)) }
        assertFalse("only the snapshot is sent", "match_id" in last("wishlist").body!!.utf8())
        answer("wishlist/search", """{"results":[{"kind":"album","title":"Found"}]}""")
        assertEquals("Found", run { api.searchWishlist("album", "a & b") }.single().title)
        assertEquals("a & b", last("wishlist/search").url.queryParameter("q"))
    }

    @Test
    fun `searches for stations and artist pictures`() {
        answer("radiobrowser/search", """[{"name":"Jazz","streamUrl":"http://s"}]""")
        assertEquals("Jazz", run { api.searchStations("jazz") }.single().name)
        server.answer("/api/v0/radiobrowser/favicon") { FakeServer.bytes(byteArrayOf(1, 2), "image/x-icon") }
        val logo = run { api.stationLogo("http://logo") }
        assertEquals("image/x-icon" to 2, logo.mimeType to logo.bytes.size)
        answer("musicbrainz/search", """[{"mbid":"m","name":"Beck"}]""")
        assertEquals("Beck", run { api.searchArtists("beck") }.single().name)
        answer("artists/image-candidates", """[{"url":"http://a","thumbUrl":"http://b"}]""")
        assertEquals("http://b", run { api.artistPictures("m") }.single().thumbUrl)
        answer("artists/12/image-from-search", "")
        run { api.setArtistPicture("ar-12", "m", "http://a") }
        assertEquals("PUT", last("artists/12/image-from-search").method)
    }

    @Test
    fun `a refusal carries the server's words, and 401 ends the session`() {
        server.answer("/api/v0/wishlist", code = 400, body = """{"title":"Bad","detail":"No such thing"}""")
        assertEquals("No such thing", refused<ApiException> { api.wishlist() }.message)
        server.answer("/api/v0/wishlist", code = 500, body = "<html>")
        assertEquals("HTTP 500", refused<ApiException> { api.wishlist() }.message)
        server.answer("/api/v0/wishlist", code = 401)
        refused<ApiException> { api.wishlist() }
        assertTrue(parts.session.state.value.expired)
        refused<OfflineException> { api.wishlist() }
    }
}
