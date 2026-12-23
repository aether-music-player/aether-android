package io.github.aethermusic.android

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.aethermusic.android.player.PlaybackService
import io.github.aethermusic.android.ui.Root
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val openPlayer = Channel<Unit>(Channel.CONFLATED)
    private var controller: ListenableFuture<MediaController>? = null
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = (application as AetherApp).container
        if (savedInstanceState == null) handle(intent)
        setContent { Root(app, openPlayer.receiveAsFlow()) }
        // Asked when music first plays: that is when the notification starts to mean something.
        lifecycleScope.launch {
            app.player.state.first { it.playing }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // The screens drive the player directly. This connection only starts the service that keeps it playing.
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
            .also { it.addListener({}, ContextCompat.getMainExecutor(this)) }
        (application as AetherApp).container.connectivity.probeNow()
    }

    override fun onStop() {
        controller?.let(MediaController::releaseFuture)
        controller = null
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_NOW_PLAYING) openPlayer.trySend(Unit)
    }

    companion object {
        const val ACTION_NOW_PLAYING = "io.github.aethermusic.android.NOW_PLAYING"
    }
}
