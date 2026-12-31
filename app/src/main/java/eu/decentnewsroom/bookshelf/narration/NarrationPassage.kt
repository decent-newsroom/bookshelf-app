package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.CompletableDeferred
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/** A single-use playlist entry. Only Media3's loader thread waits for its file. */
internal class NarrationPassage(
    val mediaId: String,
    // Resolved from an optional semantic start after the initial source is queued.
    var index: Int,
    val title: String,
    val book: String,
) {
    private val ready = CompletableFuture<File>()
    private val unused = CompletableDeferred<Unit>()
    private var retired = false
    private var readers = 0

    val available get() = ready.isDone && !ready.isCompletedExceptionally
    val released get() = unused.isCompleted
    fun publish(file: File): Boolean = ready.complete(file)

    fun acquire(): File {
        val file = try {
            ready.get()
        } catch (_: InterruptedException) {
            throw InterruptedIOException()
        } catch (_: ExecutionException) {
            throw IOException("Passage withdrawn")
        }
        synchronized(this) {
            if (retired) throw IOException("Passage withdrawn")
            readers++
        }
        return file
    }

    @Synchronized
    fun release() {
        readers--
        if (retired && readers == 0) unused.complete(Unit)
    }

    /** Reject new opens immediately. Existing decoders may still be closing asynchronously. */
    @Synchronized
    fun retire() {
        retired = true
        ready.completeExceptionally(IOException("Passage withdrawn"))
        if (readers == 0) unused.complete(Unit)
    }

    suspend fun releasedFile(): File? {
        unused.await()
        return if (ready.isCompletedExceptionally) null else ready.get()
    }
}

/** Both local providers write PCM WAV. For other Android outputs use a text estimate. */
internal fun File.narrationDurationMs(characters: Int): Long {
    val header = ByteArray(44)
    try {
        DataInputStream(inputStream()).use { it.readFully(header) }
        val bytes = ByteBuffer.wrap(header)
        if (bytes.getInt(0) == 0x52494646 && bytes.getInt(8) == 0x57415645 &&
            bytes.getInt(12) == 0x666d7420 && bytes.getInt(36) == 0x64617461
        ) {
            val bytesPerSecond = bytes.order(ByteOrder.LITTLE_ENDIAN).getInt(28)
            if (bytesPerSecond > 0) return ((length() - header.size) * 1000 / bytesPerSecond).coerceAtLeast(1)
        }
    } catch (_: IOException) {
        // A nonstandard or very short header cannot provide a reliable duration.
    }
    return (characters * 80L).coerceAtLeast(1_000L)
}
