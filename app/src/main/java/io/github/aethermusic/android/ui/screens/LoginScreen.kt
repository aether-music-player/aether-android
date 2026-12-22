package io.github.aethermusic.android.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aethermusic.android.R
import io.github.aethermusic.android.session.InvalidAddressException
import io.github.aethermusic.android.session.LoginException
import io.github.aethermusic.android.session.ProbeResult
import io.github.aethermusic.android.session.Session
import io.github.aethermusic.android.session.SessionKind
import io.github.aethermusic.android.ui.LocalApp
import io.github.aethermusic.android.ui.components.Field
import io.github.aethermusic.android.ui.components.PrimaryButton
import io.github.aethermusic.android.ui.components.Wordmark
import io.github.aethermusic.android.ui.theme.Aether
import io.github.aethermusic.android.ui.theme.LoginColors
import kotlinx.coroutines.launch
import java.io.IOException

private enum class Step { Address, Password, Key }

private fun firstStep(known: Session?) = when (known?.kind) {
    null -> Step.Address
    SessionKind.ApiKey -> Step.Key
    else -> Step.Password
}

/** Why [block] did not get in, or null when it did. */
private suspend fun refusal(block: suspend () -> Unit): String? = try {
    block()
    null
} catch (e: LoginException) {
    e.message
} catch (e: InvalidAddressException) {
    e.message
} catch (_: IOException) {
    "Could not reach the server"
}

/** @param onCancel set when a session exists but expired: the music on the phone stays usable. */
@Composable
fun LoginScreen(onCancel: (() -> Unit)? = null) = LoginColors {
    val app = LocalApp.current
    val known = app.session.session
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf(firstStep(known)) }
    var address by rememberSaveable { mutableStateOf(known?.server.orEmpty()) }
    var server by rememberSaveable { mutableStateOf(known?.server.orEmpty()) }
    var keyOnly by rememberSaveable { mutableStateOf(known?.kind == SessionKind.ApiKey) }
    var username by rememberSaveable { mutableStateOf(known?.login.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun attempt(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                error = refusal(block)
            } finally {
                busy = false
            }
        }
    }

    fun connect() = attempt {
        val found = app.session.probe(address)
        server = found.server
        when (found) {
            is ProbeResult.OpenServer -> app.session.openWithoutLogin(found.server)
            is ProbeResult.NeedsPassword -> { keyOnly = false; step = Step.Password }
            is ProbeResult.NeedsKey -> { keyOnly = true; step = Step.Key }
        }
    }

    fun signIn() = attempt { app.session.signIn(server, username.trim(), password) }
    fun useKey() = attempt { app.session.signInWithKey(server, key) }

    val c = Aether.colors
    LoginCard {
        if (known != null) Text("Your session has expired — please sign in again.", color = c.text, fontSize = 14.sp)
        when (step) {
            Step.Address -> {
                Field(address, { address = it }, "Server address", placeholder = "http://aether.local:8075", keyboard = KeyboardType.Uri, ime = ImeAction.Go, onDone = ::connect)
                Submit(if (busy) "Connecting…" else "Connect", !busy && address.isNotBlank(), ::connect)
            }
            Step.Password -> {
                Field(username, { username = it }, "Username", keyboard = KeyboardType.Email)
                Field(password, { password = it }, "Password", password = true, ime = ImeAction.Done, onDone = ::signIn)
                SignInButton(busy, username.isNotBlank() && password.isNotEmpty(), ::signIn)
            }
            Step.Key -> {
                if (keyOnly) Text("This server signs users in on its own page. Create an API key there, under User settings → Connected apps, and paste it here.", color = c.textDim, fontSize = 14.sp)
                Field(key, { key = it }, "API key", password = true, ime = ImeAction.Done, onDone = ::useKey)
                SignInButton(busy, key.isNotBlank(), ::useKey)
            }
        }
        error?.let { Text(it, color = c.danger, fontSize = 14.sp) }
        if (step != Step.Address) OtherWays(step, keyOnly, server) { error = null; step = it }
        if (onCancel != null) TextLink("Stay offline", onCancel)
    }
}

@Composable
private fun OtherWays(step: Step, keyOnly: Boolean, server: String, go: (Step) -> Unit) {
    if (!keyOnly) {
        if (step == Step.Key) TextLink("Sign in with a password instead") { go(Step.Password) }
        else TextLink("Use an API key instead") { go(Step.Key) }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Server · ${server.substringAfter("://")}", Modifier.weight(1f), color = Aether.colors.textDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextLink("Change") { go(Step.Address) }
    }
}

@Composable
private fun LoginCard(content: @Composable ColumnScope.() -> Unit) {
    val c = Aether.colors
    Box(
        Modifier.fillMaxSize().background(Color(0xFF060B13))
            .background(Brush.radialGradient(listOf(Color(0xFF14566B).copy(alpha = 0.85f), Color.Transparent), center = Offset(0f, 1900f), radius = 1500f)),
        Alignment.Center,
    ) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.widthIn(max = 400.dp).fillMaxWidth().background(c.surface2, RoundedCornerShape(12.dp))
                    .border(1.dp, c.accent.copy(alpha = 0.25f), RoundedCornerShape(12.dp)).padding(horizontal = 28.dp, vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(painterResource(R.drawable.brand_mark), null, Modifier.size(42.dp))
                    Wordmark(26.sp, c.accent, Color(0xFFD81B60))
                }
                content()
            }
        }
    }
}

@Composable
private fun Submit(label: String, enabled: Boolean, onClick: () -> Unit) = PrimaryButton(label, enabled = enabled, modifier = Modifier.fillMaxWidth(), onClick = onClick)

@Composable
private fun SignInButton(busy: Boolean, filled: Boolean, onClick: () -> Unit) =
    Submit(if (busy) "Signing in…" else "Sign in", filled && !busy, onClick)

@Composable
private fun TextLink(text: String, onClick: () -> Unit) =
    Text(text, Modifier.clickable(onClick = onClick).padding(vertical = 8.dp), color = Aether.colors.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
