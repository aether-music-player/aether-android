package io.github.aethermusic.android.session

import io.github.aethermusic.android.core.OfflineException
import io.github.aethermusic.android.testing.AppTest
import io.github.aethermusic.android.testing.FakeKeyStore
import io.github.aethermusic.android.testing.FakeServer
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionManagerTest : AppTest() {
    private val session get() = parts.session

    /** The session as the next start of the app finds it. */
    private fun restarted() = SessionManager(SecretBox(app), parts.settings, parts.connectivity, OkHttpClient())

    // --- finding the server --------------------------------------------------

    @Test
    fun `the probe tells how a server lets people in`() {
        assertEquals(ProbeResult.NeedsPassword(server.url), run { session.probe(server.url) })
        server.answer("/api/v0/me", body = """{"authMethod":"none"}""")
        assertEquals(ProbeResult.OpenServer(server.url), run { session.probe(server.url) })
        server.answer("/api/v0/me", body = """{"authMethod":"proxy"}""")
        assertEquals(ProbeResult.NeedsKey(server.url), run { session.probe(server.url) })
    }

    @Test
    fun `behind a login portal the music API gives Aether away`() {
        server.answer("/api/v0/me") { MockResponse.Builder().code(302).addHeader("Location", "https://login.example/").build() }
        assertEquals(ProbeResult.NeedsKey(server.url), run { session.probe(server.url) })
    }

    @Test
    fun `an address without Aether is refused in words`() {
        server.answer("/api/v0/me", code = 404)
        server.answer("/rest/ping") { FakeServer.json("<html>", 404) }
        assertTrue(refused<LoginException> { session.probe(server.url) }.message!!.contains("no Aether server"))
        server.answer("/api/v0/me", code = 502)
        assertTrue(refused<LoginException> { session.probe(server.url) }.message!!.contains("502"))
        server.down = true
        assertTrue(refused<LoginException> { session.probe(server.url) }.message!!.contains("Could not reach"))
    }

    // --- signing in and out --------------------------------------------------

    @Test
    fun `a password session survives a restart with its key and cookie`() {
        signIn()
        assertEquals(Session(server.url, SessionKind.Password, "ann", admin = true), session.session)
        assertEquals("a key bound to this device", 1, server.sent("/api/v0/auth/token").size)
        assertTrue(server.sent("/api/v0/auth/token").single().body!!.utf8().contains(parts.settings.deviceId))
        val next = restarted()
        assertEquals(session.session, next.session)
        run { next.refreshIdentity() }
        assertNotNull(server.sent("/api/v0/me").last().headers["Cookie"])
    }

    @Test
    fun `a refused password leaves the app signed out`() {
        server.answer("/api/v0/auth/login", code = 401)
        assertEquals("Wrong username or password", refused<LoginException> { session.signIn(server.url, "ann", "no") }.message)
        server.answer("/api/v0/auth/login", code = 429)
        assertTrue(refused<LoginException> { session.signIn(server.url, "ann", "no") }.message!!.contains("429"))
        server.down = true
        assertEquals("Could not reach the server", refused<LoginException> { session.signIn(server.url, "ann", "no") }.message)
        assertNull(session.session)
    }

    @Test
    fun `an API key opens the music and nothing else`() {
        server.validKey = "pasted"
        server.answerRest("getUser", """"user":{"username":"bob","adminRole":false}""")
        run { session.signInWithKey(server.url, " pasted ") }
        assertEquals(Session(server.url, SessionKind.ApiKey, "bob"), session.session)
        assertFalse(session.session!!.managementApi)
        assertEquals("The server does not accept this API key", refused<LoginException> { session.signInWithKey(server.url, "other") }.message)
        server.down = true
        refused<LoginException> { session.signInWithKey(server.url, "pasted") }
    }

    @Test
    fun `a server without login needs no key`() {
        server.validKey = ""
        run { session.openWithoutLogin(server.url) }
        assertFalse(session.session!!.canSignOut)
        session.markExpired()
        assertFalse("there is nothing to expire", session.state.value.expired)
    }

    @Test
    fun `logging out ends the session on the server and purges the phone`() {
        signIn()
        var purged = 0
        session.purge = { purged++ }
        run { session.signOut() }
        assertEquals(1, server.sent("/api/v0/auth/logout").size)
        assertEquals(1, purged)
        assertNull(session.session)
        assertNull(restarted().session)
    }

    @Test
    fun `only another account or server purges at sign-in`() {
        signIn()
        var purged = 0
        session.purge = { purged++ }
        signIn()
        assertEquals("the same person again", 0, purged)
        run { session.openWithoutLogin(server.url) }
        assertEquals(1, purged)
    }

    @Test
    fun `a changed role is taken over and an ended session noticed`() {
        signIn()
        server.role = "user"
        run { session.refreshIdentity() }
        assertFalse(session.session!!.admin)
        server.signedIn = false
        run { session.refreshIdentity() }
        assertTrue(session.state.value.expired)
        assertTrue("locked out reads as offline", parts.connectivity.isOffline)
    }

    // --- the key on every request --------------------------------------------

    @Test
    fun `an expired key is replaced without the caller noticing`() {
        signIn()
        val old = server.validKey
        server.validKey = "rotated away"
        run { parts.client.ping() }
        assertTrue(server.validKey != old)
        assertEquals(server.validKey, server.sent("/rest/ping").last().url.queryParameter("apiKey"))
        assertFalse(session.state.value.expired)
    }

    @Test
    fun `when the cookie is over too, the session is expired but the account stays`() {
        signIn()
        server.validKey = "rotated away"
        server.signedIn = false
        runCatching { run { parts.client.ping() } }
        assertTrue(session.state.value.expired)
        assertEquals("ann", session.session!!.login)
    }

    @Test
    fun `offline nothing is sent except the probe`() {
        signIn()
        loseServer()
        server.down = false
        val before = server.sent("/rest/ping").size
        refused<OfflineException> { parts.client.ping() }
        assertEquals(before, server.sent("/rest/ping").size)
        findServer()
        assertEquals(before + 1, server.sent("/rest/ping").size)
    }

    @Test
    fun `a failed request puts the app offline`() {
        signIn()
        server.down = true
        runCatching { run { parts.client.ping() } }
        assertTrue(parts.connectivity.isOffline)
    }

    // --- secrets -------------------------------------------------------------

    @Test
    fun `secrets are unreadable on disk and gone with the keystore key`() {
        val box = SecretBox(app)
        box["name"] = "very secret"
        assertEquals("very secret", SecretBox(app)["name"])
        assertFalse(app.getSharedPreferences("secrets", 0).all.values.any { "very secret" in it.toString() })
        FakeKeyStore.forgetKeys()
        assertNull(box["name"])
        box["name"] = null
        assertFalse(app.getSharedPreferences("secrets", 0).contains("name"))
    }
}
