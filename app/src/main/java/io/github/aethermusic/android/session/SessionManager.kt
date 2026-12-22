package io.github.aethermusic.android.session

import android.os.Build
import io.github.aethermusic.android.core.Connectivity
import io.github.aethermusic.android.core.OfflineException
import io.github.aethermusic.android.core.Settings
import io.github.aethermusic.opensubsonic.SubsonicClient
import io.github.aethermusic.opensubsonic.SubsonicException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/** How the app got in, which decides what it can do. */
enum class SessionKind {
    /** The server asks for no login. */
    Open,

    /** Signed in with a password; a session cookie opens the management API. */
    Password,

    /** A pasted API key: music only. The way into a server behind a login portal. */
    ApiKey,
}

@Serializable
data class Session(
    val server: String,
    val kind: SessionKind,
    val login: String? = null,
    val admin: Boolean = false,
) {
    val managementApi: Boolean get() = kind != SessionKind.ApiKey
    val canSignOut: Boolean get() = kind != SessionKind.Open
}

data class SessionState(
    val session: Session? = null,
    /** The server no longer accepts us. The app stays usable with what is on the phone. */
    val expired: Boolean = false,
)

/** What answered at an address the user entered. */
sealed interface ProbeResult {
    val server: String

    data class OpenServer(override val server: String) : ProbeResult
    data class NeedsPassword(override val server: String) : ProbeResult
    data class NeedsKey(override val server: String) : ProbeResult
}

class LoginException(message: String) : Exception(message)

@Serializable
internal data class Me(val authMethod: String = "", val user: MeUser? = null)

@Serializable
internal data class MeUser(val login: String, val role: String = "user")

@Serializable
private data class LoginRequest(val username: String, val password: String, val sessionRenew: Boolean)

@Serializable
private data class MintRequest(val deviceId: String, val deviceName: String)

@Serializable
private data class MintResponse(val token: String)

/** Marks the request that checks whether the server is back; it alone may pass the offline guard. */
object Probe

/**
 * Owns who the user is and every credential. Requests elsewhere in the app are built without any:
 * [restInterceptor] adds the key to `/rest` calls and replaces it when the server lets it expire,
 * and the cookie jar serves `/api/v0`.
 */
