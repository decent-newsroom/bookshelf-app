package eu.decentnewsroom.bookshelf.narration

import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/** One VITS voice per download. Sherpa selects the eSpeak language from the model metadata. */
internal class PiperEngine private constructor(
    directory: File,
    pack: VoicePack,
    private val phonemeData: File,
    private val model: PiperModel,
) : SherpaNarrationEngine(
    directory = directory,
    engineName = pack.id,
    speakers = mapOf(pack.voices.single() to 0),
    speakerCount = model.speakerCount,
    sampleRate = model.sampleRate,
) {
    constructor(directory: File, pack: VoicePack, phonemeData: File) : this(
        directory, pack, phonemeData,
        pack.piper?.takeIf {
            pack.voices.size == 1 && it.speakerCount in 0..1 && it.sampleRate > 0 &&
                it.modelFile == File(it.modelFile).name && it.modelFile.endsWith(".onnx")
        } ?: throw NarrationException(NarrationError.VoicePackUnavailable),
    )

    override fun configuration(languageTag: String): OfflineTtsConfig {
        val vits = OfflineTtsVitsModelConfig(
            model = File(directory, model.modelFile).absolutePath,
            tokens = File(directory, "tokens.txt").absolutePath,
            // Sherpa initializes eSpeak once per process, shared with other Piper and Kokoro voices.
            dataDir = phonemeData.absolutePath,
        )
        return OfflineTtsConfig(model = OfflineTtsModelConfig(vits = vits, numThreads = 2, provider = "cpu"))
    }
}
