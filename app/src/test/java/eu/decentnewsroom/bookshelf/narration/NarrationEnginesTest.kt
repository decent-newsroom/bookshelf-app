package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.Locale

class NarrationEnginesTest {
    @Test
    fun allLanguagesHaveLocalPreviewTextAndStaticVoiceMetadata() {
        val tags = neuralVoicePacks.flatMap { it.voices }.map { it.languageTag }.toSet()
        val languages = tags.map { it.substringBefore('-') }.toSet()
        assertEquals(32, languages.size)
        val samples = languages.map { voicePreviewText(Locale.forLanguageTag(it)) }
        assertEquals(32, samples.distinct().size)
        assertTrue(samples.all { it.length in 20..120 })
        assertTrue(voicePreviewText(Locale.GERMANY).contains("Buch"))
        assertTrue(voicePreviewText(Locale.CHINA).contains("书"))
        for (pack in neuralVoicePacks) {
            assertTrue(pack.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/"))
            assertTrue(pack.url.endsWith("/${pack.id}.tar.bz2"))
            assertEquals(64, pack.sha256.length)
            assertEquals(64, pack.contentSha256.length)
            assertEquals(pack.voices.size, pack.voices.toSet().size)
        }
    }

    @Test
    fun individualVoicesUseIndependentDownloadsAndExactEngines() = runBlocking {
        val voices = neuralVoicePacks.filter { it.isPiper }
        val tags = voices.map { it.voices.single().languageTag }
        assertEquals(18, tags.distinct().size)
        assertEquals(16, tags.map { it.substringBefore('-') }.distinct().size)
        assertTrue(tags.containsAll(listOf("en-GB", "en-US", "pt-BR", "pt-PT", "de-DE")))
        assertEquals(voices.size, voices.map { it.id }.distinct().size)
        assertEquals(
            setOf(KokoroEngine.ID, SupertonicEngine.ID),
            neuralVoicePacks.filterNot { it.isPiper }.map { it.id }.toSet(),
        )
        val opened = mutableListOf<String>()
        val released = mutableListOf<String>()
        val factory = NarrationEngines(
            acquire = { opened.add(it); File("models", it) },
            release = { released.add(it) },
            android = { error("Unexpected Android TTS binding") },
        )
        withTimeout(5_000) {
            for (pack in voices) {
                val engine = factory.open(pack.id)
                try {
                    assertEquals(pack.id, engine.engineName)
                    assertEquals(pack.voices, engine.availableVoices())
                    assertTrue(pack.requiredFiles.contains(requireNotNull(pack.piper).modelFile))
                    assertTrue("espeak-ng-data/phondata" in pack.requiredFiles)
                    assertTrue(pack.downloadBytes in 20_000_000L..22_000_000L)
                } finally {
                    engine.release()
                }
            }
        }
        assertEquals(voices.map { it.id }, opened)
        assertEquals(opened, released)
    }

    @Test
    fun unavailablePiperVoiceNeverOpensAnotherPackOrAndroid() = runBlocking {
        val voice = neuralVoicePacks.first { it.isPiper }
        val requested = mutableListOf<String>()
        val factory = NarrationEngines(
            acquire = { requested.add(it); throw IOException() },
            release = { error("No lease granted") },
            android = { error("Unexpected Android TTS binding") },
        )
        for (id in listOf(voice.id, "vits-piper-unknown-medium-int8")) {
            val error = runCatching { factory.open(id) }.exceptionOrNull()
            assertEquals(NarrationError.VoicePackUnavailable, (error as NarrationException).reason)
        }
        assertEquals(listOf(voice.id), requested)
    }

    @Test
    fun damagedPackNeverFallsBackToAndroidOrLocksOutAnotherVoice() = runBlocking {
        withTimeout(5_000) {
            val released = mutableListOf<String>()
            val factory = NarrationEngines(
                acquire = { if (it == KokoroEngine.ID) throw IOException() else File(".") },
                release = { released.add(it) },
                android = { error("Unexpected Android TTS binding") },
            )
            val error = runCatching { factory.open(KokoroEngine.ID) }.exceptionOrNull()
            assertEquals(NarrationError.VoicePackUnavailable, (error as NarrationException).reason)
            val engine = factory.open(SupertonicEngine.ID)
            assertEquals(SupertonicEngine.ID, engine.engineName)
            engine.release()
            engine.release()
            assertEquals(listOf(SupertonicEngine.ID), released)
        }
    }

    @Test
    fun sessionsSerializeAcrossPacksAndACancelledWaiterNeverOpensTheModel() = runBlocking {
        withTimeout(5_000) {
            val opened = mutableListOf<String>()
            val released = mutableListOf<String>()
            val factory = NarrationEngines(
                acquire = { opened.add(it); File(".") },
                release = { released.add(it) },
                android = { error("Unexpected Android TTS binding") },
            )
            val first = factory.open(KokoroEngine.ID)
            val cancelled = async(start = CoroutineStart.UNDISPATCHED) { factory.open(KokoroEngine.ID) }
            cancelled.cancelAndJoin()
            val next = async(start = CoroutineStart.UNDISPATCHED) { factory.open(SupertonicEngine.ID) }
            assertFalse(next.isCompleted)
            assertEquals(listOf(KokoroEngine.ID), opened)
            first.release()
            next.await().release()
            assertEquals(listOf(KokoroEngine.ID, SupertonicEngine.ID), opened)
            assertEquals(opened, released)
        }
    }
}
