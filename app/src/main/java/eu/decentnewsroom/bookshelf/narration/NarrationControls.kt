package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** One reader section with an optional data-only source. Never retain an Activity or reader callbacks. */
internal data class NarrationChapter(
    val publication: ReaderPublicationId,
    val bookTitle: String,
    val chapterTitle: String,
    val occurrence: String,
    val revision: String,
    val language: String?,
    val html: String? = null,
    val document: ReaderChapterDocument? = null,
    val summary: BookSummary? = null,
    val source: NarrationChapterSource? = null,
    val startOffset: Int? = null,
    val startAnchor: NarrationAnchor? = null,
) {
    override fun toString() = "NarrationChapter(occurrence=$occurrence)"
}

internal data class NarrationVoices(val engineName: String, val voices: List<NarrationVoice>)

internal enum class NarrationPhase { Idle, Initializing, Buffering, Playing, Paused, Completed, Failed }

internal data class NarrationState(
    val phase: NarrationPhase = NarrationPhase.Idle,
    val publication: ReaderPublicationId? = null,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val occurrence: String = "",
    val voice: NarrationVoice? = null,
    val engineName: String = "",
    val index: Int = 0,
    val count: Int = 0,
    val speed: Float = 1f,
    val sleepMinutes: Int = 0,
    val error: NarrationError? = null,
    val playWhenReady: Boolean = false,
    val isPreview: Boolean = false,
    val anchor: NarrationAnchor? = null,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val canRetry: Boolean = false,
    val sessionId: String = "",
    val summary: BookSummary? = null,
)

/** A preview carries only a voice. It cannot accidentally expose the current book. */
internal class NarrationStart(val chapter: NarrationChapter?, val engineName: String, val voice: NarrationVoice) {
    private val id = java.util.UUID.randomUUID().toString()
    val bookTitle get() = chapter?.bookTitle ?: "Voice preview"
    val chapterTitle get() = chapter?.chapterTitle ?: voice.id

    fun initialState(speed: Float) = NarrationState(
        phase = NarrationPhase.Initializing,
        sessionId = id,
        publication = chapter?.publication,
        isPreview = chapter == null,
        bookTitle = bookTitle,
        chapterTitle = chapterTitle,
        summary = chapter?.summary,
        occurrence = chapter?.occurrence.orEmpty(),
        voice = voice,
        engineName = engineName,
        speed = speed,
        playWhenReady = true,
    )
}

internal interface NarrationControls {
    val state: StateFlow<NarrationState>
    val voicePacks: VoicePackControls
    val bookmarks: NarrationBookmarks
    fun retry()
    fun preview(engineName: String, voice: NarrationVoice)
    fun stopPreview()
    suspend fun discoverVoices(): NarrationVoices
    fun start(chapter: NarrationChapter, engineName: String, voice: NarrationVoice)
    fun pause()
    fun resume()
    fun stop()
    fun next()
    fun previous()
    fun setSpeed(speed: Float)
    fun setSleepTimer(minutes: Int)
}

/** The picker can be dismissed without touching playback or sending chapter text to an engine. */
internal suspend fun discoverNarrationVoices(factory: () -> NarrationEngine): NarrationVoices =
    withContext(Dispatchers.IO) {
        try {
            val engine = factory()
            try {
                engine.initialize()
                val voices = engine.availableVoices()
                if (voices.isEmpty()) throw NarrationException(NarrationError.NoOfflineVoices)
                NarrationVoices(engine.engineName, voices)
            } finally {
                withContext(NonCancellable) { engine.release() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: NarrationException) {
            throw error
        } catch (_: Exception) {
            throw NarrationException(NarrationError.EngineUnavailable)
        }
    }
