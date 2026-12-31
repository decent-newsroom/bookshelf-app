package eu.decentnewsroom.bookshelf.playback

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloads
import eu.decentnewsroom.bookshelf.data.connectivity.ValidatedInternetConnectivity
import eu.decentnewsroom.bookshelf.data.audiobook.audioCacheKey
import eu.decentnewsroom.bookshelf.data.audiobook.audioPlaylistRevision
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.narration.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AudiobookPlaybackState(
    val activeBook: BookDetail? = null,
    val activeChapterKey: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val canSeek: Boolean = false,
    val speed: Float = 1f,
    val autoPlay: Boolean = true,
    val error: String? = null,
)

/** Process-wide state and controls for the single player owned by [AudiobookPlaybackService]. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class AudiobookPlayback internal constructor(
    context: Context,
    private val connectivity: ValidatedInternetConnectivity,
    private val audiobookDownloads: AudiobookDownloads,
    private val narrationFiles: NarrationAudioStore,
    private val packs: VoicePackControls,
    private val engines: NarrationEngines,
) {
    private val appContext = context.applicationContext
    private val resume = AudiobookResumeStore(appContext)
    private val preferences = appContext.getSharedPreferences("bookshelf_audiobook_preferences", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(
        AudiobookPlaybackState(
            speed = preferences.getFloat(SPEED_KEY, 1f),
            autoPlay = preferences.getBoolean(AUTO_PLAY_KEY, true),
        ),
    )
    val state: StateFlow<AudiobookPlaybackState> = mutableState.asStateFlow()
    internal val listeningProgressChanges = resume.changes

    internal fun listeningProgress(detail: BookDetail): AudiobookListeningProgress? =
        audiobookListeningProgress(detail, resume.load(detail.summary.coordinate))

    // The local MediaController keeps the service bound. Commands and verified BookDetail stay in-process.
    private var connection: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var player: ExoPlayer? = null
    private var book: BookDetail? = null
    private var pendingRequest: PlaybackRequest? = null
    private var narrator: NarrationCoordinator? = null
    private val speech = MutableStateFlow(NarrationState(speed = state.value.speed))

    internal val narration: NarrationControls = object : NarrationControls {
        override val state = speech.asStateFlow()
        override val voicePacks = packs
        override val bookmarks = NarrationBookmarks(appContext)
        override fun retry() { narrator?.retry() }
        override suspend fun discoverVoices() = engines.discoverAndroid()

        override fun start(chapter: NarrationChapter, engineName: String, voice: NarrationVoice) =
            submit(NarrationStart(chapter, engineName, voice))

        override fun preview(engineName: String, voice: NarrationVoice) =
            submit(NarrationStart(null, engineName, voice))

        override fun stopPreview() {
            if (speech.value.isPreview) stopNarration()
        }

        private fun submit(request: NarrationStart) {
            if (player != null && controller != null) {
                narrate(request, playWhenReady = true)
            } else {
                stopNarration()
                speech.value = request.initialState(mutableState.value.speed)
                pendingRequest = ReadRequest(request)
                connect()
            }
        }

        override fun pause() {
            if (narrating) this@AudiobookPlayback.pause()
        }
        override fun resume() {
            if (narrating) resumePlayback()
        }
        override fun previous() { narrator?.previous() }
        override fun next() { narrator?.next() }
        override fun stop() = stopNarration()
        override fun setSpeed(speed: Float) = this@AudiobookPlayback.setSpeed(speed)
        override fun setSleepTimer(minutes: Int) { narrator?.setSleepTimer(minutes) }
    }

    init {
        // Only a passage actually heard by the listener owns the listening bookmark.
        // Never derive this from generated files, prefetch, previews or reading observations.
        scope.launch {
            speech.map { state ->
                state.anchor?.takeIf { !state.isPreview && state.phase == NarrationPhase.Playing }
            }.distinctUntilChanged().collect { it?.let(narration.bookmarks::saveListening) }
        }
    }

    private val narrating get() = narrator?.active == true || pendingRequest is ReadRequest

    private fun narrate(request: NarrationStart, playWhenReady: Boolean) {
        // Checkpoint the actual recording before surrendering its playlist to narration.
        publish()
        checkpoint()
        book = null
        blockedSelection = null
        nextAfterOfflineQueue = null
        error = null
        mutableState.value = AudiobookPlaybackState(speed = state.value.speed, autoPlay = state.value.autoPlay)
        checkNotNull(narrator).start(request, playWhenReady)
    }

    private fun stopNarration() {
        if (pendingRequest is ReadRequest) pendingRequest = null
        narrator?.stop() ?: run { speech.value = NarrationState(speed = state.value.speed) }
    }

    private var ticker: Job? = null
    private var connectivityWatcher: Job? = null
    private var downloadWatcher: Job? = null
    private var nextAfterOfflineQueue: BookChapter? = null
    private var blockedSelection: AudiobookSelection? = null
    private var error: String? = null
    private var queueChanging = false
    private var lastCheckpointAt = 0L
    private var online = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (queueChanging) return
            if (narrator?.active == true) {
                narrator?.observe(player.currentMediaItem?.mediaId, player.isPlaying, player.playWhenReady,
                    player.playbackState == Player.STATE_ENDED)
                return
            }
            if (book == null) return
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED &&
                player.playWhenReady && mutableState.value.autoPlay && nextAfterOfflineQueue != null
            ) {
                continueAfterOfflineQueue()
                return
            }
            publish()
            if (events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION,
                )
            ) checkpoint()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (narrator?.active == true) {
                narrator?.fail(NarrationError.Playback)
                return
            }
            if (book == null) return
            this@AudiobookPlayback.error = if (connectivity.isOnline) {
                "Could not play this chapter. Try again."
            } else OFFLINE_MESSAGE
            player?.pause()
            publish()
            checkpoint()
        }
    }

    fun initialSelection(detail: BookDetail, requestedChapterKey: String? = null): AudiobookSelection {
        val tracks = playableTracks(detail)
        val current = mutableState.value
        val live = current.activeBook?.takeIf { !current.isEnded && it.summary.coordinate == detail.summary.coordinate }
        val playingChapter = live?.chapters?.firstOrNull { it.occurrenceKey == current.activeChapterKey }
        val liveCheckpoint = playingChapter?.let { chapter ->
            audioCacheKey(chapter)?.let { AudiobookCheckpoint(chapter.occurrenceKey, it, current.positionMs) }
        }
        val saved = (liveCheckpoint ?: resume.load(detail.summary.coordinate))?.takeUnless { it.endedOn(detail) }
        val selection = audiobookSelection(tracks, requestedChapterKey, saved, ::audioCacheKey)
        val hasSelection = tracks.any { it.occurrenceKey == requestedChapterKey || it.occurrenceKey == saved?.chapterKey }
        if (hasSelection || connectivity.isOnline) return selection
        return tracks.firstOrNull(audiobookDownloads::isDownloaded)
            ?.let { AudiobookSelection(it.occurrenceKey) } ?: selection
    }

    fun play(detail: BookDetail, chapterKey: String? = null, positionMs: Long? = null) {
        val selection = initialSelection(detail, chapterKey).let {
            if (positionMs == null) it else it.copy(positionMs = positionMs.coerceAtLeast(0L))
        }
        val chapter = playableTracks(detail).firstOrNull { it.occurrenceKey == selection.chapterKey } ?: return
        if (!canAccess(chapter) && (narrating || book != null && book?.summary?.coordinate != detail.summary.coordinate)) return
        val request = PlayRequest(detail, selection)
        if (player != null && controller != null) {
            setQueue(detail, selection, playImmediately = true)
        } else {
            stopNarration()
            pendingRequest = request
            connect()
        }
    }

    internal fun recoverPlaylist(previous: BookDetail, recovered: BookDetail) {
        (pendingRequest as? PlayRequest)?.takeIf { it.detail == previous }?.let {
            pendingRequest = it.copy(detail = recovered)
        }
        if (book != previous) return
        val exo = player ?: return
        val chapter = activeChapter() ?: return
        val recoveredTracks = playableTracks(recovered)
        if (recoveredTracks.none { it.occurrenceKey == chapter.occurrenceKey && it.id == chapter.id }) return
        val previousTracks = playableTracks(previous)
        if (recoveredTracks.map { it.occurrenceKey to it.id } == previousTracks.map { it.occurrenceKey to it.id }) {
            book = recovered
            publish()
        } else if (exo.playbackState != Player.STATE_ENDED) {
            val selection = blockedSelection ?: AudiobookSelection(chapter.occurrenceKey, exo.currentPosition)
            setQueue(recovered, selection, exo.playWhenReady)
        }
    }

    fun toggle() {
        if (mutableState.value.playWhenReady) pause() else resumePlayback()
    }

    fun pause() {
        if (narrating) {
            speech.value = speech.value.copy(phase = NarrationPhase.Paused, playWhenReady = false)
        }
        player?.pause()
    }

    internal fun stopPlayback() {
        if (narrating) return stopNarration()
        pause()
        player?.stop()
    }

    fun seekTo(positionMs: Long) {
        val current = mutableState.value
        if (!current.canSeek) return
        val duration = current.durationMs ?: return
        player?.seekTo(positionMs.coerceIn(0L, duration))
    }

    fun skipBy(deltaMs: Long) = seekTo(mutableState.value.positionMs + deltaMs)

    fun previous() {
        if (narrating) narrator?.previous() else moveChapter(-1)
    }

    fun next() {
        if (narrating) narrator?.next() else moveChapter(1)
    }

    fun setSpeed(speed: Float) {
        if (!speed.isFinite()) return
        val selected = speed.coerceIn(0.5f, 3f)
        if (mutableState.value.speed == selected) return
        preferences.edit().putFloat(SPEED_KEY, selected).apply()
        mutableState.value = mutableState.value.copy(speed = selected)
        speech.value = speech.value.copy(speed = selected)
        player?.setPlaybackSpeed(selected)
        narrator?.speedChanged()
    }

    fun setAutoPlay(enabled: Boolean) {
        if (mutableState.value.autoPlay == enabled) return
        preferences.edit().putBoolean(AUTO_PLAY_KEY, enabled).apply()
        mutableState.value = mutableState.value.copy(autoPlay = enabled)
        if (!narrating) player?.setPauseAtEndOfMediaItems(!enabled)
    }

    fun retry() = resumePlayback()

    internal fun resumePlayback() {
        if (pendingRequest is ReadRequest) {
            speech.value = speech.value.copy(phase = NarrationPhase.Initializing, playWhenReady = true)
            return
        }
        if (narrator?.active == true) {
            speech.value = speech.value.copy(playWhenReady = true)
            player?.play()
            return
        }
        val detail = book ?: return
        val exo = player
        val current = mutableState.value
        if (exo?.playbackState == Player.STATE_ENDED && nextAfterOfflineQueue != null) {
            continueAfterOfflineQueue()
        } else if (current.isEnded) {
            val first = playableTracks(detail).firstOrNull(::canAccess) ?: return
            play(detail, first.occurrenceKey, 0L)
        } else if (exo == null) {
            play(detail, current.activeChapterKey, current.positionMs)
        } else if (error != null || blockedSelection != null || exo.playbackState == Player.STATE_IDLE) {
            setQueue(detail, AudiobookSelection(current.activeChapterKey, current.positionMs), true)
        } else {
            exo.play()
        }
    }

    internal fun attach(servicePlayer: ExoPlayer, serviceScope: CoroutineScope) {
        player = servicePlayer
        narrator = NarrationCoordinator(serviceScope, Media3NarrationOutput(servicePlayer, narrationFiles),
            narrationFiles, engines::open, speech)
        servicePlayer.setPlaybackSpeed(mutableState.value.speed)
        servicePlayer.setPauseAtEndOfMediaItems(!mutableState.value.autoPlay)
        servicePlayer.addListener(listener)
        online = connectivity.isOnline
        ticker = scope.launch {
            while (isActive) {
                delay(500L)
                if (book != null && servicePlayer.isPlaying) {
                    publish()
                    if (SystemClock.elapsedRealtime() - lastCheckpointAt >= 5_000L) checkpoint()
                }
            }
        }
        connectivityWatcher = scope.launch {
            connectivity.online.collect { isOnline ->
                val lostAccess = online && !isOnline
                online = isOnline
                if (lostAccess) switchToOfflineQueue()
            }
        }
        downloadWatcher = scope.launch {
            audiobookDownloads.state.collect {
                if (connectivity.isOnline || blockedSelection != null ||
                    servicePlayer.playbackState == Player.STATE_ENDED
                ) return@collect
                val chapter = activeChapter() ?: return@collect
                if (!canAccess(chapter)) waitForInternet(AudiobookSelection(chapter.occurrenceKey, servicePlayer.currentPosition))
            }
        }
    }

    internal fun detach(servicePlayer: ExoPlayer) {
        if (player !== servicePlayer) return
        publish()
        checkpoint()
        servicePlayer.removeListener(listener)
        if (narrating || speech.value.canRetry) stopNarration()
        narrator = null
        connection?.let { MediaController.releaseFuture(it) }
        connection = null
        controller = null
        ticker?.cancel()
        connectivityWatcher?.cancel()
        downloadWatcher?.cancel()
        player = null
        mutableState.value = mutableState.value.copy(
            isPlaying = false, playWhenReady = false, isBuffering = false, canSeek = false,
        )
    }

    private fun connect() {
        if (connection != null) return
        val token = SessionToken(appContext, ComponentName(appContext, AudiobookPlaybackService::class.java))
        val future = MediaController.Builder(appContext, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(mediaController: MediaController) {
                    if (controller === mediaController) {
                        controller = null
                        connection = null
                    }
                }
            })
            .buildAsync()
        connection = future
        future.addListener({
            if (connection !== future) return@addListener
            controller = runCatching { future.get() }.getOrNull()
            val request = pendingRequest
            pendingRequest = null
            if (controller != null && player != null) {
                when (request) {
                    is PlayRequest -> setQueue(request.detail, request.selection, playImmediately = true)
                    is ReadRequest -> narrate(request.start, speech.value.playWhenReady)
                    null -> Unit
                }
            } else {
                MediaController.releaseFuture(future)
                controller = null
                connection = null
                when (request) {
                    is PlayRequest -> {
                        book = request.detail
                        blockedSelection = request.selection
                        error = "Could not start the audiobook player. Try again."
                        publish()
                    }
                    is ReadRequest -> speech.value = speech.value.copy(
                        phase = NarrationPhase.Failed, error = NarrationError.Playback, playWhenReady = false,
                    )
                    null -> Unit
                }
            }
        }, { main.post(it) })
    }

    private fun setQueue(detail: BookDetail, selection: AudiobookSelection, playImmediately: Boolean) {
        val exo = player ?: return
        val tracks = playableTracks(detail)
        val start = tracks.indexOfFirst { it.occurrenceKey == selection.chapterKey }
        if (start < 0) return
        // A network callback or download removal can change availability while constructing the queue.
        val downloadedKeys = if (connectivity.isOnline) null else {
            tracks.filter(audiobookDownloads::isDownloaded).mapTo(HashSet()) { it.occurrenceKey }
        }
        if (downloadedKeys != null && tracks[start].occurrenceKey !in downloadedKeys) {
            if (narrating) return
            if (book == null || book?.summary?.coordinate == detail.summary.coordinate) {
                publish()
                checkpoint()
                stopNarration()
                book = detail
                waitForInternet(selection)
            }
            return
        }
        val window = if (downloadedKeys == null) tracks.indices else {
            audiobookQueueWindow(tracks, start) { it.occurrenceKey in downloadedKeys }
        }
        val items = window.map { index -> mediaItem(detail, tracks[index]) }
        publish()
        checkpoint()
        queueChanging = true
        try {
            stopNarration()
            exo.setPauseAtEndOfMediaItems(!mutableState.value.autoPlay)
            book = detail
            error = null
            blockedSelection = null
            nextAfterOfflineQueue = tracks.getOrNull(window.last + 1)
            exo.setMediaItems(items, start - window.first, selection.positionMs)
            exo.playWhenReady = playImmediately
            exo.prepare()
        } finally {
            queueChanging = false
        }
        publish()
        checkpoint()
    }

    private fun moveChapter(delta: Int) {
        val detail = book ?: return
        val tracks = playableTracks(detail)
        val index = tracks.indexOfFirst { it.occurrenceKey == mutableState.value.activeChapterKey }
        if (index < 0) return
        val next = tracks.getOrNull(index + delta) ?: return
        setQueue(detail, AudiobookSelection(next.occurrenceKey), mutableState.value.playWhenReady)
    }

    private fun switchToOfflineQueue() {
        if (blockedSelection != null || player?.playbackState == Player.STATE_ENDED) return
        val detail = book ?: return
        val chapter = activeChapter() ?: return
        val selection = AudiobookSelection(chapter.occurrenceKey, player?.currentPosition ?: 0L)
        if (canAccess(chapter)) setQueue(detail, selection, mutableState.value.playWhenReady)
        else waitForInternet(selection)
    }

    private fun continueAfterOfflineQueue() {
        val detail = book ?: return
        val next = nextAfterOfflineQueue ?: return
        val selection = AudiobookSelection(next.occurrenceKey)
        if (canAccess(next)) setQueue(detail, selection, playImmediately = true)
        else waitForInternet(selection)
    }

    private fun waitForInternet(selection: AudiobookSelection) {
        blockedSelection = selection
        nextAfterOfflineQueue = null
        error = OFFLINE_MESSAGE
        player?.pause()
        player?.stop()
        publish()
        checkpoint()
    }

    private fun activeChapter(): BookChapter? {
        val key = blockedSelection?.chapterKey ?: player?.currentMediaItem?.mediaId ?: mutableState.value.activeChapterKey
        return book?.chapters?.firstOrNull { it.occurrenceKey == key }
    }

    private fun publish() {
        val detail = book ?: return
        val exo = player?.takeIf { it.currentMediaItem != null }
        val chapter = activeChapter()
        val blocked = blockedSelection
        // A downloaded run can end while the book still has chapters ahead.
        val queueEnded = exo?.playbackState == Player.STATE_ENDED
        val ended = queueEnded && nextAfterOfflineQueue == null && blocked == null
        val duration = exo?.duration?.takeIf { blocked == null && it > 0L }
            ?: chapter?.audio?.durationSeconds?.times(1_000L)
        val playingPosition = exo?.currentPosition ?: mutableState.value.positionMs
        mutableState.value = mutableState.value.copy(
            activeBook = detail,
            activeChapterKey = chapter?.occurrenceKey,
            positionMs = (blocked?.positionMs ?: playingPosition).coerceAtLeast(0L),
            durationMs = duration,
            isPlaying = exo?.isPlaying == true && blocked == null,
            playWhenReady = exo?.playWhenReady == true && !queueEnded && blocked == null,
            isBuffering = exo?.playbackState == Player.STATE_BUFFERING && blocked == null,
            isEnded = ended,
            canSeek = exo?.isCurrentMediaItemSeekable == true && blocked == null && duration != null,
            error = error,
        )
    }

    private fun checkpoint() {
        val snapshot = mutableState.value
        val detail = snapshot.activeBook ?: return
        val chapter = detail.chapters.firstOrNull { it.occurrenceKey == snapshot.activeChapterKey } ?: return
        val revision = audioCacheKey(chapter) ?: return
        lastCheckpointAt = SystemClock.elapsedRealtime()
        val endedRevision = if (snapshot.isEnded && detail.summary.sectionStreamKnown &&
            !detail.truncated && detail.missingChapterCount == 0
        ) audioPlaylistRevision(detail) else null
        resume.save(
            detail.summary.coordinate,
            AudiobookCheckpoint(chapter.occurrenceKey, revision, snapshot.positionMs, endedRevision),
        )
    }

    private fun canAccess(chapter: BookChapter): Boolean =
        connectivity.isOnline || audiobookDownloads.isDownloaded(chapter)

    private fun playableTracks(detail: BookDetail): List<BookChapter> =
        detail.chapters.filter { it.available && it.audio != null && it.id != null }

    private fun mediaItem(detail: BookDetail, chapter: BookChapter): MediaItem {
        val audio = checkNotNull(chapter.audio)
        return MediaItem.Builder()
            .setMediaId(chapter.occurrenceKey)
            .setUri(audio.url)
            .setMimeType(audio.mimeType)
            .setCustomCacheKey(checkNotNull(audioCacheKey(chapter)))
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(chapter.title)
                .setArtist(audio.narrator ?: detail.summary.authors.joinToString(", ").ifBlank { null })
                .setAlbumTitle(detail.summary.title)
                .setTrackNumber(chapter.position)
                .build())
            .build()
    }

    private sealed interface PlaybackRequest
    private data class PlayRequest(val detail: BookDetail, val selection: AudiobookSelection) : PlaybackRequest
    private class ReadRequest(val start: NarrationStart) : PlaybackRequest

    companion object {
        const val OPEN_PLAYER_ACTION = "eu.decentnewsroom.bookshelf.OPEN_AUDIOBOOK_PLAYER"
        private const val AUTO_PLAY_KEY = "auto_play"
        private const val SPEED_KEY = "speed"
        private const val OFFLINE_MESSAGE = "Connect to the internet to play this chapter."
    }
}
