package eu.decentnewsroom.bookshelf.narration

import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File

internal class SupertonicEngine(directory: File) :
    SherpaNarrationEngine(directory, SupertonicEngine.ID, SupertonicEngine.speakers, speakerCount = 10, sampleRate = 44_100) {

    override fun configuration(languageTag: String): OfflineTtsConfig {
        fun path(name: String) = File(directory, name).absolutePath
        val model = OfflineTtsSupertonicModelConfig(
            durationPredictor = path("duration_predictor.int8.onnx"),
            textEncoder = path("text_encoder.int8.onnx"),
            vectorEstimator = path("vector_estimator.int8.onnx"),
            vocoder = path("vocoder.int8.onnx"),
            ttsJson = path("tts.json"),
            unicodeIndexer = path("unicode_indexer.bin"),
            voiceStyle = path("voice.bin"),
        )
        return OfflineTtsConfig(
            model = OfflineTtsModelConfig(supertonic = model, numThreads = 2, provider = "cpu"),
        )
    }

    override fun generationLanguage(languageTag: String) = languageTag

    companion object {
        const val ID = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
        private val languages = listOf(
            "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu",
            "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
        )
        // The producer merges the ten style files in lexicographic order into voice.bin.
        private val styles = listOf("F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5")
        private val speakers = buildMap<NarrationVoice, Int> {
            languages.forEach { tag ->
                styles.forEachIndexed { index, name -> put(NarrationVoice(name, tag), index) }
            }
        }
        val voices = speakers.keys.toList()
    }
}
