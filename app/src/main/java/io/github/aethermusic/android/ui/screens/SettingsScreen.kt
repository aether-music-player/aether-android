package io.github.aethermusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aethermusic.android.BuildConfig
import io.github.aethermusic.android.R
import io.github.aethermusic.android.core.Settings.Companion.GIB
import io.github.aethermusic.android.core.Settings.Companion.MIB
import io.github.aethermusic.android.core.ThemeMode
import io.github.aethermusic.android.data.ApiToken
import io.github.aethermusic.android.data.CreatedToken
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.android.offline.Keep
import io.github.aethermusic.android.session.SessionKind
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.ago
import io.github.aethermusic.android.ui.apiQuery
import io.github.aethermusic.android.ui.bytes
import io.github.aethermusic.android.ui.components.ActionDialog
import io.github.aethermusic.android.ui.components.Busy
import io.github.aethermusic.android.ui.components.Choice
import io.github.aethermusic.android.ui.components.ConfirmDialog
import io.github.aethermusic.android.ui.components.Failure
import io.github.aethermusic.android.ui.components.Field
import io.github.aethermusic.android.ui.components.HScroll
import io.github.aethermusic.android.ui.components.Heading
import io.github.aethermusic.android.ui.components.Page
import io.github.aethermusic.android.ui.components.PrimaryButton
import io.github.aethermusic.android.ui.components.QuietButton
import io.github.aethermusic.android.ui.components.Segments
import io.github.aethermusic.android.ui.components.SwitchRow
import io.github.aethermusic.android.ui.components.SymButton
import io.github.aethermusic.android.ui.count
import io.github.aethermusic.android.ui.joined
import io.github.aethermusic.android.ui.theme.Aether
import kotlinx.coroutines.launch
import java.io.IOException

private enum class Tab(val label: String, val icon: Int) {
    General("General", R.drawable.ms_person), Offline("Offline", R.drawable.ms_offline_pin),
    Account("Account", R.drawable.ms_lock), Apps("Connected apps", R.drawable.ms_mobile),
}

private val CAPACITIES = listOf(512 * MIB, GIB, 2 * GIB, 4 * GIB, 8 * GIB, 16 * GIB, 32 * GIB)

