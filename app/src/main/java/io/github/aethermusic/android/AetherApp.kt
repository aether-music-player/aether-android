package io.github.aethermusic.android

import android.app.Application
import androidx.room.Room
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import io.github.aethermusic.android.core.Connectivity
import io.github.aethermusic.android.core.Messages
import io.github.aethermusic.android.core.Settings
import io.github.aethermusic.android.data.AetherDatabase
import io.github.aethermusic.android.data.AnswerFiles
import io.github.aethermusic.android.data.Catalog
import io.github.aethermusic.android.data.Covers
import io.github.aethermusic.android.data.ManagementApi
import io.github.aethermusic.android.offline.OfflineStore
import io.github.aethermusic.android.offline.OfflineSync
import io.github.aethermusic.android.player.PlayerConnection
import io.github.aethermusic.android.session.Probe
import io.github.aethermusic.android.session.SecretBox
import io.github.aethermusic.android.session.SessionManager
import io.github.aethermusic.opensubsonic.SubsonicClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AetherApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: Container
        private set

    override fun onCreate() {
        super.onCreate()
        container = Container(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = container.covers.loader
}

/** Builds the app's parts and hands them to each other. */
class Container(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = Settings(app)
    val messages = Messages()
    val connectivity = Connectivity(app, settings, scope)

    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    val session = SessionManager(SecretBox(app), settings, connectivity, http)
    private val restHttp = http.newBuilder().addInterceptor(session.restInterceptor).build()

    private val database = Room.databaseBuilder(app, AetherDatabase::class.java, "aether.db").build()
    private val answers = AnswerFiles(File(app.filesDir, "answers"), 32L * 1024 * 1024)

    val client = SubsonicClient(restHttp, SessionManager.CLIENT, answers) { session.session?.server }
    val api = ManagementApi(session, connectivity)
    val catalog = Catalog(client, database.pending(), connectivity, scope)
    val covers: Covers = Covers(app, restHttp, http, client) { catalog.coverVersions.value }
    val tracks = database.tracks()
    val offline = OfflineStore(app, settings, scope, restHttp, http, client::streamUrl)
    val offlineSync = OfflineSync(
        app, settings, offline, tracks, catalog, connectivity,
        fetchCover = { song -> song.coverArt?.let { covers.keep(it) } }, scope,
    )
    val player = PlayerConnection(app, offline, catalog, tracks, offlineSync, connectivity, messages, scope)

    init {
        val probeClient = SubsonicClient(
            restHttp.newBuilder().apply {
                // First in line, so the offline guard behind it sees the mark.
                interceptors().add(0) { it.proceed(it.request().newBuilder().tag(Probe::class.java, Probe).build()) }
            }.build(),
            SessionManager.CLIENT,
        ) { session.session?.server }
        connectivity.probe = { probeClient.ping(); true }
        session.purge = ::purge
        scope.launch {
            session.state.map { it.takeIf { s -> !s.expired }?.session }.filterNotNull()
                .distinctUntilChangedBy { it.server to it.login }
                .collect {
                    launch { player.adoptServerQueue() }
                    launch { session.refreshIdentity() }
                    offlineSync.schedulePeriodic()
                    offlineSync.scheduleNow()
                }
        }
    }

    /** Leaves nothing of the account that was signed in. */
    private suspend fun purge() {
        offlineSync.cancel()
        withContext(Dispatchers.Main) { player.forget() }
        catalog.forget()
        tracks.clear()
        offline.clear()
        withContext(Dispatchers.IO) {
            answers.clear()
            covers.clear()
        }
    }
}
