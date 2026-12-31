package eu.decentnewsroom.bookshelf.narration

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
import kotlinx.coroutines.withTimeout
import java.util.Locale
import java.util.UUID
import kotlin.time.TimeSource

/** Commands stay on the service player's application thread. */
internal interface NarrationOutput {
    fun begin(first: NarrationPassage, playWhenReady: Boolean)
    fun append(next: NarrationPassage)
    fun discardFirst()
    fun discardLast()
    fun advance()
    fun clear()
}

/**
 * The player owns the cursor. Queue a pending passage before rendering it so a slow
 * provider leaves Media3 buffering with its normal focus, notification and pause
 * semantics. Publishing a file never calls play() or changes the user's playback intent.
 */
internal class NarrationCoordinator(
    private val scope: CoroutineScope,
    private val output: NarrationOutput,
    private val store: NarrationAudioStore,
    private val engineFactory: suspend (String) -> NarrationEngine,
    private val state: MutableStateFlow<NarrationState>,
) {
    private class Section(val start: NarrationStart, val segments: List<NarrationSegment> = emptyList())

    private class Entry(var section: Section, val passage: NarrationPassage) {
        val index get() = passage.index
        val segment get() = section.segments[index]
        var anchor: NarrationAnchor? = null
        var durationMs = 0L
    }

    private class Boundary(val next: Section? = null, val error: NarrationError? = null)
    private class Failure(val item: Entry, val reason: NarrationError)
    private class Restart(
        val section: Section,
        val index: Int = 0,
        val previous: Section? = null,
        val afterChapter: Boolean = false,
    )

    private class Session(restart: Restart) {
        private val token = UUID.randomUUID().toString()
        private var sequence = 0L
        val window = mutableListOf<Entry>()
        val changes = Channel<Unit>(Channel.CONFLATED)
        val retired = mutableListOf<NarrationPassage>()
        var job: Job? = null
        var prefetch: Job? = null
        var boundary: Boundary? = null
        var blocked: Failure? = null
        var previous = restart.previous
        var cursor = enqueue(restart.section, restart.index)
        var afterChapter = restart.afterChapter
        var initialized = false
        var drained = false
        var generationRatio = 0.0

        fun enqueue(section: Section, index: Int): Entry {
            val start = section.start
            val passage = NarrationPassage("$token/${sequence++}", index, start.chapterTitle, start.bookTitle)
            return Entry(section, passage).also(window::add)
        }

        fun signal() { changes.trySend(Unit) }
        fun ahead() = window.drop(window.indexOf(cursor) + 1)

        fun retire(index: Int) {
            val old = window.removeAt(index).passage
            old.retire()
            retired.add(old)
        }
    }

    private var session: Session? = null
    private var retryPoint: Restart? = null
    private var timer: Job? = null
    val active get() = session != null

    fun start(request: NarrationStart, playWhenReady: Boolean = true) {
        if (active) stop()
        state.value = request.initialState(state.value.speed).copy(playWhenReady = playWhenReady)
        begin(Restart(Section(request)))
    }

    /** Elapsed time, including pauses. The timer survives seeks and chapter transitions. */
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

    fun speedChanged() { session?.signal() }

    private fun begin(restart: Restart) {
        releaseSession()
        retryPoint = null
        val current = Session(restart)
        session = current
        current.updateState(playing = false, playWhenReady = state.value.playWhenReady)
        output.begin(current.cursor.passage, state.value.playWhenReady)
        current.job = scope.launch { generate(current) }
    }

    fun stop() {
        finish(NarrationState(speed = state.value.speed))
    }

    private fun finish(result: NarrationState, retry: Restart? = null) {
        timer?.cancel()
        timer = null
        releaseSession()
        retryPoint = retry
        state.value = result.copy(
            sleepMinutes = 0, playWhenReady = false, canRetry = retry != null,
            hasNext = false, hasPrevious = false,
        )
    }

    private fun releaseSession() {
        val current = session ?: return
        session = null
        current.prefetch?.cancel()
        output.clear()
        current.window.forEach { it.passage.retire() }
        current.job?.cancel()
    }

    fun fail(reason: NarrationError) {
        val current = session ?: return
        val item = current.cursor
        val retry = if (reason == NarrationError.EmptyChapter || state.value.isPreview) null
            else Restart(item.section, item.index, current.previous, current.afterChapter)
        finish(state.value.copy(phase = NarrationPhase.Failed, error = reason), retry)
    }

    fun retry() {
        val target = retryPoint ?: return
        if (active || !state.value.canRetry) return
        state.value = state.value.copy(playWhenReady = true)
        begin(target)
    }

    fun previous() {
        val current = session ?: return
        if (!current.initialized) return
        val item = current.cursor
        if (item.index > 0) {
            begin(Restart(item.section, item.index - 1, current.previous))
        } else {
            val previous = current.previous ?: return
            begin(Restart(previous, previous.segments.lastIndex))
        }
    }

    fun next() {
        val current = session ?: return
        if (!current.initialized) return
        val item = current.cursor
        val next = current.ahead().firstOrNull() ?: return current.reportBlocked()
        if (item.passage.available) {
            output.advance()
        } else {
            // Don't make a rapid skip wait for synthesis of an unwanted passage.
            val previous = if (item.section === next.section) current.previous else item.section
            begin(Restart(next.section, next.index, previous))
        }
    }

    fun observe(mediaId: String?, playing: Boolean, playWhenReady: Boolean, ended: Boolean) {
        val current = session ?: return
        val item = current.window.firstOrNull { it.passage.mediaId == mediaId } ?: return
        if (item !== current.cursor) {
            if (item === current.window.first()) return // Superseded player event.
            if (item.section !== current.cursor.section) {
                current.previous = current.cursor.section
                current.boundary = null
                current.prefetch = null
            }
            current.cursor = item
            // Retain one prior item for Android's Previous command.
            while (current.window.indexOf(item) > 1) {
                current.retire(0)
                output.discardFirst()
            }
        }
        current.updateState(playing, playWhenReady)
        if (!current.initialized) return
        current.drained = ended && item.passage.available
        current.ensureSuccessor()
        current.signal()
    }

    private fun Session.updateState(playing: Boolean, playWhenReady: Boolean) {
        val item = cursor
        val start = item.section.start
        val phase = when {
            !playWhenReady -> NarrationPhase.Paused
            !initialized -> NarrationPhase.Initializing
            playing && item.passage.available -> NarrationPhase.Playing
            else -> NarrationPhase.Buffering
        }
        if (phase == NarrationPhase.Playing && item.anchor == null) {
            item.anchor = start.chapter?.let { narrationAnchor(it, item.segment) }
        }
        state.value = state.value.copy(
            phase = phase, playWhenReady = playWhenReady, error = null, canRetry = false,
            bookTitle = start.bookTitle, chapterTitle = start.chapterTitle, summary = start.chapter?.summary,
            occurrence = start.chapter?.occurrence.orEmpty(), anchor = item.anchor,
            index = item.index, count = item.section.segments.size,
            hasPrevious = initialized && (item.index > 0 || previous != null),
            hasNext = initialized && (item.index < item.section.segments.lastIndex || boundary?.next != null),
        )
    }

    /** A short section can drain before its successor is known. Only a verified end completes. */
    private fun Session.ensureSuccessor() {
        if (window.last() === cursor) appendPassage()
        if (!drained) return
        if (window.last() !== cursor) {
            drained = false
            output.advance()
            return
        }
        if (blocked != null) return reportBlocked()
        // A pre-rendered one-passage section may also end before the producer wakes.
        val result = boundary ?: if (cursor.section.start.chapter?.source == null) Boundary() else return
        if (result.error != null) {
            afterChapter = true
            fail(result.error)
        } else {
            finish(state.value.copy(phase = NarrationPhase.Completed))
        }
    }

    private fun Session.reportBlocked() {
        val failure = blocked ?: return
        if (cursor.section !== failure.item.section) previous = cursor.section
        cursor = failure.item
        updateState(playing = false, playWhenReady = state.value.playWhenReady)
        fail(failure.reason)
    }

    private fun Session.appendPassage(): Entry? {
        if (blocked != null) return null
        val tail = window.last()
        val entry = when {
            tail.index < tail.section.segments.lastIndex -> enqueue(tail.section, tail.index + 1)
            tail.section !== cursor.section -> return null // At most one future chapter.
            else -> enqueue(boundary?.next ?: return null, 0)
        }
        output.append(entry.passage)
        return entry
    }

    private fun Session.prefetchIfNeeded(limit: Int) {
        val section = cursor.section
        if (boundary != null || prefetch != null || window.last().index < section.segments.lastIndex - 1) return
        if (section.start.chapter?.source == null) return
        // Fetch independently. A relay or document read cannot block current-chapter synthesis.
        prefetch = scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { section.following(limit) }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                Boundary(error = (error as? NarrationException)?.reason ?: NarrationError.ChapterUnavailable)
            }
            if (session !== this@prefetchIfNeeded || cursor.section !== section) return@launch
            boundary = result
            if (cursor.index == section.segments.lastIndex) {
                state.value = state.value.copy(hasNext = result.next != null)
                ensureSuccessor()
            }
            signal()
        }
    }

    /** Called on IO. Skip illustration-only sections, but bound malformed or cyclic sources. */
    private suspend fun Section.following(limit: Int): Boundary {
        var chapter = start.chapter ?: return Boundary()
        val source = chapter.source ?: return Boundary()
        val visited = hashSetOf(chapter.occurrence)
        return withTimeout(60_000L) {
            repeat(64) {
                currentCoroutineContext().ensureActive()
                val next = source.next(chapter) ?: return@withTimeout Boundary()
                if (next.publication != chapter.publication || !visited.add(next.occurrence)) {
                    throw NarrationException(NarrationError.ChapterUnavailable)
                }
                // Continue through the original source even when it returns a bare snapshot.
                val request = NarrationStart(next.copy(source = next.source ?: source), start.engineName, start.voice)
                val segments = request.segments(limit)
                if (segments.isNotEmpty()) return@withTimeout Boundary(Section(request, segments))
                chapter = next
            }
            throw NarrationException(NarrationError.ChapterUnavailable)
        }
    }

    private suspend fun generate(current: Session) {
        var engine: NarrationEngine? = null
        var files: NarrationAudioStore.Session? = null
        try {
            val initial = current.cursor
            val request = initial.section.start
            val provider = withContext(Dispatchers.IO) {
                val opened = engineFactory(request.engineName).also { engine = it }
                opened.initialize()
                // The user approved this specific engine and voice in the picker.
                if (opened.engineName != request.engineName) throw NarrationException(NarrationError.EngineUnavailable)
                if (request.voice !in opened.availableVoices()) throw NarrationException(NarrationError.UnsupportedLanguage)
                files = store.newSession()
                opened
            }
            val limit = provider.maxInputLength
            val resolved = withContext(Dispatchers.IO) {
                if (current.afterChapter) {
                    initial.section.following(limit).next?.let { Restart(it, previous = initial.section) }
                } else if (initial.section.segments.isNotEmpty()) {
                    Restart(initial.section, initial.index, current.previous)
                } else {
                    val segments = request.segments(limit)
                    if (segments.isEmpty()) {
                        val following = initial.section.following(limit).next
                            ?: throw NarrationException(NarrationError.EmptyChapter)
                        Restart(following)
                    } else {
                        val index = request.chapter?.let { narrationStartIndex(it, segments) } ?: 0
                        Restart(Section(request, segments), index)
                    }
                }
            }
            if (session !== current) return
            if (resolved == null) {
                finish(state.value.copy(phase = NarrationPhase.Completed))
                return
            }
            if (request !== resolved.section.start) {
                // Initial empty chapter or an explicit retry at a missing boundary.
                current.cursor = current.enqueue(resolved.section, resolved.index)
                output.begin(current.cursor.passage, state.value.playWhenReady)
                current.retire(0)
            } else {
                initial.section = resolved.section
                initial.passage.index = resolved.index
            }
            current.previous = resolved.previous
            current.afterChapter = false
            current.initialized = true
            current.updateState(playing = false, playWhenReady = state.value.playWhenReady)
            current.ensureSuccessor()
            current.signal()
            val audio = checkNotNull(files)
            for (change in current.changes) {
                while (session === current) {
                    // A decoder may hold a retired file for a while. Do not stall new speech.
                    val expired = current.retired.filter { it.released }
                    if (expired.isNotEmpty()) {
                        withContext(Dispatchers.IO) {
                            expired.forEach { it.releasedFile()?.let(audio::remove) }
                        }
                        current.retired.removeAll(expired.toSet())
                    }
                    if (current.blocked != null) break
                    current.prefetchIfNeeded(limit)
                    val item = current.window.firstOrNull { !it.passage.available }
                        ?: if (current.needsAudio()) current.appendPassage() else null
                    if (item == null) break
                    current.render(item, provider, audio)
                }
            }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (session === current) {
                val fallback = if (current.afterChapter) NarrationError.ChapterUnavailable else NarrationError.Synthesis
                fail((error as? NarrationException)?.reason ?: fallback)
            }
        } finally {
            val pending = current.retired + current.window.map { it.passage }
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

    /** Target 30 wall-clock seconds. Increase headroom for slow voices, cap tiny utterances too. */
    private fun Session.needsAudio(): Boolean {
        val ahead = ahead()
        if (ahead.isEmpty()) return true
        if (!state.value.playWhenReady || ahead.size >= 12) return false
        val target = (30_000 * state.value.speed * (1 + generationRatio)).coerceAtMost(90_000.0)
        return ahead.sumOf { it.durationMs } < target
    }

    private suspend fun Session.render(item: Entry, provider: NarrationEngine, audio: NarrationAudioStore.Session) {
        val text = item.segment.spokenText
        val voice = item.section.start.voice
        val started = TimeSource.Monotonic.markNow()
        try {
            val (file, duration) = withContext(Dispatchers.IO) {
                val result = audio.synthesize(item.index) { provider.synthesize(NarrationRequest(text, voice, it)) }
                result to result.narrationDurationMs(text.length)
            }
            if (session !== this) return
            val ratio = started.elapsedNow().inWholeMilliseconds.toDouble() / duration
            generationRatio = generationRatio * 0.75 + ratio.coerceAtMost(2.0) * 0.25
            // Synthesis duration is unknown until it finishes. Hold an oversized result
            // outside the playable window until the head advances, without making more.
            while (ahead().size > 1 && ahead().sumOf { it.durationMs } + duration > 90_000L) {
                changes.receive()
            }
            item.durationMs = duration
            if (!item.passage.publish(file)) withContext(Dispatchers.IO) { audio.remove(file) }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (session !== this) return
            val reason = (error as? NarrationException)?.reason ?: NarrationError.Synthesis
            if (cursor === item) return fail(reason)
            // A failed placeholder can never become ready. Withdraw it so the ready
            // queue can drain, then report the failure at the unavailable passage.
            blocked = Failure(item, reason)
            output.discardLast()
            retire(window.lastIndex)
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
