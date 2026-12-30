package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.time.TimeSource

/** Commands stay on the service player's application thread. */
internal interface NarrationOutput {
    fun begin(first: NarrationPassage, playWhenReady: Boolean)
    fun append(next: NarrationPassage)
    fun discardFirst()
    fun advance()
    fun clear()
}

/**
 * Owned by the playback service. Queue the next passage before it is ready, so even a
 * slow provider leaves Media3 buffering with its normal focus, notification and pause
 * semantics. Publishing a file never calls play() or changes the user's playback intent.
 */
internal class NarrationCoordinator(
    private val scope: CoroutineScope,
    private val output: NarrationOutput,
    private val store: NarrationAudioStore,
    private val engineFactory: suspend (String) -> NarrationEngine,
    private val state: MutableStateFlow<NarrationState>,
) {
    private class Session(val start: NarrationStart, var segments: List<NarrationSegment>) {
        val token = UUID.randomUUID().toString()
        val window = mutableListOf<NarrationPassage>()
        val changes = Channel<Unit>(Channel.CONFLATED)
        val retired = mutableListOf<NarrationPassage>()
        var job: Job? = null

        fun passage(index: Int) = NarrationPassage(
            "$token/$index", index, start.chapterTitle, start.bookTitle,
        ).also { window.add(it) }
    }

    private var session: Session? = null
    private var timer: Job? = null
    val active get() = session != null

    fun start(request: NarrationStart, playWhenReady: Boolean = true) {
        if (active) stop()
        state.value = request.initialState(state.value.speed).copy(playWhenReady = playWhenReady)
        begin(request, 0, emptyList())
    }

    /** Elapsed time, including pauses. A seek keeps the timer, a new chapter cancels it. */
    fun setSleepTimer(minutes: Int) {
        if (!active || minutes !in 0..60) return
        timer?.cancel()
        state.value = state.value.copy(sleepMinutes = minutes)
        if (minutes == 0) return
        val started = TimeSource.Monotonic.markNow()
        timer = scope.launch {
            while (true) {
                val remaining = minutes * 60_000L - started.elapsedNow().inWholeMilliseconds
                if (remaining <= 0) break
                state.value = state.value.copy(sleepMinutes = ((remaining + 59_999) / 60_000).toInt())
                delay((remaining - 1) % 60_000 + 1)
            }
            stop()
        }
    }

    private fun begin(request: NarrationStart, index: Int, segments: List<NarrationSegment>) {
        val current = Session(request, segments)
        session = current
        state.value = state.value.copy(
            index = index,
            count = segments.size,
            phase = if (state.value.playWhenReady) NarrationPhase.Initializing else NarrationPhase.Paused,
        )
        output.begin(current.passage(index), state.value.playWhenReady)
        current.job = scope.launch { generate(current) }
    }

    fun stop() {
        finish(NarrationState(speed = state.value.speed))
    }

    private fun finish(result: NarrationState) {
        timer?.cancel()
        timer = null
        releaseSession()
        state.value = result.copy(sleepMinutes = 0, playWhenReady = false)
    }

    private fun releaseSession() {
        val current = session ?: return
        session = null
        output.clear()
        current.window.forEach { it.retire() }
        current.job?.cancel()
    }

    fun fail(reason: NarrationError) {
        finish(state.value.copy(phase = NarrationPhase.Failed, error = reason))
    }

    fun previous() {
        val current = session ?: return
        val index = state.value.index
        if (index <= 0) return
        // Rebuild at the requested index. History may already have been reclaimed.
        releaseSession()
        begin(current.start, index - 1, current.segments)
    }

    fun next() {
        val current = session ?: return
        val index = state.value.index
        if (current.window.last().index <= index) return
        if (current.window.any { it.index == index && it.available }) {
            output.advance()
        } else {
            // Don't make a rapid skip wait for synthesis of an unwanted passage.
            releaseSession()
            begin(current.start, index + 1, current.segments)
        }
    }

    fun observe(mediaId: String?, playing: Boolean, playWhenReady: Boolean, ended: Boolean) {
        val current = session ?: return
        val item = current.window.firstOrNull { it.mediaId == mediaId } ?: return
        if (ended && item.available && item.index == current.segments.lastIndex) {
            finish(state.value.copy(phase = NarrationPhase.Completed, index = item.index))
            return
        }

        val phase = when {
            !playWhenReady -> NarrationPhase.Paused
            current.segments.isEmpty() -> NarrationPhase.Initializing
            playing -> NarrationPhase.Playing
            else -> NarrationPhase.Buffering
        }
        state.value = state.value.copy(phase = phase, index = item.index, playWhenReady = playWhenReady)
        extendWindow(current, item.index)
        // If a very short track drained before the timeline update, seek without
        // changing playWhenReady. Only the last passage can complete the chapter.
        if (ended && item.available && item.index < current.segments.lastIndex) output.advance()
    }

    private fun extendWindow(current: Session, index: Int) {
        // Keep one previous entry for Android's Previous command and just one ahead.
        if (current.window.first().index < index - 1) {
            val old = current.window.removeAt(0)
            output.discardFirst()
            old.retire()
            current.retired.add(old)
            current.changes.trySend(Unit)
        }
        if (index < current.segments.lastIndex && current.window.last().index == index) {
            output.append(current.passage(index + 1))
            current.changes.trySend(Unit)
        }
    }

    private suspend fun generate(current: Session) {
        val request = current.start
        var engine: NarrationEngine? = null
        var files: NarrationAudioStore.Session? = null
        try {
            val segments = withContext(Dispatchers.IO) {
                val provider = engineFactory(request.engineName).also { engine = it }
                provider.initialize()
                // The user approved this specific engine and voice in the picker.
                if (provider.engineName != request.engineName) throw NarrationException(NarrationError.EngineUnavailable)
                if (request.voice !in provider.availableVoices()) throw NarrationException(NarrationError.UnsupportedLanguage)
                val result = current.segments.ifEmpty { request.segments(provider.maxInputLength) }
                if (result.isEmpty()) throw NarrationException(NarrationError.EmptyChapter)
                files = store.newSession()
                result
            }
            if (session !== current) return
            val provider = checkNotNull(engine)
            val audio = checkNotNull(files)
            current.segments = segments
            state.value = state.value.copy(
                count = segments.size,
                phase = if (state.value.playWhenReady) NarrationPhase.Buffering else NarrationPhase.Paused,
            )
            extendWindow(current, state.value.index)
            current.changes.trySend(Unit)
            var generated = -1
            for (change in current.changes) {
                while (session === current) {
                    val expired = current.retired.toList()
                    if (expired.isNotEmpty()) {
                        withContext(Dispatchers.IO) {
                            expired.forEach { it.releasedFile()?.let(audio::remove) }
                        }
                        current.retired.removeAll(expired.toSet())
                    }
                    val item = current.window.firstOrNull { it.index > generated && it.index >= state.value.index } ?: break
                    val text = segments[item.index].spokenText
                    val file = withContext(Dispatchers.IO) {
                        audio.synthesize(item.index) { provider.synthesize(NarrationRequest(text, request.voice, it)) }
                    }
                    if (session !== current) return
                    if (!item.publish(file)) withContext(Dispatchers.IO) { audio.remove(file) }
                    generated = item.index
                }
            }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (session === current) fail(NarrationError.Synthesis)
        } catch (error: Exception) {
            if (session === current) fail((error as? NarrationException)?.reason ?: NarrationError.Synthesis)
        } finally {
            val pending = current.retired + current.window
            pending.forEach { it.retire() }
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    engine?.release()
                } finally {
                    pending.forEach { it.releasedFile() }
                    files?.close()
                }
            }
        }
    }

    private fun NarrationStart.segments(limit: Int): List<NarrationSegment> {
        val locale = Locale.forLanguageTag(voice.languageTag)
        val chapter = chapter ?: return NarrationSegmenter.segment(
            listOf(NarratableBlock("preview", voicePreviewText(locale), 0, NarratableBlockType.Paragraph)),
            "preview", "1", locale, limit,
        )
        val blocks = when {
            chapter.document != null -> NarrationTextExtractor.fromDocument(chapter.document)
            chapter.html != null -> NarrationTextExtractor.fromHtml(chapter.html)
            else -> emptyList()
        }
        return NarrationSegmenter.segment(blocks, chapter.occurrence, chapter.revision,
            locale, limit)
    }
}
