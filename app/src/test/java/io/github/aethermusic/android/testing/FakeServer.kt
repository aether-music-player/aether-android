package io.github.aethermusic.android.testing

import io.github.aethermusic.opensubsonic.Song
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** An Aether server with password login, reduced to what a test tells it to answer. */
class FakeServer {
    private val web = MockWebServer()
    private val answers = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    /** The server drops every connection, as it does when the phone leaves the house. */
    @Volatile var down = false
    @Volatile var role = "admin"
    @Volatile var signedIn = false
    @Volatile private var keys = 0

    /** The only key `/rest` accepts; empty while it asks for none. */
    @Volatile var validKey = ""

    val url: String get() = web.url("/").toString().trimEnd('/')

    fun start() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (down) return MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                requests += request
                val path = request.url.encodedPath
                if (path.startsWith("/rest/") && validKey.isNotEmpty() && request.url.queryParameter("apiKey") != validKey) {
                    return rest(""""status":"failed","type":"aether","error":{"code":44,"message":"Invalid API key"}""")
                }
                return answers[path]?.invoke(request) ?: standard(path)
            }
        }
        web.start()
    }

    fun close() = web.close()

    fun answer(path: String, code: Int = 200, body: String = "") {
        answers[path] = { json(body, code) }
    }

    fun answer(path: String, response: (RecordedRequest) -> MockResponse) {
        answers[path] = response
    }

    /** @param content the members of the answer besides its status */
    fun answerRest(endpoint: String, content: String) = answer("/rest/$endpoint") { rest(""""status":"ok",$content""") }

    fun refuseRest(endpoint: String, code: Int) =
        answer("/rest/$endpoint") { rest(""""status":"failed","error":{"code":$code,"message":"refused"}""") }

    fun sent(path: String): List<RecordedRequest> = requests.filter { it.url.encodedPath == path }

    private fun standard(path: String): MockResponse = when {
        path == "/api/v0/auth/login" -> {
            signedIn = true
            MockResponse.Builder().code(204).addHeader("Set-Cookie", "aether=1; Path=/; Max-Age=3600").build()
        }
        path == "/api/v0/auth/logout" -> json("").also { signedIn = false }
        path == "/api/v0/auth/token" -> if (signedIn) {
            validKey = "key-${++keys}"
            json("""{"token":"$validKey"}""")
        } else json("", 401)
        path == "/api/v0/me" -> json("""{"authMethod":"native"${if (signedIn) ""","user":{"login":"ann","role":"$role"}""" else ""}}""")
        path.startsWith("/rest/") -> rest(""""status":"ok","type":"aether"""")
        else -> json("", 404)
    }

    companion object {
        fun json(body: String, code: Int = 200): MockResponse =
            MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

        fun rest(content: String): MockResponse = json("""{"subsonic-response":{$content}}""")

        fun bytes(content: ByteArray, type: String): MockResponse =
            MockResponse.Builder().addHeader("Content-Type", type).body(Buffer().write(content)).build()

        /** Silence as a WAV file, which plays without any codec. */
        fun wav(seconds: Int): ByteArray {
            val rate = 8000
            val size = rate * 2 * seconds
            return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
                .putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(size).array()
        }
    }
}

fun song(id: String, size: Long = 1000) = Song(id, "Song $id", artist = "Band", album = "Record", size = size, duration = 40, coverArt = "co-$id")
