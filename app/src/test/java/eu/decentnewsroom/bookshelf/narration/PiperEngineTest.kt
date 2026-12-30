package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PiperEngineTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val piperPacks = neuralVoicePacks.filter { it.isPiper }

    @Test
    fun eachPiperPackUsesItsOwnModelAndTheCommonPhonemizer() = runBlocking {
        assertTrue(piperPacks.isNotEmpty())
        val shared = temp.newFolder("espeak-ng-data")
        for (pack in piperPacks) {
            val directory = temp.newFolder(pack.id)
            val model = requireNotNull(pack.piper)
            val engine = PiperEngine(directory, pack, shared)
            assertEquals(pack.id, engine.engineName)
            assertEquals(pack.voices, engine.availableVoices())
            val voice = pack.voices.single()
            val generation = engine.generation(voice)
            assertEquals(0, generation.sid)
            // In particular, do not overwrite the native en-gb-x-rp accent with en-GB.
            assertNull(generation.extra)
            val config = engine.configuration(voice.languageTag)
            assertEquals(File(directory, model.modelFile).absolutePath, config.model.vits.model)
            assertEquals(File(directory, "tokens.txt").absolutePath, config.model.vits.tokens)
            assertEquals(shared.absolutePath, config.model.vits.dataDir)
            assertTrue(config.model.vits.lexicon.isEmpty())
        }
        val kokoro = KokoroEngine(temp.newFolder("kokoro"), shared)
        assertEquals(shared.absolutePath, kokoro.configuration("en-US").model.kokoro.dataDir)
    }

    @Test
    fun rejectsForeignVoiceBeforeLoadingNativeCode() {
        val pack = piperPacks.first()
        val engine = PiperEngine(temp.root, pack, temp.root)
        val error = assertThrows(NarrationException::class.java) {
            engine.generation(pack.voices.single().copy(id = "unlisted-voice"))
        }
        assertEquals(NarrationError.UnsupportedLanguage, error.reason)
    }

    @Test
    fun rejectsWrongPackTypeAndUnsafeModelFile() {
        val pack = piperPacks.first()
        val invalid = listOf(
            pack.copy(piper = null),
            pack.copy(piper = PiperModel("../outside.onnx", 22_050, 1)),
            pack.copy(voices = emptyList()),
        )
        for (badPack in invalid) {
            val error = assertThrows(NarrationException::class.java) {
                PiperEngine(temp.root, badPack, temp.root)
            }
            assertEquals(NarrationError.VoicePackUnavailable, error.reason)
        }
    }
}
