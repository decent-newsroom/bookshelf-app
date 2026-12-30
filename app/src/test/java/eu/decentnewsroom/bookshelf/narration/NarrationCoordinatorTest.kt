package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterBlock
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterPart
import eu.decentnewsroom.bookshelf.data.rendering.ReaderStyledText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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
        coordinator.start(chapter("Retry me"))
        requests.receive().finish()
        awaitReady(0)
        assertNull(state.value.error)
        coordinator.stop()
        awaitCleanup()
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
        fun finish() { result.complete(Unit) }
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
            request.output.writeText("audio")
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
            items.add(first)
        }
        override fun append(next: NarrationPassage) { items.add(next) }
        override fun advance() { advances++ }
        override fun discardFirst() { items.removeAt(0) }
        override fun clear() { items.clear() }
    }
}