class SessionManager(
    private val secrets: SecretBox,
    private val settings: Settings,
    private val connectivity: Connectivity,
    base: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(SessionState(secrets[SESSION]?.let { runCatching { json.decodeFromString<Session>(it) }.getOrNull() }))
    val state: StateFlow<SessionState> = _state
    val session: Session? get() = _state.value.session

    /** Called before a different account or server takes over, to drop everything that belonged to the old one. */
    var purge: suspend () -> Unit = {}

    @Volatile private var restKey: String? = secrets[REST_KEY]

    private val cookies = StoredCookies()

    /** For `/api/v0`: carries the session cookie. */
    val cookieClient: OkHttpClient = base.newBuilder().cookieJar(cookies).build()
    private val probeClient = cookieClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

    // --- signing in ----------------------------------------------------------

    suspend fun probe(address: String): ProbeResult = withContext(Dispatchers.IO) { probeAt(normalizeServerAddress(address)) }

    private fun probeAt(server: String): ProbeResult {
        val (status, location, body) = answer(server, "$server/api/v0/me")
        val me = body?.let { runCatching { json.decodeFromString<Me>(it) }.getOrNull() }?.takeIf { status == 200 && it.authMethod.isNotEmpty() }
        if (me != null) {
            return when (me.authMethod) {
                "none" -> ProbeResult.OpenServer(server)
                "native" -> ProbeResult.NeedsPassword(server)
                else -> ProbeResult.NeedsKey(server)
            }
        }
        if (status in 300..399) httpsUpgrade(server, location)?.let { return probeAt(it) }
        if (status >= 500) throw LoginException("The server answered with an error (HTTP $status)")
        // A login portal keeps /api/v0 to itself, but it has to let /rest through.
        val ping = answer(server, "$server/rest/ping?f=json&v=${SubsonicClient.API_VERSION}&c=$CLIENT").third
        if (ping != null && SubsonicClient.serverTypeIn(ping).equals("aether", ignoreCase = true)) return ProbeResult.NeedsKey(server)
        throw LoginException("There is no Aether server at $server")
    }

    private fun answer(server: String, url: String): Triple<Int, String?, String?> = try {
        probeClient.newCall(Request.Builder().url(url).build()).execute().use {
            Triple(it.code, it.header("Location"), it.peekBody(PEEK_ANSWER).string())
        }
    } catch (_: IOException) {
        throw LoginException("Could not reach $server")
    }

    suspend fun openWithoutLogin(server: String) = activate(Session(server, SessionKind.Open, admin = true), key = null)

    suspend fun signIn(server: String, username: String, password: String) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$server/api/v0/auth/login")
            .post(json.encodeToString(LoginRequest(username, password, sessionRenew = true)).toRequestBody(JSON_TYPE)).build()
        val code = try {
            cookieClient.newCall(request).execute().use { it.code }
        } catch (_: IOException) {
            throw LoginException("Could not reach the server")
        }
        when {
            code == 401 -> throw LoginException("Wrong username or password")
            code !in 200..299 -> throw LoginException("The server refused the login (HTTP $code)")
        }
        val me = me(server)?.user ?: throw LoginException("The server did not start a session")
        val key = mint(server) ?: throw LoginException("The server did not issue a key for this device")
        activate(Session(server, SessionKind.Password, me.login, me.role == "admin"), key)
    }

    suspend fun signInWithKey(server: String, apiKey: String) = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        val http = cookieClient.newBuilder().cookieJar(CookieJar.NO_COOKIES)
            .addInterceptor { it.proceed(it.request().withKey(key)) }.build()
        val user = try {
            SubsonicClient(http, CLIENT) { server }.user()
        } catch (e: SubsonicException) {
            throw LoginException(if (e.code == 40 || e.code == 44) "The server does not accept this API key" else e.message ?: "Refused")
        } catch (_: IOException) {
            throw LoginException("Could not reach the server")
        }
        activate(Session(server, SessionKind.ApiKey, user.username, user.adminRole), key)
    }

    /** Not cancellable, like [signOut]: the screen that asks for it goes away halfway through. */
    private suspend fun activate(next: Session, key: String?) = withContext(NonCancellable) {
        val old = session
        if (old != null && (old.server != next.server || old.login != next.login)) purge()
        restKey = key
        secrets[REST_KEY] = key
        save(next)
        connectivity.reportSuccess()
    }

    private fun save(next: Session, expired: Boolean = false) {
        secrets[SESSION] = json.encodeToString(next)
        _state.value = SessionState(next, expired)
        connectivity.lockedOut.value = expired
    }

    /** Ends the session on purpose: what this account left on the phone goes too. */
    suspend fun signOut() = withContext(NonCancellable) {
        val old = session
        if (old?.kind == SessionKind.Password) {
            withContext(Dispatchers.IO) {
                runCatching {
                    cookieClient.newCall(Request.Builder().url("${old.server}/api/v0/auth/logout").post(ByteArray(0).toRequestBody()).build())
                        .execute().close()
                }
            }
        }
        // Signed out first, so nothing below can be undone by a request still in flight.
        restKey = null
        secrets[REST_KEY] = null
        secrets[SESSION] = null
        cookies.clear()
        _state.value = SessionState()
        connectivity.lockedOut.value = false
        purge()
    }

    fun markExpired() {
        val s = session ?: return
        if (s.kind == SessionKind.Open) return
        _state.value = SessionState(s, expired = true)
        connectivity.lockedOut.value = true
    }

    /** Asks the server who we are: a role can change, and the call keeps the session alive. */
    suspend fun refreshIdentity() = withContext(Dispatchers.IO) {
        val s = session ?: return@withContext
        if (s.kind != SessionKind.Password || connectivity.isOffline) return@withContext
        val me = runCatching { me(s.server) }.getOrNull() ?: return@withContext
        val user = me.user
        when {
            session != s -> Unit
            user == null -> markExpired()
            (user.role == "admin") != s.admin -> save(s.copy(admin = user.role == "admin"), _state.value.expired)
        }
    }

    private fun me(server: String): Me? =
        cookieClient.newCall(Request.Builder().url("$server/api/v0/me").build()).execute().use {
            if (it.isSuccessful) json.decodeFromString<Me>(it.body.string()) else null
        }

    // --- the /rest key -------------------------------------------------------

    /** Trades the session cookie for a key bound to this device; null when the session is over. */
    private fun mint(server: String): String? {
        val body = json.encodeToString(MintRequest(settings.deviceId, "Aether on ${Build.MODEL}")).toRequestBody(JSON_TYPE)
        return cookieClient.newCall(Request.Builder().url("$server/api/v0/auth/token").post(body).build()).execute().use {
            when {
                it.isSuccessful -> json.decodeFromString<MintResponse>(it.body.string()).token
                it.code == 401 || it.code == 403 -> null
                else -> throw IOException("Could not get a key (HTTP ${it.code})")
            }
        }
    }

    /** One mint at a time: a page of covers can find the key expired all at once. */
    @Synchronized
    private fun replaceKey(server: String, refused: String?): String? {
        if (restKey != refused) return restKey
        val key = mint(server) ?: return null
        if (session?.server != server) return null
        restKey = key
        secrets[REST_KEY] = key
        return key
    }

    val restInterceptor = Interceptor { chain ->
        val request = chain.request()
        val s = session ?: throw IOException("Not signed in")
        if (!request.url.toString().startsWith("${s.server}/rest/")) throw IOException("Not a request for this server")
        if (request.cacheControl.onlyIfCached) return@Interceptor chain.proceed(request.withKey(restKey.orEmpty()))
        if (connectivity.isOffline && request.tag(Probe::class.java) == null) {
            throw OfflineException()
        }
        try {
            val key = restKey ?: if (s.kind == SessionKind.Password) replaceKey(s.server, null) else null
            val response = chain.proceed(if (key != null) request.withKey(key) else request)
            if (response.networkResponse != null) connectivity.reportSuccess()
            if (s.kind == SessionKind.Open || !response.refusesKey()) return@Interceptor response
            val fresh = if (s.kind == SessionKind.Password) replaceKey(s.server, key) else null
            if (fresh == null) {
                if (session == s) markExpired()
                return@Interceptor response
            }
            response.close()
            chain.proceed(request.withKey(fresh))
        } catch (e: IOException) {
            // A cancelled call says nothing about the server.
            if (!chain.call().isCanceled() && e.message != "interrupted" && !Thread.currentThread().isInterrupted) connectivity.reportFailure()
            throw e
        }
    }

    private fun Response.refusesKey(): Boolean {
        if (body.contentType()?.subtype != "json") return false
        val start = peekBody(PEEK_ERROR).string()
        if (!start.contains("\"failed\"")) return false
        return SubsonicClient.errorIn(start)?.code.let { it == 40 || it == 44 }
    }

    /** Caches file the answer under the address without the key, which changes every two days. */
    private fun Request.withKey(key: String): Request =
        newBuilder().url(url.newBuilder().setQueryParameter("apiKey", key).build()).cacheUrlOverride(url).build()

    private inner class StoredCookies : CookieJar {
        private var jar: List<Cookie> = load()

        private fun load(): List<Cookie> {
            val url = session?.server?.toHttpUrl() ?: return emptyList()
            return secrets[COOKIES].orEmpty().lines().filter { it.isNotBlank() }.mapNotNull { Cookie.parse(url, it) }
        }

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val now = System.currentTimeMillis()
            jar = jar.filter { old -> cookies.none { it.name == old.name && it.domain == old.domain && it.path == old.path } } +
                cookies.filter { it.expiresAt > now }
            secrets[COOKIES] = jar.joinToString("\n")
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> = jar.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() }

        @Synchronized
        fun clear() {
            jar = emptyList()
            secrets[COOKIES] = null
        }
    }

    companion object {
        const val CLIENT = "aether-android"
        private const val SESSION = "session"
        private const val REST_KEY = "restKey"
        private const val COOKIES = "cookies"
        private const val PEEK_ANSWER = 64L * 1024
        private const val PEEK_ERROR = 4L * 1024
        private val JSON_TYPE = "application/json".toMediaType()
    }
}
