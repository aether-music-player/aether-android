package io.github.aethermusic.android.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerAddressTest {
    @Test
    fun `http is assumed and the path is kept`() {
        assertEquals("http://aether.local:8075", normalizeServerAddress(" aether.local:8075/ "))
        assertEquals("https://home.example/music", normalizeServerAddress("https://home.example/music/?x=1#y"))
        assertEquals("http://[fe80::1]:8075", normalizeServerAddress("[fe80::1]:8075"))
    }

    @Test
    fun `addresses the app must not use are refused`() {
        listOf("ftp://host", "http://user:secret@host", "").forEach {
            assertThrows(it, InvalidAddressException::class.java) { normalizeServerAddress(it) }
        }
    }

    @Test
    fun `only a move to https on the same host is followed`() {
        assertEquals("https://host/music", httpsUpgrade("http://host/music", "https://host/api/v0/me"))
        assertNull(httpsUpgrade("http://host", "https://login.example/"))
        assertNull(httpsUpgrade("https://host", "http://host/"))
        assertNull(httpsUpgrade("http://host", "/login"))
    }
}
