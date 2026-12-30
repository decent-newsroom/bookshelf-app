package eu.decentnewsroom.bookshelf.narration

import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.io.File

internal class KokoroEngine(
    directory: File,
    private val phonemeData: File = File(directory.parentFile, ESPEAK),
) : SherpaNarrationEngine(directory, KokoroEngine.ID, KokoroEngine.speakers, speakerCount = 54, sampleRate = 24_000) {

    override fun configuration(languageTag: String): OfflineTtsConfig {
        fun path(name: String) = File(directory, name).absolutePath
        val mandarin = languageTag == "zh-CN"
        val model = OfflineTtsKokoroModelConfig(
            model = path("model.int8.onnx"),
            voices = path("voices.bin"),
            tokens = path("tokens.txt"),
            dataDir = phonemeData.absolutePath,
            lexicon = path("lexicon-zh.txt"),
            lang = generationLanguage(languageTag),
        )
        return OfflineTtsConfig(
            model = OfflineTtsModelConfig(kokoro = model, numThreads = 2, provider = "cpu"),
            // These rules spell numbers, dates and phone numbers in Chinese.
            ruleFsts = if (mandarin) {
                listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst").joinToString(",") { path(it) }
            } else "",
        )
    }

    override fun generationLanguage(languageTag: String): String = when (languageTag) {
        // Sherpa applies the Chinese lexicon to Han characters before invoking eSpeak.
        // Use the pack's default en-us for embedded Latin text in Mandarin prose.
        "zh-CN", "en-US" -> "en-us"
        "en-GB" -> "en-gb"
        "pt-BR" -> "pt-br"
        else -> languageTag.substringBefore('-')
    }

    companion object {
        const val ID = "kokoro-int8-multi-lang-v1_0"

        // IDs from the pinned model's id2speaker metadata. Do not derive IDs from picker order.
        private val speakers = buildMap<NarrationVoice, Int> {
            fun addGroup(first: Int, languageTag: String, vararg names: String) {
                names.forEachIndexed { index, name -> put(NarrationVoice(name, languageTag), first + index) }
            }
            addGroup(0, "en-US", "Alloy", "Aoede", "Bella", "Heart", "Jessica", "Kore", "Nicole",
                "Nova", "River", "Sarah", "Sky", "Adam", "Echo", "Eric", "Fenrir", "Liam", "Michael",
                "Onyx", "Puck", "Santa")
            addGroup(20, "en-GB", "Alice", "Emma", "Isabella", "Lily", "Daniel", "Fable", "George", "Lewis")
            addGroup(28, "es-ES", "Dora", "Alex")
            addGroup(30, "fr-FR", "Siwis")
            addGroup(31, "hi-IN", "Alpha", "Beta", "Omega", "Psi")
            addGroup(35, "it-IT", "Sara", "Nicola")
            // 37–41 are Japanese. This frontend would read kanji as Mandarin.
            addGroup(42, "pt-BR", "Dora", "Alex", "Santa")
            addGroup(45, "zh-CN", "Xiaobei", "Xiaoni", "Xiaoxiao", "Xiaoyi", "Yunjian", "Yunxi", "Yunxia", "Yunyang")
            addGroup(53, "es-ES", "Santa")
        }
        val voices = speakers.keys.toList()
    }
}
