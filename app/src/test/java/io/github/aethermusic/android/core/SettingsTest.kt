package io.github.aethermusic.android.core

import io.github.aethermusic.android.offline.Keep
import io.github.aethermusic.android.testing.AppTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest : AppTest() {
    @Test
    fun `choices survive a restart`() {
        val first = Settings(app)
        assertEquals(2 * Settings.GIB, first.offlineCapacity.value)
        first.offlineKeep.value = Keep.Recent
        first.offlineCapacity.value = Settings.GIB
        first.listLayout("albums").value = true
        val second = Settings(app)
        assertEquals(Keep.Recent, second.offlineKeep.value)
        assertEquals(Settings.GIB, second.offlineCapacity.value)
        assertTrue(second.listLayout("albums").value)
        assertFalse(second.listLayout("artists").value)
        assertEquals("one installation stays one device", first.deviceId, second.deviceId)
    }

    @Test
    fun `a value no version knows reads as the default`() {
        app.getSharedPreferences("settings", 0).edit().putString("theme", "Plaid").commit()
        assertEquals(ThemeMode.Auto, Settings(app).theme.value)
    }

    @Test
    fun `a notice reaches the screen that listens`() {
        var seen: String? = null
        parts.scope.launch { seen = parts.messages.messages.first() }
        parts.messages.show("Saved")
        until("the notice") { seen != null }
        assertEquals("Saved", seen)
    }
}
