package eu.decentnewsroom.bookshelf.ui.settings

/** Descriptions for the notices bundled under assets/narration. Keep the upstream terms intact. */
internal enum class LicenseNotice(
    val title: String,
    val terms: String,
    val description: String,
    val project: String,
    val asset: String,
    val voiceModel: Boolean = false,
) {
    Sherpa(
        "Sherpa-ONNX 1.13.8", "Apache License 2.0",
        "Sherpa-ONNX turns text into speech using voice models that run on the device.",
        "https://github.com/k2-fsa/sherpa-onnx/tree/v1.13.8",
        "Sherpa-ONNX-LICENSE.txt",
    ),
    Onnx(
        "ONNX Runtime 1.28.2", "MIT License",
        "Microsoft’s ONNX Runtime runs the neural networks that generate speech.",
        "https://github.com/microsoft/onnxruntime/tree/v1.28.2",
        "ONNX-Runtime-LICENSE.txt",
    ),
    Phonemize(
        "Piper Phonemize", "MIT License",
        "Piper Phonemize breaks written words into the individual sounds a voice model needs.",
        "https://github.com/csukuangfj/piper-phonemize/tree/f3ff95afc03640bc1399e113e83361192a2fafb4",
        "Piper-Phonemize-LICENSE.txt",
    ),
    Espeak(
        "eSpeak NG", "GNU General Public License v3",
        "eSpeak NG provides pronunciation rules and dictionaries for different languages.",
        "https://github.com/csukuangfj/espeak-ng/tree/ed530aa113046142eb5115cf2fc9157854d0ffe1",
        "eSpeak-NG-COPYING.txt",
    ),
    Piper(
        "Piper voices", "Credits and terms for each voice",
        "Sherpa-ONNX provides compact versions of these Piper voices. The terms vary by voice. " +
            "Some voice descriptions only specify the license for the training data.",
        "https://huggingface.co/rhasspy/piper-voices",
        "Piper-voices.txt", voiceModel = true,
    ),
    Supertonic(
        "Supertonic 3", "OpenRAIL-M",
        "Supertone’s multilingual voice model uses the terms below. Attachment A lists restrictions on use. " +
            "The sample code has a separate license in the original archive.",
        "https://huggingface.co/Supertone/supertonic-3",
        "Supertonic-3-LICENSE.txt", voiceModel = true,
    ),
    Kokoro(
        "Kokoro-82M", "Apache License 2.0",
        "Kokoro-82M is a multilingual voice model by hexgrad. The original model archive includes the Apache License shown below.",
        "https://huggingface.co/hexgrad/Kokoro-82M",
        "Sherpa-ONNX-LICENSE.txt", voiceModel = true,
    ),
}

internal const val MODEL_RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models"
internal val noticeUrl = Regex("""https?://[^\s<>"]+""")

/** Join hard-wrapped lines for phone displays, keeping the numbered terms and lettered clauses separate. */
internal fun licenseParagraphs(document: String): List<String> =
    document.trim().replace("\r\n", "\n")
        .split(Regex("""\n\s*\n|\n(?=\([a-z]\))"""))
        .map { paragraph -> paragraph.lineSequence().joinToString(" ") { it.trim() } }

internal data class VoiceCredit(
    val title: String,
    val modelCard: String,
    val source: String,
    val attribution: List<String>,
)

internal fun piperCredits(document: String): List<VoiceCredit> =
    document.trim().replace("\r\n", "\n").split(Regex("""\n\s*\n""")).mapNotNull { paragraph ->
        // The introduction and collection links are presented separately from the per-voice credits.
        val lines = paragraph.lines()
        if (lines.size < 3 || !noticeUrl.matches(lines[1]) || !noticeUrl.matches(lines[2])) return@mapNotNull null
        VoiceCredit(lines[0], lines[1], lines[2], lines.drop(3))
    }
