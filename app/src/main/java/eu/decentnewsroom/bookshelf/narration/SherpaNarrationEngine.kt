package eu.decentnewsroom.bookshelf.narration

import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** The pack owner verifies the installed files and leases the native runtime to one session. */
internal abstract class SherpaNarrationEngine(
    protected val directory: File,
    final override val engineName: String,
    private val speakers: Map<NarrationVoice, Int>,
    private val speakerCount: Int,
    private val sampleRate: Int,
) : NarrationEngine {
    // Keep individual CPU calls short. Sherpa also splits at model-specific phoneme limits.
    final override val maxInputLength = 120
    private val mutex = Mutex()
    private val running = AtomicReference<Job?>()
    private var initialized = false
    private var runtime: OfflineTts? = null
    private var language: String? = null

    internal abstract fun configuration(languageTag: String): OfflineTtsConfig
    // Single-language models use their embedded phonemizer settings.
    protected open fun generationLanguage(languageTag: String): String? = null

    final override suspend fun initialize() = operation(NarrationError.NeuralUnavailable) {
        if (!directory.isDirectory) throw NarrationException(NarrationError.VoicePackUnavailable)
        initialized = true
    }

    final override suspend fun availableVoices() = speakers.keys.toList()

    internal fun generation(voice: NarrationVoice): GenerationConfig {
        val speaker = speakers[voice] ?: throw NarrationException(NarrationError.UnsupportedLanguage)
        return GenerationConfig(
            sid = speaker,
            extra = generationLanguage(voice.languageTag)?.let { mapOf("lang" to it) },
            referenceText = "",
        )
    }

    final override suspend fun synthesize(request: NarrationRequest) = operation(NarrationError.Synthesis) {
        if (!initialized) throw NarrationException(NarrationError.NeuralUnavailable)
        if (request.text.isBlank() || request.text.length > maxInputLength) {
            throw NarrationException(NarrationError.Synthesis)
        }
        val options = generation(request.voice)
        // Language-specific normalization rules are fixed at native model construction.
        val model = modelFor(request.voice.languageTag)
        val job = currentCoroutineContext().job
        job.ensureActive()
        val text = sherpaInput(request.text)
        val audio = if (text.none { it.isLetterOrDigit() }) {
            // Punctuation or an emoji alone can otherwise make an engine return no audio.
            GeneratedAudio(FloatArray(sampleRate / 5), sampleRate)
        } else {
            model.generateWithConfigAndCallback(text, options, ContinueSynthesis(job))
        }
        job.ensureActive()
        if (audio.sampleRate != sampleRate || audio.samples.isEmpty() || audio.samples.any { !it.isFinite() }) {
            throw NarrationException(NarrationError.Synthesis)
        }
        if (!audio.save(request.output.absolutePath) || request.output.length() <= 44L) {
            throw NarrationException(NarrationError.Storage)
        }
        job.ensureActive()
        SynthesizedAudio(request.output)
    }

    private fun modelFor(languageTag: String): OfflineTts {
        runtime?.let { if (language == languageTag) return it }
        closeModel()
        try {
            val model = OfflineTts(config = configuration(languageTag))
            try {
                if (model.numSpeakers() != speakerCount || model.sampleRate() != sampleRate) {
                    throw NarrationException(NarrationError.NeuralUnavailable)
                }
                runtime = model
                language = languageTag
                return model
            } finally {
                if (runtime == null) model.release()
            }
        } catch (_: Exception) {
            throw NarrationException(NarrationError.NeuralUnavailable)
        }
    }

    final override suspend fun cancel() {
        running.get()?.cancelAndJoin()
    }

    final override suspend fun release() = withContext(NonCancellable + Dispatchers.IO) {
        cancel()
        mutex.withLock {
            initialized = false
            closeModel()
        }
    }

    private fun closeModel() {
        runtime?.release()
        runtime = null
        language = null
    }

    private suspend fun <T> operation(reason: NarrationError, action: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                running.set(currentCoroutineContext().job)
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: NarrationException) {
                    throw failure
                } catch (_: LinkageError) {
                    throw NarrationException(NarrationError.NeuralUnavailable)
                } catch (_: Exception) {
                    throw NarrationException(reason)
                } finally {
                    running.set(null)
                }
            }
        }
}

// Sherpa 1.13.8 looks up invoke(float[]): Integer directly through JNI. Keep that
// boxed overload explicit alongside the erased Function1 method used by Kotlin.
internal class ContinueSynthesis(private val job: Job) : (Any?) -> Int {
    override fun invoke(samples: Any?): Int = if (job.isActive) 1 else 0

    @Suppress("unused")
    fun invoke(samples: FloatArray): Int? = invoke(samples as Any?)
}

/** JNI modified UTF-8 represents NUL and surrogate pairs differently from the native UTF-8 frontend. */
internal fun sherpaInput(text: String): String = buildString(text.length) {
    for (char in text) append(if (char == '\u0000' || char.isSurrogate()) ' ' else char)
}
