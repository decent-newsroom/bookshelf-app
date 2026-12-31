package eu.decentnewsroom.bookshelf.narration

import java.io.File

/** One engine instance per session. The caller owns staging and publishing the output file. */
internal interface NarrationEngine {
    val engineName: String
    val maxInputLength: Int

    suspend fun initialize()
    suspend fun availableVoices(): List<NarrationVoice>
    suspend fun synthesize(request: NarrationRequest): SynthesizedAudio
    suspend fun cancel()
    suspend fun release()
}

internal data class NarrationVoice(val id: String, val languageTag: String)

internal data class NarrationRequest(val text: String, val voice: NarrationVoice, val output: File)

internal data class SynthesizedAudio(val file: File)

internal enum class NarrationError {
    EngineUnavailable, VoicePackUnavailable, NeuralUnavailable, NoOfflineVoices, UnsupportedLanguage,
    Synthesis, Timeout, Storage, Playback, EmptyChapter, ChapterUnavailable,
}

internal class NarrationException(val reason: NarrationError) : Exception(reason.name)
