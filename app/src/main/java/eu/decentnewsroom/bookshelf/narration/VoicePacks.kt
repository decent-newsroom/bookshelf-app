package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.flow.StateFlow

internal interface VoicePackControls {
    val catalogue: List<VoicePack>
    val state: StateFlow<Map<String, VoicePackState>>
    fun install(id: String)
    fun cancel(id: String)
    fun remove(id: String)
}

internal enum class VoicePackPhase { Checking, Available, Downloading, Installing, Installed, Failed, Removing }

internal data class VoicePackState(
    val phase: VoicePackPhase = VoicePackPhase.Checking,
    val downloadedBytes: Long = 0,
    val error: String? = null,
    val inUse: Boolean = false,
)

internal const val ESPEAK = "espeak-ng-data"
// All dependent archives contain the same pinned tree. Only one copy remains on the device.
internal const val ESPEAK_BYTES = 17_991_651L

internal data class PiperModel(val modelFile: String, val sampleRate: Int, val speakerCount: Int)

internal data class VoicePack(
    val id: String,
    val name: String,
    val languages: String,
    val license: String,
    val licenseUrl: String,
    val voices: List<NarrationVoice>,
    val downloadBytes: Long,
    val installedBytes: Long,
    val sha256: String,
    val contentSha256: String,
    val requiredFiles: Set<String>,
    val piper: PiperModel? = null,
) {
    val isPiper get() = piper != null
    val usesEspeak get() = "$ESPEAK/phondata" in requiredFiles
    val url get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$id.tar.bz2"
}

// Listing styles and languages uses static metadata. No network, Android TTS or native model initialization.
internal val neuralVoicePacks = piperVoicePacks + listOf(
    VoicePack(
        id = SupertonicEngine.ID,
        name = "Supertonic 3",
        languages = "31 languages including German, English, French, Japanese and Spanish",
        license = "OpenRAIL-M",
        licenseUrl = "https://huggingface.co/Supertone/supertonic-3/blob/main/LICENSE",
        voices = SupertonicEngine.voices,
        downloadBytes = 128_774_318,
        installedBytes = 145_316_356,
        sha256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427",
        contentSha256 = "d5bd3afd6b8c557f23448288fc4561b2f4c7f947dee9d58e69c72dda03f71d94",
        requiredFiles = setOf(
            "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx",
            "vocoder.int8.onnx", "tts.json", "voice.bin", "unicode_indexer.bin",
        ),
    ),
    VoicePack(
        id = KokoroEngine.ID,
        name = "Kokoro",
        languages = "English, Mandarin, Spanish, French, Hindi, Italian and Brazilian Portuguese",
        license = "Apache 2.0",
        licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
        voices = KokoroEngine.voices,
        downloadBytes = 132_371_493,
        installedBytes = 189_941_937,
        sha256 = "986f8279096a8feeba7debbb229c9d878cb52caed46ad53279b2a0557bf121d7",
        contentSha256 = "91b54e6553eb3f3951f3b6e78d6b178e0b78d92738c3f0d898d031469fa8c292",
        requiredFiles = setOf(
            "model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-zh.txt",
            "date-zh.fst", "number-zh.fst", "phone-zh.fst", "$ESPEAK/phondata",
        ),
    ),
)
