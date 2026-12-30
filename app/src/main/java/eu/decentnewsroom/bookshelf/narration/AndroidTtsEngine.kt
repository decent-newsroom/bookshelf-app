package eu.decentnewsroom.bookshelf.narration

import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Android only synthesizes files. Media3 owns playback, audio focus and speed. */
internal class AndroidTtsEngine(context: Context) : NarrationEngine {
    private val app = context.applicationContext
    private val mutex = Mutex()
    private val active = AtomicReference<Job?>()
    private var client: TextToSpeech? = null
    private var selectedVoice: NarrationVoice? = null

    override var engineName = ""
        private set
    override val maxInputLength get() = TextToSpeech.getMaxSpeechInputLength()

    override suspend fun initialize() = operation(NarrationError.EngineUnavailable) {
        if (client != null) return@operation
        // Android exposes the configured default, not the identity of the bound service.
        // Request that package explicitly when set, then reject observable changes.
        val requested = Settings.Secure.getString(app.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)
            ?.takeIf { it.isNotBlank() }
        // OnInitListener can run before the TextToSpeech constructor returns.
        val initialized = CompletableDeferred<Int>()
        val listener = TextToSpeech.OnInitListener { initialized.complete(it) }
        val tts = if (requested == null) TextToSpeech(app, listener) else TextToSpeech(app, listener, requested)
        try {
            val status = withTimeoutOrNull(15_000L) { initialized.await() }
                ?: throw NarrationException(NarrationError.Timeout)
            if (status != TextToSpeech.SUCCESS) throw NarrationException(NarrationError.EngineUnavailable)
            val selected = tts.defaultEngine
            if (selected.isNullOrBlank() || (requested != null && selected != requested) ||
                tts.engines.none { it.name == selected }
            ) {
                throw NarrationException(NarrationError.EngineUnavailable)
            }
            engineName = selected
            client = tts
        } finally {
            if (client == null) runCatching { tts.shutdown() }
        }
    }

    override suspend fun availableVoices() = operation(NarrationError.EngineUnavailable) {
        connected().voices.orEmpty().mapNotNull { it.offlineVoice() }
            .distinct()
            .sortedWith(compareBy(NarrationVoice::languageTag, NarrationVoice::id))
            .ifEmpty { throw NarrationException(NarrationError.NoOfflineVoices) }
    }

    override suspend fun synthesize(request: NarrationRequest) = operation(NarrationError.Synthesis) {
        val tts = connected()
        if (request.text.isBlank() || request.text.length > maxInputLength) {
            throw NarrationException(NarrationError.Synthesis)
        }
        // setLanguage could choose a network voice or trigger a voice data download.
        // Select the exact installed voice, which also sets its locale.
        if (selectedVoice != request.voice) {
            val voice = tts.voices.orEmpty().firstOrNull { it.offlineVoice() == request.voice }
                ?: throw NarrationException(NarrationError.UnsupportedLanguage)
            if (tts.setVoice(voice) != TextToSpeech.SUCCESS) {
                throw NarrationException(NarrationError.UnsupportedLanguage)
            }
            selectedVoice = request.voice
        }
        if (tts.voice?.offlineVoice() != request.voice) {
            throw NarrationException(NarrationError.UnsupportedLanguage)
        }
        val listener = Utterance()
        tts.setOnUtteranceProgressListener(listener)
        currentCoroutineContext().ensureActive()
        try {
            val queued = tts.synthesizeToFile(request.text, Bundle(), request.output, listener.id)
            if (queued != TextToSpeech.SUCCESS) throw NarrationException(NarrationError.Synthesis)
            val result = withTimeoutOrNull(60_000L) { listener.result.await() }
                ?: throw NarrationException(NarrationError.Timeout)
            when (result) {
                TextToSpeech.SUCCESS -> Unit
                TextToSpeech.ERROR_NOT_INSTALLED_YET -> throw NarrationException(NarrationError.NoOfflineVoices)
                TextToSpeech.ERROR_OUTPUT -> throw NarrationException(NarrationError.Storage)
                TextToSpeech.ERROR_SERVICE -> throw NarrationException(NarrationError.EngineUnavailable)
                else -> throw NarrationException(NarrationError.Synthesis)
            }
            // A header-only WAV contains no audio to play.
            if (request.output.length() <= 44L) throw NarrationException(NarrationError.Synthesis)
            SynthesizedAudio(request.output)
        } catch (failure: Exception) {
            runCatching { tts.stop() }
            throw failure
        }
    }

    override suspend fun cancel() {
        active.get()?.cancelAndJoin()
    }

    override suspend fun release() = withContext(NonCancellable + Dispatchers.IO) {
        cancel()
        mutex.withLock {
            runCatching { client?.shutdown() }
            client = null
            selectedVoice = null
            engineName = ""
        }
    }

    private fun connected(): TextToSpeech = client?.takeIf { it.defaultEngine == engineName }
        ?: throw NarrationException(NarrationError.EngineUnavailable)

    private suspend fun <T> operation(error: NarrationError, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                active.set(currentCoroutineContext().job)
                try {
                    block()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: NarrationException) {
                    throw failure
                } catch (_: Exception) {
                    throw NarrationException(error)
                } finally {
                    active.set(null)
                }
            }
        }

    private fun Voice.offlineVoice() = installedOfflineVoice(name, locale, isNetworkConnectionRequired, features)

    private class Utterance : UtteranceProgressListener() {
        val id = UUID.randomUUID().toString()
        val result = CompletableDeferred<Int>()

        override fun onStart(utteranceId: String) = Unit
        override fun onDone(utteranceId: String) = finish(utteranceId, TextToSpeech.SUCCESS)
        override fun onStop(utteranceId: String, interrupted: Boolean) = finish(utteranceId, TextToSpeech.ERROR)
        override fun onError(utteranceId: String, errorCode: Int) = finish(utteranceId, errorCode)

        @Deprecated("Required by UtteranceProgressListener")
        override fun onError(utteranceId: String) = finish(utteranceId, TextToSpeech.ERROR)

        private fun finish(utteranceId: String, status: Int) {
            if (utteranceId == id) result.complete(status)
        }
    }
}

internal fun installedOfflineVoice(
    name: String?,
    locale: Locale?,
    requiresNetwork: Boolean,
    features: Set<String>?,
): NarrationVoice? {
    if (requiresNetwork || features == null || TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in features) return null
    if (name.isNullOrBlank() || locale == null || locale.language.isBlank()) return null
    return NarrationVoice(name, locale.toLanguageTag())
}
