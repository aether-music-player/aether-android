package io.github.aethermusic.android.testing

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.aethermusic.android.AetherApp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Proxy
import java.time.Duration

/**
 * Runs a test against the app's real parts, wired as on a phone, with a fake server on a real
 * socket. The test is the main thread, so nothing on it moves unless [until] or [pass] lets it.
 */
@RunWith(RobolectricTestRunner::class)
abstract class AppTest {
    protected val server = FakeServer()
    protected val app: AetherApp get() = ApplicationProvider.getApplicationContext()
    protected val parts get() = app.container

    @Before
    fun startParts() {
        // The app keeps its databases open for as long as it lives, and each test is one life: no word about that.
        val reporter = Class.forName("dalvik.system.CloseGuard\$Reporter")
        Class.forName("dalvik.system.CloseGuard").getMethod("setReporter", reporter)
            .invoke(null, Proxy.newProxyInstance(reporter.classLoader, arrayOf(reporter)) { _, _, _ -> null })
        FakeKeyStore.install()
        server.start()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun stopParts() {
        parts.player.exo.release()
        parts.scope.cancel()
        server.close()
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    /** Lets the main thread work until [condition] holds. */
    protected fun until(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting: $what")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
    }

    /** Moves the phone's clock, which runs what is due on the main thread. */
    protected fun pass(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    /** Runs [block] in the app's scope and returns or throws what it does. */
    @OptIn(ExperimentalCoroutinesApi::class)
    protected fun <T> run(block: suspend () -> T): T {
        val job = parts.scope.async { block() }
        until("the call to finish") { job.isCompleted }
        job.getCompletionExceptionOrNull()?.let { throw it }
        return job.getCompleted()
    }

    protected inline fun <reified E : Throwable> refused(noinline block: suspend () -> Unit): E {
        try {
            run(block)
        } catch (e: Throwable) {
            if (e is E) return e
            throw e
        }
        throw AssertionError("Expected ${E::class.simpleName}")
    }

    /** Signs in and lets the requests finish that the app sends on its own after that. */
    protected fun signIn() {
        val before = server.requests.size
        run { parts.session.signIn(server.url, "ann", "secret") }
        until("the app to settle") {
            server.requests.size > before && parts.session.cookieClient.dispatcher.runningCallsCount() == 0
        }
    }

    /** The server stops answering and the app has noticed. */
    protected fun loseServer() {
        server.down = true
        parts.connectivity.reportFailure()
        until("offline") { parts.connectivity.offline.value }
    }

    protected fun findServer() {
        server.down = false
        parts.connectivity.probeNow()
        until("online") { !parts.connectivity.offline.value }
    }
}