@Composable
fun SettingsScreen(opening: String?) {
    val session = LocalApp.current.session.state.collectAsStateWithLifecycle().value.session
    // A pasted key opens the music only; there is no account to manage behind it.
    val tabs = Tab.entries.filter { it == Tab.General || it == Tab.Offline || session?.kind == SessionKind.Password }
    var tab by rememberSaveable { mutableStateOf(if (opening == "offline") Tab.Offline else Tab.General) }
    Page("User settings", actions = { HScroll { Segments(tabs.map { Choice(it, it.label, it.icon) }, tab, { tab = it }) } }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
            when (tab) {
                Tab.General -> General()
                Tab.Offline -> Offline()
                Tab.Account -> Account()
                Tab.Apps -> ConnectedApps()
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, color = Aether.colors.textDim, fontSize = 14.sp)

@Composable
private fun ColumnScope.General() {
    val app = LocalApp.current
    val session = app.session.state.collectAsStateWithLifecycle().value.session
    val theme by app.settings.theme.flow.collectAsStateWithLifecycle()
    val hidden by app.settings.hiddenThemes.flow.collectAsStateWithLifecycle()
    Heading("General")
    Hint(joined(session?.login?.let { "Signed in as $it" }, session?.server))
    Heading("Theme", Modifier.padding(top = 12.dp), 16.sp)
    Hint("Auto follows your system light/dark preference.")
    HScroll { Segments(ThemeMode.entries.filter { !it.hidden || hidden }.map { Choice(it, it.label) }, theme, { app.settings.theme.value = it }) }
}

@Composable
private fun ColumnScope.Offline() {
    val app = LocalApp.current
    val s = app.settings
    val scope = rememberCoroutineScope()
    val enabled by s.offlineEnabled.flow.collectAsStateWithLifecycle()
    val capacity by s.offlineCapacity.flow.collectAsStateWithLifecycle()
    val keep by s.offlineKeep.flow.collectAsStateWithLifecycle()
    val wifi by s.offlineWifiOnly.flow.collectAsStateWithLifecycle()
    val history by s.offlineServerHistory.flow.collectAsStateWithLifecycle()
    val forced by s.forceOffline.flow.collectAsStateWithLifecycle()
    val contents by app.offline.contents.collectAsStateWithLifecycle()
    val progress by app.offlineSync.progress.collectAsStateWithLifecycle()
    var clearing by remember { mutableStateOf(false) }
    fun resync() {
        app.offlineSync.schedulePeriodic()
        app.offlineSync.scheduleNow(restart = true)
    }

    Heading("Offline")
    Hint("Aether keeps the songs you play most, and the ones you played last, on this phone. They play without a connection.")
    SwitchRow("Keep songs on this phone", null, enabled) {
        s.offlineEnabled.value = it
        if (it) resync() else app.offlineSync.cancel()
    }
    Heading("Storage", size = 16.sp)
    Hint("${count(contents.complete.size, "song").ifEmpty { "No songs" }}, ${bytes(contents.bytes)} of ${bytes(capacity)}" + (progress?.let { (done, all) -> " — fetching $done of $all" } ?: ""))
    HScroll { Segments(CAPACITIES.map { Choice(it, bytes(it)) }, capacity, { s.offlineCapacity.value = it; resync() }) }
    if (contents.short) Hint("This phone is low on free space, so Aether keeps fewer songs than this limit allows.")
    Heading("What to keep", Modifier.padding(top = 12.dp), 16.sp)
    HScroll { Segments(Keep.entries.map { Choice(it, it.label) }, keep, { s.offlineKeep.value = it; resync() }) }
    SwitchRow("Include plays from other devices", "Fills free space with the albums you play elsewhere", history, enabled) { s.offlineServerHistory.value = it; resync() }
    SwitchRow("Download on Wi-Fi only", "Songs you play are kept on any connection", wifi, enabled) { s.offlineWifiOnly.value = it; resync() }
    SwitchRow("Offline mode", "Use only what is on this phone", forced) { s.forceOffline.value = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietButton("Sync now", R.drawable.ms_refresh, enabled = enabled && !forced && progress == null) {
            // Asked for by hand, so it does not wait for Wi-Fi.
            app.scope.launch { app.offlineSync.run() }
        }
        QuietButton("Remove all", R.drawable.ms_delete, enabled = contents.bytes > 0, danger = true) { clearing = true }
    }
    if (clearing) ConfirmDialog("Remove all offline songs?", "They stay on the server. Aether stops keeping songs on this phone until you switch it on again.", "Remove", { clearing = false }) {
        // Off as well, or the next sync would fetch them all again.
        s.offlineEnabled.value = false
        app.offlineSync.cancel()
        app.offline.clear()
    }
}

@Composable
private fun ColumnScope.Account() {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val c = Aether.colors
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Heading("Change password")
    Hint("You are signed out on this phone afterwards, and sign in again with the new password.")
    Field(current, { current = it }, "Current password", password = true)
    Field(new, { new = it }, "New password", password = true)
    Field(again, { again = it }, "New password again", password = true, ime = ImeAction.Done)
    val mismatch = again.isNotEmpty() && again != new
    (error ?: "The new passwords do not match".takeIf { mismatch })?.let { Text(it, color = c.danger, fontSize = 14.sp) }
    PrimaryButton("Change password", enabled = !busy && current.isNotEmpty() && new.isNotEmpty() && new == again) {
        busy = true
        error = null
        scope.launch {
            try {
                app.api.changePassword(current, new)
                app.messages.show("Password changed")
                app.session.markExpired()
            } catch (e: IOException) {
                error = e.describe()
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun ColumnScope.ConnectedApps() {
    val app = LocalApp.current
    val c = Aether.colors
    var version by remember { mutableIntStateOf(0) }
    val tokens = apiQuery("tokens") { api.tokens() }
    LaunchedEffect(version) { if (version > 0) tokens.reload() }
    var creating by remember { mutableStateOf(false) }
    var created by remember { mutableStateOf<CreatedToken?>(null) }
    var revoking by remember { mutableStateOf<ApiToken?>(null) }
    Heading("Connected apps")
    Hint("Keys that let other music apps reach your library, and the devices signed in to your account.")
    PrimaryButton("New key", icon = R.drawable.ms_add) { creating = true }
    val list = tokens.data
    when {
        list == null && tokens.state.error != null -> Failure(tokens.state.error, tokens.reload)
        list == null -> Busy()
        else -> list.forEach { t ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.name, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Hint(joined(if (t.kind == "session") "Device" else if (t.type == "usertoken") "User and password" else "API key", ago(t.lastUsedAt).let { if (it.isEmpty()) "never used" else "used $it" }))
                }
                SymButton(R.drawable.ms_delete, "Revoke ${t.name}", { revoking = t }, tint = c.danger)
            }
        }
    }
    if (creating) {
        var name by remember { mutableStateOf("") }
        var type by remember { mutableStateOf("apikey") }
        ActionDialog("New key", "Create", { creating = false }, enabled = name.isNotBlank(), action = { created = app.api.createToken(name.trim(), type); version++ }) {
            Field(name, { name = it }, "Name", placeholder = "Kitchen tablet")
            Segments(listOf(Choice("apikey", "API key"), Choice("usertoken", "User and password")), type, { type = it })
            Hint("Choose “User and password” for apps that ask for a login.")
        }
    }
    created?.let { t ->
        AlertDialog(
            { created = null }, confirmButton = { TextButton({ created = null }) { Text("Done") } }, containerColor = c.surface,
            title = { Text("Copy this now", fontSize = 19.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("It is shown only once.", color = c.textDim)
                    SelectionContainer {
                        Text(
                            if (t.password != null) "User: ${t.username}\nPassword: ${t.password}" else t.token,
                            Modifier.fillMaxWidth().background(c.subtle).padding(12.dp), color = c.text, fontFamily = FontFamily.Monospace, fontSize = 14.sp,
                        )
                    }
                }
            },
        )
    }
    revoking?.let { t ->
        ConfirmDialog("Revoke ${t.name}?", "Whatever uses it is signed out.", "Revoke", { revoking = null }) { app.api.revokeToken(t.tokenId); version++ }
    }
}

@Composable
fun AboutScreen() {
    val app = LocalApp.current
    val c = Aether.colors
    val log by app.player.log.collectAsStateWithLifecycle()
    val session = app.session.state.collectAsStateWithLifecycle().value.session
    var server by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { server = runCatching { app.client.ping() }.getOrNull() }
    Page("About") {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Heading("Build")
            Fact("App", BuildConfig.VERSION_NAME)
            Fact("Server", session?.server.orEmpty())
            Fact("Version", server ?: "unknown")
            Heading("Playback log", Modifier.padding(top = 16.dp))
            Hint("What the player did since the app started. Useful when a song does not play.")
            SelectionContainer { Text(log.joinToString("\n").ifEmpty { "Nothing yet" }, color = c.text, fontSize = 13.sp, fontFamily = FontFamily.Monospace) }
            Heading("Credits", Modifier.padding(top = 16.dp))
            Hint("Source: github.com/aether-music-player")
            Hint("Icons: Material Symbols by Google, Apache License 2.0")
            Hint("Typeface: Inter by The Inter Project Authors, SIL Open Font License 1.1")
        }
    }
}

@Composable
private fun Fact(name: String, value: String) = Row {
    Text(name, Modifier.widthIn(min = 100.dp), color = Aether.colors.textDim, fontSize = 15.sp)
    Text(value, color = Aether.colors.text, fontSize = 15.sp)
}
