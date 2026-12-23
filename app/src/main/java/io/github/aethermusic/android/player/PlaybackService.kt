package io.github.aethermusic.android.player

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.aethermusic.android.AetherApp
import io.github.aethermusic.android.MainActivity
import io.github.aethermusic.android.data.CoverSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch

/** Playback with the screen off: the notification, the lock screen, headset buttons. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null
    private val app get() = (application as AetherApp).container

    override fun onCreate() {
        super.onCreate()
        val open = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_NOW_PLAYING)
        session = MediaSession.Builder(this, app.player.exo)
            .setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setBitmapLoader(CoverLoader())
            .setCallback(Callback())
            .build()
        scope.launch {
            combine(app.player.state, app.catalog.stars) { player, stars ->
                player.current?.takeIf { it.streamUrl == null }?.let { stars[it.id] ?: (it.starred != null) }
            }.distinctUntilChanged().collect { starred ->
                session?.setMediaButtonPreferences(listOfNotNull(starred?.let(::heart)))
            }
        }
    }

    private fun heart(starred: Boolean) =
        CommandButton.Builder(if (starred) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setDisplayName(if (starred) "Remove from favorites" else "Add to favorites")
            .setSessionCommand(FAVORITE)
            .build()

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!app.player.state.value.playing) stopSelf()
    }

    override fun onDestroy() {
        // The player belongs to the app, not to this service: it survives for the next start.
        app.player.exo.pause()
        session?.release()
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(FAVORITE).build())
                .build()

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand != FAVORITE) return Futures.immediateFuture(SessionResult(androidx.media3.session.SessionError.ERROR_NOT_SUPPORTED))
            app.player.state.value.current?.let { song ->
                app.catalog.setStarred(song.id, !(app.catalog.stars.value[song.id] ?: (song.starred != null)))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** "Play" on a headset after the app was closed: go on with the last queue. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            app.player.awaitRestored()
            val exo = app.player.exo
            check(exo.mediaItemCount > 0) { "Nothing to resume" }
            MediaSession.MediaItemsWithStartPosition(
                List(exo.mediaItemCount) { exo.getMediaItemAt(it) }, exo.currentMediaItemIndex, exo.currentPosition,
            )
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            // Every item in the queue carries its song. Other apps cannot add any.
            Futures.immediateFuture(mediaItems.filter { it.localConfiguration?.tag is QueueEntry })
    }

    private inner class CoverLoader : BitmapLoader {
        override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
            BitmapFactory.decodeByteArray(data, 0, data.size)?.let { Futures.immediateFuture(it) }
                ?: Futures.immediateFailedFuture(IllegalArgumentException("Not an image"))

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = scope.future {
            app.covers.bitmap(uri.schemeSpecificPart, CoverSize.Large) ?: throw IllegalArgumentException("No cover")
        }

        /** Covers inside the audio files are ignored: the server's cover is the one shown everywhere else. */
        override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? =
            metadata.artworkUri?.let(::loadBitmap)
    }

    private companion object {
        val FAVORITE = SessionCommand("io.github.aethermusic.android.FAVORITE", Bundle.EMPTY)
    }
}
