package io.github.aethermusic.android.core

import android.net.ConnectivityManager
import io.github.aethermusic.android.testing.AppTest
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class ConnectivityTest : AppTest() {
    private val connectivity get() = parts.connectivity

    @Test
    fun `probes with growing pauses until the server is back, and says so once`() {
        var probes = 0
        var back = false
        var reconnects = 0
        connectivity.probe = { probes++; back }
        parts.scope.launch { connectivity.reconnected.collect { reconnects++ } }
        connectivity.reportFailure()
        assertTrue(connectivity.isOffline)
        pass(1_900)
        assertEquals(0, probes)
        pass(200)
        assertEquals(1, probes)
        pass(4_000)
        assertEquals("the second pause is longer", 1, probes)
        back = true
        pass(1_500)
        assertFalse(connectivity.isOffline)
        assertEquals(1, reconnects)
        pass(120_000)
        assertEquals("nothing probes a server that answers", 2, probes)
    }

    @Test
    fun `a probe that throws counts as no answer`() {
        connectivity.probe = { error("broken") }
        connectivity.reportFailure()
        connectivity.probeNow()
        pass(100)
        assertTrue(connectivity.isOffline)
    }

    @Test
    fun `the network callback reports loss and return`() {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val callback = shadowOf(manager).networkCallbacks.first()
        val network = manager.activeNetwork!!
        connectivity.probe = { true }
        callback.onLost(network)
        assertTrue(connectivity.isOffline)
        callback.onAvailable(network)
        until("online") { !connectivity.isOffline }
    }

    @Test
    fun `offline mode by choice needs no failure`() {
        parts.settings.forceOffline.value = true
        assertTrue(connectivity.isOffline)
        connectivity.reportSuccess()
        assertTrue("the network cannot overrule the user", connectivity.isOffline)
        parts.settings.forceOffline.value = false
        assertFalse(connectivity.isOffline)
    }
}
