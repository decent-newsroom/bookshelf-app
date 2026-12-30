package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/** A single-use playlist entry. Only Media3's loader thread waits for its file. */
internal class NarrationPassage(
    val mediaId: String,
    val index: Int,
    val title: String,
    val book: String,
) {
    private val ready = CompletableFuture<File>()
    private val unused = CompletableDeferred<Unit>()
    private var retired = false
    private var readers = 0

    val available get() = ready.isDone && !ready.isCompletedExceptionally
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
