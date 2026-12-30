package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SherpaNarrationEngineTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun kokoroUsesPackSpeakerIdsDespiteOmittedAndNoncontiguousVoices() {
        val engine = KokoroEngine(temp.root)
        val ids = KokoroEngine.voices.map { engine.generation(it).sid }
        assertEquals((0..36).toList() + (42..53).toList(), ids)
        assertEquals(19, engine.generation(NarrationVoice("Santa", "en-US")).sid)
        assertEquals(44, engine.generation(NarrationVoice("Santa", "pt-BR")).sid)
        assertEquals(53, engine.generation(NarrationVoice("Santa", "es-ES")).sid)
        assertEquals(45, engine.generation(NarrationVoice("Xiaobei", "zh-CN")).sid)
        assertFalse(KokoroEngine.voices.any { it.languageTag.startsWith("ja") })
    }

    @Test
    fun kokoroChoosesPhonemizerAndLimitsMandarinNumberRulesToMandarin() {
        val engine = KokoroEngine(temp.root)
        val british = engine.generation(NarrationVoice("Emma", "en-GB"))
        assertEquals("en-gb", british.extra?.get("lang"))
        assertEquals("hi", engine.generation(NarrationVoice("Alpha", "hi-IN")).extra?.get("lang"))
        assertEquals("pt-br", engine.generation(NarrationVoice("Dora", "pt-BR")).extra?.get("lang"))
        assertTrue(engine.configuration("es-ES").ruleFsts.isEmpty())
        val chinese = engine.configuration("zh-CN")
        assertEquals("lexicon-zh.txt", File(chinese.model.kokoro.lexicon).name)
        assertEquals("model.int8.onnx", File(chinese.model.kokoro.model).name)
        assertEquals(listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst"),
            chinese.ruleFsts.split(',').map { File(it).name })
    }

    @Test
    fun supertonicProvidesEveryStyleWithAnExplicitLanguageAndNormalSpeed() {
        val engine = SupertonicEngine(temp.root)
        val byLanguage = SupertonicEngine.voices.groupBy { it.languageTag }
        assertEquals(31, byLanguage.size)
        assertTrue("ja" in byLanguage && "de" in byLanguage && "ar" in byLanguage)
        assertFalse("zh" in byLanguage)
        for ((language, voices) in byLanguage) {
            val configurations = voices.map(engine::generation)
            assertEquals((0..9).toList(), configurations.map { it.sid })
            assertTrue(configurations.all { it.extra?.get("lang") == language && it.speed == 1f })
        }
        assertEquals(9, engine.generation(NarrationVoice("M5", "ja")).sid)
        val model = engine.configuration("ja").model
        assertEquals("cpu", model.provider)
        assertEquals("voice.bin", File(model.supertonic.voiceStyle).name)
    }

    @Test
    fun unsupportedPairDoesNotSilentlyUseSpeakerZero() {
        val engine = KokoroEngine(temp.root)
        val error = assertThrows(NarrationException::class.java) {
            engine.generation(NarrationVoice("Emma", "en-US"))
        }
        assertEquals(NarrationError.UnsupportedLanguage, error.reason)
    }

    @Test
    fun missingPackFailsBeforeLoadingNativeCode() = runBlocking {
        val engine = SupertonicEngine(File(temp.root, "absent"))
        val failure = runCatching { engine.initialize() }.exceptionOrNull()
        assertEquals(NarrationError.VoicePackUnavailable, (failure as NarrationException).reason)
        engine.release()
    }

    @Test
    fun callbackMatchesNativeInvocationAndSignalsCancellation() {
        val job = Job()
        val callback = ContinueSynthesis(job)
        val method = callback.javaClass.getMethod("invoke", FloatArray::class.java)
        assertEquals(Int::class.javaObjectType, method.returnType)
        assertEquals(1, method.invoke(callback, floatArrayOf()))
        job.cancel()
        assertEquals(0, method.invoke(callback, floatArrayOf()))
    }

    @Test
    fun nativeInputPreservesMultilingualTextAndOmitsInvalidUtf8() {
        assertEquals("漢字  한국어  مرحبا", sherpaInput("漢字\u0000 한국어📖مرحبا"))
    }
}
