package eu.decentnewsroom.bookshelf.ui.reader

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import coil3.ImageLoader
import eu.decentnewsroom.bookshelf.data.audiobook.audiobookNetwork
import eu.decentnewsroom.bookshelf.data.connectivity.isPublicMediaUrl
import eu.decentnewsroom.bookshelf.ui.audiobook.audioTime
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import kotlinx.coroutines.delay
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only the Nostr text reader may load remote images and inline audio. */
internal class ReaderMedia(
    val imageLoader: ImageLoader,
    val isOnline: () -> Boolean,
    val pauseAudiobook: () -> Unit,
)

internal data class ReaderAudioId(val chapterOccurrence: String, val blockPath: String, val source: String)

internal data class ReaderAudioState(
    val clip: ReaderAudioId,
    val wantsPlayback: Boolean,
    val isBuffering: Boolean,
    val isPlaying: Boolean,
    val durationMs: Long,
    val canSeek: Boolean,
    val failed: Boolean,
)

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class ReaderAudioPlayback(private val context: Context, private val media: ReaderMedia) {
    val isOnline get() = media.isOnline()
    private var player: ExoPlayer? = null
    private var clip: ReaderAudioId? = null
    var state by mutableStateOf<ReaderAudioState?>(null)
        private set

    fun play(requested: ReaderAudioId, url: HttpUrl) {
        media.pauseAudiobook()
        val exo = player ?: createPlayer().also { player = it }
        if (clip != requested) {
            clip = requested
            exo.setMediaItem(MediaItem.fromUri(url.toString()))
        }
        if (exo.playbackState == Player.STATE_ENDED) exo.seekToDefaultPosition()
        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
        exo.play()
        publish(exo)
    }

    fun pause() {
        player?.let {
            it.pause()
            publish(it)
        }
    }

    fun positionMs() = player?.currentPosition ?: 0L

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs)
    }

    fun release() {
        player?.release()
        player = null
    }

    private fun createPlayer(): ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(ProgressiveMediaSource.Factory(audiobookNetwork(media.isOnline)))
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .build().apply {
            addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish(player)
            })
        }

    private fun publish(player: Player) {
        val selected = clip ?: return
        val failed = player.playerError != null
        state = ReaderAudioState(
            clip = selected,
            wantsPlayback = player.playWhenReady && !failed && player.playbackState != Player.STATE_ENDED,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            isPlaying = player.isPlaying,
            durationMs = player.duration,
            canSeek = player.isCurrentMediaItemSeekable,
            failed = failed,
        )
    }
}

@Composable
internal fun rememberReaderAudioPlayback(bookCoordinate: String, media: ReaderMedia): ReaderAudioPlayback {
    val context = LocalContext.current.applicationContext
    val playback = remember(context, bookCoordinate, media) { ReaderAudioPlayback(context, media) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback.pause() }
    DisposableEffect(playback) { onDispose(playback::release) }
    return playback
}

@Composable
internal fun InlineChapterAudio(id: ReaderAudioId, playback: ReaderAudioPlayback, colors: ReaderColors) {
    val url = remember(id.source) { id.source.toHttpUrlOrNull()?.takeIf(HttpUrl::isPublicMediaUrl) }
    val active = playback.state?.takeIf { it.clip == id }
    var offline by remember(id) { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton(
                enabled = url != null,
                onClick = {
                    if (active?.wantsPlayback == true) {
                        playback.pause()
                    } else if (url != null) {
                        offline = !playback.isOnline
                        if (!offline) playback.play(id, url)
                    }
                },
            ) {
                Text(when {
                    active?.wantsPlayback == true -> "Pause audio"
                    active?.failed == true -> "Retry audio"
                    else -> "Play audio"
                })
            }
            val message = when {
                url == null -> "Audio source unavailable"
                offline -> "Connect to the internet to play this audio"
                active?.failed == true -> "Couldn't play this audio"
                active?.isBuffering == true && active.wantsPlayback -> "Loading audio…"
                else -> null
            }
            message?.let { Text(it, color = colors.muted, style = MaterialTheme.typography.bodySmall) }
        }
        if (active != null && !active.failed && active.durationMs > 0) {
            InlineAudioPosition(playback, active, colors)
        }
    }
}

@Composable
private fun InlineAudioPosition(playback: ReaderAudioPlayback, state: ReaderAudioState, colors: ReaderColors) {
    var positionMs by remember(state.clip) { mutableLongStateOf(playback.positionMs()) }
    var dragging by remember(state.clip) { mutableStateOf(false) }
    var seekFraction by remember(state.clip) { mutableFloatStateOf(0f) }
    LaunchedEffect(playback, state.clip, state.isPlaying) {
        positionMs = playback.positionMs()
        while (state.isPlaying) {
            delay(250)
            positionMs = playback.positionMs()
        }
    }
    val displayedPosition = if (dragging) (state.durationMs * seekFraction).toLong() else positionMs
    Slider(
        value = (displayedPosition.toDouble() / state.durationMs).toFloat().coerceIn(0f, 1f),
        onValueChange = {
            dragging = true
            seekFraction = it
        },
        onValueChangeFinished = {
            if (dragging) {
                positionMs = (state.durationMs * seekFraction).toLong()
                playback.seekTo(positionMs)
                dragging = false
            }
        },
        enabled = state.canSeek,
        modifier = Modifier.semantics { contentDescription = "Audio playback position" },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(audioTime(displayedPosition / 1_000), color = colors.muted, style = MaterialTheme.typography.labelMedium)
        Text(audioTime(state.durationMs / 1_000), color = colors.muted, style = MaterialTheme.typography.labelMedium)
    }
}
