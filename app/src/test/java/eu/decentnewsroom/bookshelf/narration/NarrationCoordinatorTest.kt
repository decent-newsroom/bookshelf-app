package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterBlock
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterPart
import eu.decentnewsroom.bookshelf.data.rendering.ReaderStyledText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NarrationCoordinatorTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun previewReplacesTheChapterWithASampleAndHasNoBookMetadata() = exercise {
        coordinator.start(chapter("Private chapter"))
        requests.receive().finish()
        awaitReady(0)
        coordinator.start(NarrationStart(null, "engine", voice))
        val sample = requests.receive()
        assertTrue(state.value.isPreview)
        assertNull(state.value.publication)
        assertNull(state.value.summary)
        assertEquals("Voice preview", state.value.bookTitle)
        assertEquals(voicePreviewText(java.util.Locale.US), sample.text)
        sample.finish()
        awaitReady(0)
        observe(0, playing = true)
        assertNull(state.value.anchor)
        observe(0, ended = true)
        assertEquals(NarrationPhase.Completed, state.value.phase)
        coordinator.start(chapter("Continue"))
        assertFalse(state.value.isPreview)
        assertEquals("Continue", requests.receive().text)
    }

    @Test
    fun lookaheadAndBufferingDoNotResumeAPausedPlayerOrEndTheChapter() = exercise {
        coordinator.start(chapter("One", "Two", "Three", "Four"))
        val first = requests.receive()
        assertEquals("One", first.text)
        assertEquals(listOf(0, 1), output.indices())
        first.finish()
        val second = requests.receive()
        val playing = output.item(0)
        val file = playing.acquire()
        try {
            assertTrue(store.isNarrationFile(file))
            observe(0, playing = true)
            assertEquals(NarrationPhase.Playing, state.value.phase)
            observe(0, ended = true)
            assertEquals(1, output.advances)
            assertEquals(NarrationPhase.Buffering, state.value.phase)
            observe(1, playWhenReady = false)
            assertEquals(NarrationPhase.Paused, state.value.phase)
            second.finish()
            val third = requests.receive()
            assertEquals("Three", third.text)
            assertEquals(listOf(true), output.starts)
            assertFalse(state.value.playWhenReady)
            assertEquals(listOf(0, 1, 2), output.indices())
            third.finish()
            awaitReady(2)
            assertTrue(requests.tryReceive().isFailure)
            observe(2, playing = true)
            assertEquals(listOf(1, 2, 3), output.indices())
            assertTrue(file.exists())
        } finally {
            playing.release()
        }
        val fourth = requests.receive()
        assertFalse(file.exists())
        fourth.finish()
        awaitReady(3)
        observe(3, playing = true)
        observe(3, ended = true)
        assertEquals(NarrationPhase.Completed, state.value.phase)
        assertFalse(coordinator.active)
        assertTrue(output.items.isEmpty())
        awaitCleanup()
    }

    @Test
    fun skipDuringSynthesisAndPreviousKeepPauseIntentAndRejectOldCallbacks() = exercise {
        coordinator.start(chapter("One", "Two", "Three"), playWhenReady = false)
        val first = requests.receive()
        val obsolete = output.item(0)
        coordinator.setSleepTimer(15)
        coordinator.next()
        val next = requests.receive()
        assertEquals("Two", next.text)
        first.finish()
        coordinator.observe(obsolete.mediaId, playing = true, playWhenReady = true, ended = true)
        assertFalse(obsolete.available)
        assertEquals(1, state.value.index)
        assertEquals(NarrationPhase.Paused, state.value.phase)
        coordinator.previous()
        assertEquals("One", requests.receive().text)
        assertEquals(listOf(false, false, false), output.starts)
        assertEquals(15, state.value.sleepMinutes)
        coordinator.stop()
        assertEquals(NarrationPhase.Idle, state.value.phase)
        assertEquals(0, state.value.sleepMinutes)
        awaitCleanup()
    }

    @Test
    fun replacingAnActiveSessionDiscardsOldQueueAndTimer() = exercise {
        coordinator.start(chapter("Old"))
        requests.receive().finish()
        awaitReady(0)
        val old = output.item(0)
        val file = old.acquire()
        try {
            coordinator.setSleepTimer(5)
            coordinator.start(chapter("New"))
            assertEquals("New", requests.receive().text)
            assertEquals(0, state.value.sleepMinutes)
            assertNotEquals(old.mediaId, output.item(0).mediaId)
            coordinator.observe(old.mediaId, false, true, true)
            assertEquals(NarrationPhase.Buffering, state.value.phase)
            assertTrue(file.exists())
        } finally {
            old.release()
        }
        coordinator.stop()
        awaitCleanup()
    }

    @Test
    fun rejectChangedProviderUnavailableVoiceAndEmptyContentBeforeSynthesis() = exercise {
        val content = chapter("Private").chapter
        coordinator.start(NarrationStart(content, "different.engine", voice))
        assertEquals(NarrationError.EngineUnavailable, failure())
        coordinator.start(NarrationStart(content, "engine", voice.copy(id = "missing")))
        assertEquals(NarrationError.UnsupportedLanguage, failure())
        coordinator.start(chapter())
        assertEquals(NarrationError.EmptyChapter, failure())
        assertTrue(requests.tryReceive().isFailure)
        assertTrue(output.items.isEmpty())
    }

    @Test
    fun failedSynthesisWithdrawsThePendingSourceAndAllowsRetry() = exercise {
        coordinator.start(chapter("Retry me"))
        val failed = output.item(0)
        requests.receive().result.completeExceptionally(NarrationException(NarrationError.Timeout))
        assertEquals(NarrationError.Timeout, failure())
        assertFalse(failed.available)
        assertTrue(output.items.isEmpty())
        assertTrue(state.value.canRetry)
        coordinator.retry()
        requests.receive().finish()
        awaitReady(0)
        assertNull(state.value.error)
        coordinator.stop()
        awaitCleanup()
    }

    @Test
    fun lookaheadUsesRenderedDurationAndReactsToSpeedChanges() = exercise {
        coordinator.start(chapter("A", "B", "C", "D", "E", "F", "G", "H"))
        // The current passage plus 32s ahead.
        repeat(3) { requests.receive().finish(seconds = 16) }
        awaitReady(2)
        assertEquals(listOf(0, 1, 2), output.indices())
        state.value = state.value.copy(speed = 2f)
        coordinator.speedChanged()
        repeat(2) { requests.receive().finish(seconds = 16) }
        awaitReady(4)
        assertEquals(listOf(0, 1, 2, 3, 4), output.indices())
        state.value = state.value.copy(speed = 3f)
        coordinator.speedChanged()
        requests.receive().finish(seconds = 16)
        requests.receive().finish(seconds = 16)
        // Publishing G immediately would put 96 seconds ahead of the current passage.
        assertFalse(output.item(6).available)
        observe(1, playing = true)
        awaitReady(6)
        assertEquals(1, state.value.index)
    }

    @Test
    fun tinyUtterancesHaveAnIndependentQueueLimit() = exercise {
        coordinator.start(chapter(*Array(40) { "Line $it" }))
        repeat(13) { requests.receive().finish() }
        awaitReady(12)
        assertEquals(13, output.items.size)
        assertTrue(requests.tryReceive().isFailure)
        observe(1, playing = true)
        assertEquals("Line 13", requests.receive().text)
    }

    @Test
    fun startingOffsetAndPrefetchDoNotCreateListenedAnchors() = exercise {
        val source = object : NarrationChapterSource {
            override suspend fun next(chapter: NarrationChapter) = when (chapter.occurrence) {
                "Start" -> section("Illustrations", source = this)
                "Illustrations" -> section("Next", "B")
                "Next" -> section("End", "C")
                else -> null
            }
        }
        val start = section("Start", "Skipped", "A", source = source).copy(startOffset = 7)
        coordinator.start(NarrationStart(start, "engine", voice))
        val sessionId = state.value.sessionId
        coordinator.setSleepTimer(20)
        val first = requests.receive()
        assertEquals("A", first.text)
        assertEquals(1, state.value.index)
        assertNull(state.value.anchor)
        first.finish()
        val second = requests.receive()
        assertEquals("B", second.text)
        second.finish()
        awaitReady(0)
        assertEquals("Start", state.value.occurrence)
        assertTrue(state.value.hasNext)
        assertNull(state.value.anchor)
        observe(1, playing = true)
        assertEquals(7, state.value.anchor?.start)
        assertEquals("Start", state.value.anchor?.occurrence)
        observe(1, playWhenReady = false)
        assertEquals("Start", state.value.anchor?.occurrence)
        observe(0, playWhenReady = false)
        assertNull(state.value.anchor)
        assertTrue(state.value.hasPrevious)
        observe(0, playing = true)
        assertEquals("Next", state.value.chapterTitle)
        assertEquals("Next", state.value.anchor?.occurrence)
        val last = requests.receive()
        assertEquals("C", last.text)
        last.finish()
        val finalItem = output.items.last()
        while (!finalItem.available) delay(1)
        coordinator.observe(finalItem.mediaId, playing = true, playWhenReady = true, ended = false)
        assertEquals("End", state.value.anchor?.occurrence)
        assertEquals(20, state.value.sleepMinutes)
        assertEquals(sessionId, state.value.sessionId)
        assertEquals(listOf(true), output.starts)
        coordinator.observe(finalItem.mediaId, playing = false, playWhenReady = true, ended = true)
        state.first { it.phase == NarrationPhase.Completed }
        assertEquals(0, state.value.sleepMinutes)
        awaitCleanup()
    }

    @Test
    fun delayedChapterDoesNotCompleteOrResumeThePlayerAndPreviousCrossesTheBoundary() = exercise {
        val chapter = CompletableDeferred<NarrationChapter>()
        val start = section("Start", "A", source = NarrationChapterSource {
            if (it.occurrence == "Start") chapter.await() else null
        })
        coordinator.start(NarrationStart(start, "engine", voice))
        requests.receive().finish()
        awaitReady(0)
        observe(0, ended = true)
        assertEquals(NarrationPhase.Buffering, state.value.phase)
        observe(0, playWhenReady = false, ended = true)
        chapter.complete(section("Next", "B"))
        requests.receive().finish()
        val next = output.items.last()
        while (!next.available) delay(1)
        assertEquals(1, output.advances)
        assertEquals(NarrationPhase.Paused, state.value.phase)
        assertEquals("Start", state.value.chapterTitle)
        coordinator.observe(next.mediaId, playing = false, playWhenReady = false, ended = false)
        assertTrue(state.value.hasPrevious)
        coordinator.previous()
        assertEquals("A", requests.receive().text)
        assertEquals(listOf(true, false), output.starts)
        assertEquals(NarrationPhase.Paused, state.value.phase)
    }

    @Test
    fun retryAtMissingBoundaryFetchesAgainWithoutReplayingTheLastPassage() = exercise {
        var attempts = 0
        val source = NarrationChapterSource {
            if (it.occurrence != "Start") return@NarrationChapterSource null
            if (++attempts == 1) throw NarrationException(NarrationError.ChapterUnavailable)
            section("Recovered", "B")
        }
        coordinator.start(NarrationStart(section("Start", "A", source = source), "engine", voice))
        requests.receive().finish()
        awaitReady(0)
        observe(0, playing = true)
        assertEquals(NarrationPhase.Playing, state.value.phase)
        observe(0, ended = true)
        assertEquals(NarrationError.ChapterUnavailable, failure())
        assertTrue(state.value.canRetry)
        coordinator.retry()
        assertEquals("B", requests.receive().text)
        assertEquals(2, attempts)
        assertEquals("Recovered", state.value.chapterTitle)
        assertFalse(state.value.canRetry)
        assertEquals(1, output.items.size)
    }

    @Test
    fun latePrefetchFromReplacedSessionCannotEnterNewPlaylist() = exercise {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val source = NarrationChapterSource {
            started.complete(Unit)
            withContext(NonCancellable) {
                release.await()
                returned.complete(Unit)
                section("Obsolete", "Discard")
            }
        }
        coordinator.start(NarrationStart(section("Start", "A", source = source), "engine", voice))
        try {
            requests.receive().finish()
            started.await()
            coordinator.start(chapter("Replacement"))
        } finally {
            release.complete(Unit)
        }
        returned.await()
        val next = requests.receive()
        assertEquals("Replacement", next.text)
        next.finish()
        awaitReady(0)
        assertEquals(1, output.items.size)
        assertTrue(requests.tryReceive().isFailure)
        observe(0, ended = true)
        awaitCleanup()
    }

    @Test
    fun futureSynthesisErrorWaitsForItsTurnAndPlaybackFailureRetriesAtSamePosition() = exercise {
        coordinator.start(chapter("A", "B"))
        requests.receive().finish()
        requests.receive().result.completeExceptionally(NarrationException(NarrationError.Timeout))
        observe(0, playing = true)
        while (output.items.size > 1) delay(1)
        assertEquals(NarrationPhase.Playing, state.value.phase)
        observe(0, ended = true)
        assertEquals(NarrationError.Timeout, failure())
        coordinator.retry()
        assertEquals("B", requests.receive().text)
        coordinator.fail(NarrationError.Playback)
        assertTrue(state.value.canRetry)
        coordinator.retry()
        assertEquals("B", requests.receive().text)
        coordinator.stop()
        coordinator.retry()
        assertFalse(coordinator.active)
    }

    @Test
    fun cyclicEmptyChapterSourceFailsInsteadOfLooping() = exercise {
        val source = NarrationChapterSource { section("Again") }
        coordinator.start(NarrationStart(section("Empty", source = source), "engine", voice))
        assertEquals(NarrationError.ChapterUnavailable, failure())
        assertTrue(requests.tryReceive().isFailure)
    }

    @Test
    fun prefetchCannotSendADifferentPublicationToTheApprovedVoice() = exercise {
        val source = NarrationChapterSource {
            section("Wrong", "Private").copy(publication = ReaderPublicationId.LocalEpub("other"))
        }
        coordinator.start(NarrationStart(section("Start", "A", source = source), "engine", voice))
        requests.receive().finish()
        awaitReady(0)
        observe(0, ended = true)
        assertEquals(NarrationError.ChapterUnavailable, failure())
        assertTrue(requests.tryReceive().isFailure)
    }

    private val voice = NarrationVoice("voice", "en-US")
    private val output = Output()
    private val store by lazy { NarrationAudioStore(folder.root) }
    private val requests = Channel<Utterance>(Channel.UNLIMITED)
    private val state = MutableStateFlow(NarrationState())
    private lateinit var coordinator: NarrationCoordinator

    private fun exercise(block: suspend () -> Unit) = runBlocking {
        withTimeout(5_000) {
            coordinator = NarrationCoordinator(this, output, store, { Engine() }, state)
            try {
                block()
            } finally {
                coordinator.stop()
            }
        }
    }

    private fun observe(index: Int, playing: Boolean = false, playWhenReady: Boolean = true, ended: Boolean = false) =
        coordinator.observe(output.item(index).mediaId, playing, playWhenReady, ended)

    private suspend fun failure() = state.first { it.phase == NarrationPhase.Failed }.error

    private suspend fun awaitReady(index: Int) {
        while (!output.item(index).available) delay(1)
    }

    private suspend fun awaitCleanup() {
        while (folder.root.resolve("narration").listFiles().orEmpty().isNotEmpty()) delay(1)
    }

    private fun section(name: String, vararg text: String, source: NarrationChapterSource? = null) =
        checkNotNull(chapter(*text).chapter).copy(chapterTitle = name, occurrence = name, source = source)

    private fun chapter(vararg paragraphs: String): NarrationStart {
        var offset = 0
        val blocks = paragraphs.mapIndexed { i, text ->
            ReaderChapterBlock("p$i", offset, ReaderChapterPart.Text(ReaderStyledText(text))).also { offset += text.length }
        }
        val chapter = NarrationChapter(
            ReaderPublicationId.LocalEpub("id"), "Book", "Chapter", "occurrence", "revision", "en",
            document = ReaderChapterDocument(blocks, emptyMap()),
        )
        return NarrationStart(chapter, "engine", voice)
    }

    private class Utterance(val text: String) {
        val result = CompletableDeferred<Unit>()
        var seconds = 0
        fun finish(seconds: Int = 0) {
            this.seconds = seconds
            result.complete(Unit)
        }
    }

    private inner class Engine : NarrationEngine {
        override val engineName = "engine"
        override val maxInputLength = 500
        override suspend fun initialize() = Unit
        override suspend fun availableVoices() = listOf(voice)
        override suspend fun synthesize(request: NarrationRequest): SynthesizedAudio {
            val utterance = Utterance(request.text)
            requests.send(utterance)
            utterance.result.await()
            if (utterance.seconds == 0) {
                request.output.writeText("audio")
            } else {
                val size = utterance.seconds * 8000
                val wav = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
                    .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                    .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(8000).putShort(1).putShort(8)
                    .put("data".toByteArray()).putInt(size)
                request.output.writeBytes(wav.array())
            }
            return SynthesizedAudio(request.output)
        }
        override suspend fun cancel() = Unit
        override suspend fun release() = Unit
    }

    private class Output : NarrationOutput {
        val items = mutableListOf<NarrationPassage>()
        val starts = mutableListOf<Boolean>()
        var advances = 0
        fun item(index: Int) = items.single { it.index == index }
        fun indices() = items.map { it.index }
        override fun begin(first: NarrationPassage, playWhenReady: Boolean) {
            starts.add(playWhenReady)
            items.clear()
            items.add(first)
        }
        override fun append(next: NarrationPassage) { items.add(next) }
        override fun advance() { advances++ }
        override fun discardFirst() { items.removeAt(0) }
        override fun discardLast() { items.removeAt(items.lastIndex) }
        override fun clear() { items.clear() }
    }
}
