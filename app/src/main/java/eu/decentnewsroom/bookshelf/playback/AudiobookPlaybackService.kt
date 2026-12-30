package eu.decentnewsroom.bookshelf.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Process
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommands
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class AudiobookPlaybackService : MediaSessionService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        AppGraph.initialize(applicationContext)
        val playback = AppGraph.audiobookPlayback
        val servicePlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(AppGraph.audiobookDownloads.playbackDataSource()))
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(15_000L)
            .build()
        val sessionPlayer = object : ForwardingPlayer(servicePlayer) {
            override fun play() = playback.resumePlayback()
            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady) playback.resumePlayback() else playback.pause()
            }
            override fun pause() = playback.pause()
            override fun stop() = playback.stopPlayback()
            override fun seekToPrevious() = playback.previous()
            override fun seekToPreviousMediaItem() = playback.previous()
            override fun seekToNext() = playback.next()
            override fun seekToNextMediaItem() = playback.next()
        }
        val openPlayer = Intent(this, MainActivity::class.java)
            .setAction(AudiobookPlayback.OPEN_PLAYER_ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(PendingIntent.getActivity(this, 0, openPlayer, PendingIntent.FLAG_IMMUTABLE))
            .setCallback(TransportCallback())
            .build()
        player = servicePlayer
        playback.attach(servicePlayer, serviceScope)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        player?.let {
            AppGraph.audiobookPlayback.detach(it)
            it.release()
        }
        serviceScope.cancel()
        session?.release()
        player = null
        session = null
        super.onDestroy()
    }

    private class TransportCallback : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val isNotificationController = session.isMediaNotificationController(controller)
            val isLocal = controller.uid == Process.myUid()
            val trusted = isLocal || controller.isTrusted || isNotificationController
            if (!trusted) return Futures.immediateFuture(MediaSession.ConnectionResult.reject())
            val transport = Player.Commands.Builder()
                .addAll(
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_STOP,
                    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_BACK,
                    Player.COMMAND_SEEK_FORWARD,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_GET_METADATA,
                )
                // Media3 checks the timeline before displaying the foreground playback notification.
                .addIf(Player.COMMAND_GET_TIMELINE, isLocal || isNotificationController)
                .build()
            return Futures.immediateFuture(MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailablePlayerCommands(transport)
                .setAvailableSessionCommands(SessionCommands.EMPTY)
                .build())
        }
    }
}
