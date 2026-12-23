package io.github.aethermusic.android.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

/** Raised instead of sending a request while the app knows the server is out of reach. */
class OfflineException : IOException("You are offline")

/**
 * Whether the server can be reached. The verdict comes from the requests themselves — a phone can
 * have a network and still not see a home server — and a probe with growing pauses finds out when
 * the server is back.
 */
class Connectivity(context: Context, private val settings: Settings, private val scope: CoroutineScope) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val unreachable = MutableStateFlow(false)
    private var probing: Job? = null

    /** Sends one cheap request past the offline guard. Set by the container. */
    var probe: suspend () -> Boolean = { false }

    /** The server stopped accepting us, which leaves the app where a lost network does. */
    val lockedOut = MutableStateFlow(false)

    val offline: StateFlow<Boolean> = combine(unreachable, settings.forceOffline.flow, lockedOut) { a, b, c -> a || b || c }
        .stateIn(scope, SharingStarted.Eagerly, settings.forceOffline.value)

    /** Emits each time the app can talk to the server again. */
    val reconnected: Flow<Unit> = offline.scan(false to false) { (_, was), now -> was to now }
        .filter { (was, now) -> was && !now }
        .map { }

    // Not offline.value: that lags a dispatch behind the states it is made of.
    val isOffline: Boolean get() = unreachable.value || settings.forceOffline.value || lockedOut.value

    init {
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = probeNow()
            override fun onLost(network: Network) = reportFailure()
        })
        if (manager.activeNetwork == null) reportFailure()
    }

    fun reportSuccess() {
        unreachable.value = false
    }

    fun reportFailure() {
        if (unreachable.compareAndSet(expect = false, update = true)) startProbing(immediately = false)
    }

    /** Checks at once: the network came back, or the user asked. */
    fun probeNow() {
        if (unreachable.value) startProbing(immediately = true)
    }

    @Synchronized
    private fun startProbing(immediately: Boolean) {
        probing?.cancel()
        probing = scope.launch {
            var attempt = 0
            if (!immediately) delay(PROBE_DELAYS_MS[attempt++])
            while (unreachable.value) {
                if (runCatching { probe() }.getOrDefault(false)) {
                    reportSuccess()
                    return@launch
                }
                delay(PROBE_DELAYS_MS[attempt.coerceAtMost(PROBE_DELAYS_MS.lastIndex)])
                attempt++
            }
        }
    }

    private companion object {
        val PROBE_DELAYS_MS = longArrayOf(2_000, 5_000, 10_000, 20_000, 30_000, 60_000)
    }
}
