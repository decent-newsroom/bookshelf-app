package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NarrationAudioStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun exposesOnlyPublishedFilesUntilRetired() = runBlocking {
        val store = NarrationAudioStore(temp.root)
        val session = store.newSession()
        val first = session.synthesize(1) { staging ->
            staging.writeText("audio")
            assertFalse(store.isNarrationFile(staging))
            store.cleanAbandonedSessions()
            SynthesizedAudio(staging)
        }
        val repeated = session.synthesize(1) { it.audio("regenerated") }
        assertNotEquals(first, repeated)
        assertEquals("audio", first.readText())
        assertTrue(store.isNarrationFile(first))
        assertTrue(store.isNarrationFile(repeated))
        assertFalse(store.isNarrationFile(File(first.parentFile, "../${first.parentFile!!.name}/${first.name}")))
        val impostor = first.copyTo(File(first.parentFile, "segment-0002.wav"))
        assertFalse(store.isNarrationFile(impostor))
        session.remove(first)
        assertFalse(first.exists())
        assertFalse(store.isNarrationFile(first))
        assertTrue(store.isNarrationFile(repeated))
        session.close()
        assertFalse(store.isNarrationFile(repeated))
        assertFalse(repeated.parentFile!!.exists())
    }

    @Test
    fun sharedBudgetRejectsExcessWithoutEvictingPlayingFiles() = runBlocking {
        val store = NarrationAudioStore(temp.root, maxBytes = 5)
        val one = store.newSession()
        val two = store.newSession()
        val current = one.synthesize(0) { it.audio("12345") }
        val error = runCatching { two.synthesize(0) { it.audio("x") } }.exceptionOrNull()
        assertEquals(NarrationError.Storage, (error as NarrationException).reason)
        two.remove(current)
        assertTrue(store.isNarrationFile(current))
        one.remove(current)
        val next = two.synthesize(0) { it.audio("12345") }
        assertEquals(listOf(next), next.parentFile!!.listFiles()!!.toList())
        one.close()
        two.close()
    }

    @Test
    fun engineFailureAndCancellationLeaveNoPartialFiles() = runBlocking {
        val store = NarrationAudioStore(temp.root)
        val session = store.newSession()
        val failure = runCatching {
            session.synthesize(0) {
                it.writeText("partial")
                throw NarrationException(NarrationError.Timeout)
            }
        }.exceptionOrNull()
        assertEquals(NarrationError.Timeout, (failure as NarrationException).reason)
        val started = CompletableDeferred<File>()
        val generating = launch {
            session.synthesize(1) {
                it.writeText("partial")
                started.complete(it)
                awaitCancellation()
            }
        }
        val staging = started.await()
        generating.cancelAndJoin()
        assertTrue(staging.parentFile!!.listFiles()!!.isEmpty())
        session.close()
    }

    @Test
    fun lateResultsAndForeignFilesCannotBePublished() = runBlocking {
        val store = NarrationAudioStore(temp.root)
        val session = store.newSession()
        val unrelated = temp.newFile("unrelated.wav")
        val wrongFile = runCatching {
            session.synthesize(1) {
                it.writeText("staged")
                SynthesizedAudio(unrelated)
            }
        }.exceptionOrNull()
        assertEquals(NarrationError.Storage, (wrongFile as NarrationException).reason)
        assertTrue(unrelated.exists())
        val late = runCatching {
            session.synthesize(2) {
                val done = it.audio("staged")
                session.close()
                done
            }
        }.exceptionOrNull()
        assertEquals(NarrationError.Storage, (late as NarrationException).reason)
        assertTrue(File(temp.root, "narration").listFiles()!!.isEmpty())
    }

    @Test
    fun restartReclaimsAbandonedFilesWithoutRacingLiveSession() = runBlocking {
        val abandoned = NarrationAudioStore(temp.root).newSession().synthesize(0) { it.audio("old") }
        File(abandoned.parentFile, "interrupted.part").writeText("incomplete")
        val store = NarrationAudioStore(temp.root)
        val session = store.newSession()
        val current = session.synthesize(0) { it.audio("new") }
        assertFalse(store.isNarrationFile(abandoned))
        store.cleanAbandonedSessions()
        assertFalse(abandoned.parentFile!!.exists())
        assertTrue(store.isNarrationFile(current))
        session.close()
    }

    private fun File.audio(content: String): SynthesizedAudio {
        writeText(content)
        return SynthesizedAudio(this)
    }
}
