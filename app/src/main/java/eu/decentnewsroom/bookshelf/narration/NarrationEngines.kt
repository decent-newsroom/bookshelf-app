package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Shared by all service lifetimes, including the tail of a cancelled native generation. */
internal class NarrationEngines(
    private val acquire: suspend (String) -> File,
    private val release: (String) -> Unit,
    private val android: () -> NarrationEngine,
) {
    private val nativeSession = Mutex()

    suspend fun discoverAndroid() = discoverNarrationVoices(android)

    /** Called on IO. Ownership transfers to the coordinator before it switches dispatchers. */
    suspend fun open(id: String): NarrationEngine {
        val pack = neuralVoicePacks.firstOrNull { it.id == id }
        if (pack == null) {
            // Android engine names are package names. Never route a missing model to Android.
            if ('.' !in id || '-' in id) throw NarrationException(NarrationError.VoicePackUnavailable)
            return android()
        }
        // Native phonemization has process-wide state. A fast seek must wait for the old
        // engine to finish releasing its model even after its coroutine has been cancelled.
        nativeSession.lock()
        var acquired = false
        var transferred = false
        try {
            val directory = acquire(id)
            acquired = true
            val phonemes = File(directory.parentFile, ESPEAK)
            val engine = when {
                pack.isPiper -> PiperEngine(directory, pack, phonemes)
                id == KokoroEngine.ID -> KokoroEngine(directory, phonemes)
                id == SupertonicEngine.ID -> SupertonicEngine(directory)
                else -> throw NarrationException(NarrationError.VoicePackUnavailable)
            }
            return LeasedEngine(engine) { unlock(id) }.also { transferred = true }
        } catch (_: IOException) {
            throw NarrationException(NarrationError.VoicePackUnavailable)
        } catch (_: LinkageError) {
            throw NarrationException(NarrationError.NeuralUnavailable)
        } finally {
            if (!transferred) unlock(id.takeIf { acquired })
        }
    }

    private fun unlock(id: String?) {
        try {
            if (id != null) release(id)
        } finally {
            nativeSession.unlock()
        }
    }

    private class LeasedEngine(
        private val delegate: NarrationEngine,
        private val unlock: () -> Unit,
    ) : NarrationEngine by delegate {
        private val closed = AtomicBoolean()

        override suspend fun release() {
            if (!closed.compareAndSet(false, true)) return
            try {
                delegate.release()
            } finally {
                unlock()
            }
        }
    }
}
