package io.github.aethermusic.android.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.aethermusic.android.offline.Keep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class ThemeMode(val label: String, val hidden: Boolean = false) {
    Auto("Auto"), Light("Light"), Dark("Dark"), Winamp("Winamp", true), Crt("CRT", true)
}

/** One preference, readable at once and observable. */
class Setting<T>(initial: T, private val save: (T) -> Unit) {
    private val state = MutableStateFlow(initial)
    val flow: StateFlow<T> = state.asStateFlow()
    var value: T
        get() = state.value
        set(v) {
            state.value = v
            save(v)
        }
}

/** What the user chose on this phone. Nothing in here is secret; see SecretBox for what is. */
class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun bool(key: String, default: Boolean) =
        Setting(prefs.getBoolean(key, default)) { prefs.edit { putBoolean(key, it) } }

    private fun long(key: String, default: Long) =
        Setting(prefs.getLong(key, default)) { prefs.edit { putLong(key, it) } }

    private inline fun <reified E : Enum<E>> enum(key: String, default: E): Setting<E> =
        Setting(enumValues<E>().find { it.name == prefs.getString(key, null) } ?: default) {
            prefs.edit { putString(key, it.name) }
        }

    val theme = enum("theme", ThemeMode.Auto)
    val hiddenThemes = bool("hiddenThemes", false)

    /** The user asked for offline mode, whatever the network says. */
    val forceOffline = bool("forceOffline", false)

    val offlineEnabled = bool("offlineEnabled", true)
    val offlineCapacity = long("offlineCapacity", 2L * GIB)
    val offlineKeep = enum("offlineKeep", Keep.Both)
    val offlineWifiOnly = bool("offlineWifiOnly", true)
    val offlineServerHistory = bool("offlineServerHistory", true)

    /** The shuffle of the discovery feed last loaded, so that offline mode finds the same feed again. */
    val discoverySeed = long("discoverySeed", 0)

    private val layouts = mutableMapOf<String, Setting<Boolean>>()

    /** Whether a view is shown as a list; the grid is the default, as in the web UI. */
    fun listLayout(view: String): Setting<Boolean> = layouts.getOrPut(view) { bool("list.$view", false) }

    /** Identifies this installation to the server: one session per device, not per user. */
    val deviceId: String = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also { id ->
        prefs.edit { putString("deviceId", id) }
    }

    companion object {
        const val MIB = 1024L * 1024
        const val GIB = 1024L * MIB
    }
}
