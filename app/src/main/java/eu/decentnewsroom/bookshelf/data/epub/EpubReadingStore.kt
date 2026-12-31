package eu.decentnewsroom.bookshelf.data.epub

import android.util.AtomicFile
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class EpubTextAnchor(
    val occurrenceKey: String,
    val blockKey: String,
    val textOffset: Int,
    val context: String,
    val contextOffset: Int,
    val fragment: String? = null,
) {
    fun resolve(document: ReaderChapterDocument): Int {
        val text = document.displayedText
        val expectedContextStart = textOffset - contextOffset
        if (context.isNotEmpty()) {
            if (expectedContextStart >= 0 && text.startsWith(context, expectedContextStart)) {
                return text.safeBoundary(textOffset)
            }
            val candidates = generateSequence(text.indexOf(context).takeIf { it >= 0 }) { previous ->
                text.indexOf(context, previous + 1).takeIf { it >= 0 }
            }
            candidates.minByOrNull { kotlin.math.abs(it.toLong() - expectedContextStart) }?.let {
                return text.safeBoundary(it + contextOffset)
            }
        }
        fragment?.let { document.anchors[it]?.textOffset }?.let { return text.safeBoundary(it) }
        return document.blocks.firstOrNull { it.key == blockKey }?.start ?: 0
    }

    companion object {
        fun capture(occurrenceKey: String, document: ReaderChapterDocument, blockKey: String, offset: Int, fragment: String? = null): EpubTextAnchor {
            val text = document.displayedText
            val safeOffset = text.safeBoundary(offset)
            val start = text.safeBoundary(safeOffset - 32)
            val end = text.safeBoundary(safeOffset + 48)
            return EpubTextAnchor(occurrenceKey, blockKey, safeOffset, text.substring(start, end), safeOffset - start, fragment)
        }
    }
}

internal fun String.safeBoundary(offset: Int): Int {
    val index = offset.coerceIn(0, length)
    return if (index in 1 until length && this[index].isLowSurrogate() && this[index - 1].isHighSurrogate()) index - 1 else index
}

@Serializable
internal data class EpubPosition(
    val anchor: EpubTextAnchor,
    val layout: String,
    val scrollOffsetPx: Int,
    val fraction: Float,
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val normalizationVersion: Int = 1,
    val verifiedOrdinals: List<Int> = emptyList(),

)

@Serializable
internal data class EpubPrivateHighlight(
    val id: String,
    val anchor: EpubTextAnchor,
    val quote: String,
    val resourcePath: String? = null,
    val createdAtMillis: Long = 0,
    val chapterTitle: String = "",
    val context: String = "",
    val comment: String = "",
    val publishedEventId: String? = null,
) {
    fun range(document: ReaderChapterDocument): IntRange? {
        val start = anchor.resolve(document)
        return if (quote.isNotEmpty() && document.displayedText.startsWith(quote, start)) {
            start until start + quote.length
        } else null
    }
}

internal class EpubReadingStore(private val repository: EpubRepository) {
    private val mutex = Mutex()
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun queuePosition(id: String, generation: Long, position: EpubPosition) {
        writer.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                savePosition(id, generation, position)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                // Leave the previous atomic checkpoint in place when storage is unavailable.
            }
        }
    }

    suspend fun position(id: String): EpubPosition? = withBook(id) { read(positionFile(id), MAX_POSITION_BYTES) }

    private suspend fun savePosition(id: String, generation: Long, position: EpubPosition) = withBook(id, generation) {
        val file = positionFile(id)
        val previous = read<EpubPosition>(file, MAX_POSITION_BYTES)
        if (previous != position && (previous == null || previous.updatedAtMillis <= position.updatedAtMillis)) write(file, position)
    }

    suspend fun highlights(id: String, generation: Long): List<EpubPrivateHighlight> =
        withBook(id, generation) { read<List<EpubPrivateHighlight>>(highlightsFile(id), MAX_STATE_BYTES) }.orEmpty()

    suspend fun updateHighlights(
        id: String,
        generation: Long,
        update: (List<EpubPrivateHighlight>) -> List<EpubPrivateHighlight>,
    ): List<EpubPrivateHighlight>? = withBook(id, generation) {
        val file = highlightsFile(id)
        val current = read<List<EpubPrivateHighlight>>(file, MAX_STATE_BYTES)
        if (current == null && file.baseFile.exists()) throw IOException("Could not read the saved EPUB highlights.")
        val highlights = update(current.orEmpty())
        if (highlights == current) return@withBook highlights
        if (highlights.size > MAX_HIGHLIGHTS) throw IOException("This EPUB has reached its private highlight limit.")
        write(file, highlights)
        highlights
    }

    private fun positionFile(id: String) = AtomicFile(repository.positionFile(id))

    private fun highlightsFile(id: String) = AtomicFile(repository.highlightsFile(id))

    private suspend fun <T> withBook(id: String, generation: Long? = null, block: () -> T): T? =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                if (generation == null) repository.withExistingBook(id, block)
                else repository.withExistingBook(id, generation, block)
            }
        }

    private inline fun <reified T> read(file: AtomicFile, limit: Int): T? {
        return try {
            file.openRead().use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (bytes.size() + count > limit) return null
                    bytes.write(buffer, 0, count)
                }
                Json.decodeFromString<T>(bytes.toString(Charsets.UTF_8.name()))
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private inline fun <reified T> write(file: AtomicFile, value: T) {
        val bytes = Json.encodeToString(value).encodeToByteArray()
        if (bytes.size > MAX_STATE_BYTES) throw IOException("This EPUB has reached its private data limit.")
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    private companion object {
        const val MAX_POSITION_BYTES = 128 * 1024
        const val MAX_HIGHLIGHTS = 1_000
        const val MAX_STATE_BYTES = 2 * 1024 * 1024
    }
}
