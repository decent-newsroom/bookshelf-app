package eu.decentnewsroom.bookshelf.data.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import eu.decentnewsroom.bookshelf.data.rendering.ChapterImageSource
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.data.rendering.parseNormalizedChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Element
import java.io.IOException

internal class EpubDocumentSource(
    val packageIndex: EpubPackage,
    private val cache: EpubDerivativeCache,
    private val repository: EpubRepository,
    private val importGeneration: Long,
) {
    private data class MemoryEntry(val generation: Long, val document: ReaderChapterDocument, val weight: Int)

    private val memory = LinkedHashMap<String, MemoryEntry>(MAX_MEMORY_DOCUMENTS, 0.75f, true)

    fun resolveLink(occurrence: EpubSpineOccurrence, href: String): EpubTarget? =
        packageIndex.resolve(occurrence.path, href)?.let { packageIndex.target(it, occurrence) }

    suspend fun load(occurrence: EpubSpineOccurrence): ReaderChapterDocument = documentWork.withPermit {
        val path = occurrence.path
        if (packageIndex.resource(path)?.mediaType != XHTML) {
            throw EpubDocumentException("This EPUB section is unavailable.")
        }
        val generation = withContext(Dispatchers.IO) {
            repository.withExistingBook(packageIndex.hash, importGeneration) { cache.snapshot() }
        } ?: throw unavailableBook()
        synchronized(memory) {
            memory[path]?.takeIf { it.generation == generation }?.let { return@withPermit it.document }
        }
        val derivative = withContext(Dispatchers.IO) { cache.read(packageIndex.hash, path, generation) }
        val cachedDocument = derivative?.let {
            withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                try {
                    buildDocument(parseEpubDerivative(it, context::ensureActive), path)
                } catch (_: EpubDocumentException) {
                    null
                }
            }
        }
        val document = cachedDocument ?: run {
            val raw = packageIndex.read(path, MAX_EPUB_DOCUMENT_BYTES)
            val (built, markup) = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                val body = normalizeEpubXhtml(
                    raw,
                    path,
                    localLink = { href -> localReference(path, href, XHTML) },
                    imageAllowed = { href -> localImagePath(path, href) != null },
                    loadStyle = { href -> readStyle(path, href) },
                    checkActive = context::ensureActive,
                )
                val chapter = buildDocument(body, path)
                context.ensureActive()
                val html = body.outerHtml()
                chapter to html.takeIf { it.length <= MAX_EPUB_NORMALIZED_BYTES }?.toByteArray(Charsets.UTF_8)
            }
            if (markup != null) saveDerivative(path, generation, markup)
            built
        }
        if (!bookExists()) throw unavailableBook()
        currentCoroutineContext().ensureActive()
        remember(path, generation, document)
        document
    }

    suspend fun loadImage(reference: ChapterImageSource.Local): Bitmap? = imageWork.withPermit {
        if (reference.bookHash != packageIndex.hash || packageIndex.resource(reference.documentPath)?.mediaType != XHTML) {
            return@withPermit null
        }
        val mediaType = packageIndex.resource(reference.entryPath)?.mediaType ?: return@withPermit null
        if (mediaType !in IMAGE_TYPES || !bookExists()) return@withPermit null
        val bytes = try {
            packageIndex.read(reference.entryPath, MAX_IMAGE_BYTES)
        } catch (_: IOException) {
            return@withPermit null
        }
        withContext(Dispatchers.Default) {
            val context = currentCoroutineContext()
            context.ensureActive()
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outMimeType != mediaType || !validImageBounds(options.outWidth, options.outHeight)) {
                return@withContext null
            }
            var sample = 1
            while (sampledPixels(options.outWidth, options.outHeight, sample) > MAX_DECODED_PIXELS) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
            if (!context.isActiveForImage(bitmap)) return@withContext null
            bitmap
        }
    }

    private suspend fun buildDocument(body: Element, path: String): ReaderChapterDocument {
        val context = currentCoroutineContext()
        val document = try {
            parseNormalizedChapter(
                body,
                imageSource = { href ->
                    localImagePath(path, href)?.let { ChapterImageSource.Local(packageIndex.hash, path, it) }
                        ?: ChapterImageSource.Unavailable
                },
                checkActive = context::ensureActive,
            )
        } catch (failure: IllegalArgumentException) {
            throw EpubDocumentException("This EPUB section exceeds the reading complexity limit.", failure)
        }
        if (document.blocks.size > MAX_EPUB_BLOCKS) {
            throw EpubDocumentException("This EPUB section has too many reading blocks.")
        }
        if (document.displayedText.isBlank()) throw EpubDocumentException("This EPUB section has no readable content.")
        return document
    }

    private fun localReference(documentPath: String, href: String, mediaType: String): EpubReference? =
        packageIndex.resolve(documentPath, href)?.takeIf { packageIndex.resource(it.path)?.mediaType == mediaType }

    private fun localImagePath(documentPath: String, href: String): String? =
        packageIndex.resolve(documentPath, href)?.takeIf {
            href.isNotBlank() && it.fragment == null && packageIndex.resource(it.path)?.mediaType in IMAGE_TYPES
        }?.path

    private suspend fun readStyle(documentPath: String, href: String): ByteArray? {
        val reference = localReference(documentPath, href, "text/css")?.takeIf { it.fragment == null } ?: return null
        return try {
            packageIndex.read(reference.path, MAX_EPUB_CSS_BYTES)
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun saveDerivative(path: String, generation: Long, markup: ByteArray) {
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            repository.withExistingBook(packageIndex.hash, importGeneration) {
                context.ensureActive()
                cache.write(packageIndex.hash, path, generation, markup)
            }
        }
    }

    private suspend fun bookExists(): Boolean = withContext(Dispatchers.IO) {
        repository.withExistingBook(packageIndex.hash, importGeneration) { true } ?: false
    }

    private fun unavailableBook() = EpubDocumentException("This EPUB is no longer in My Books.")

    private fun remember(path: String, generation: Long, document: ReaderChapterDocument) {
        // Text and anchor/block metadata are kept in a small session-local LRU. Expensive
        // single documents remain readable but are not retained once the UI releases them.
        val weight = document.displayedText.length + document.blocks.size * 128 + document.anchors.size * 64
        if (weight > MAX_MEMORY_WEIGHT) return
        synchronized(memory) {
            if (memory.values.any { it.generation > generation }) return
            memory.values.removeAll { it.generation < generation }
            memory[path] = MemoryEntry(generation, document, weight)
            var total = memory.values.sumOf(MemoryEntry::weight)
            val iterator = memory.values.iterator()
            while (memory.size > MAX_MEMORY_DOCUMENTS || total > MAX_MEMORY_WEIGHT) {
                total -= iterator.next().weight
                iterator.remove()
            }
        }
    }

    companion object {
        private const val XHTML = "application/xhtml+xml"
        private const val MAX_MEMORY_DOCUMENTS = 3
        private const val MAX_MEMORY_WEIGHT = 1_000_000
        private const val MAX_IMAGE_BYTES = 16 * 1024 * 1024
        private val IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
        private val documentWork = Semaphore(2)
        private val imageWork = Semaphore(2)
    }
}

private const val MAX_SOURCE_IMAGE_DIMENSION = 8192
private const val MAX_SOURCE_PIXELS = 16_000_000L
private const val MAX_DECODED_PIXELS = 2_000_000L

internal fun validImageBounds(width: Int, height: Int): Boolean =
    width in 1..MAX_SOURCE_IMAGE_DIMENSION && height in 1..MAX_SOURCE_IMAGE_DIMENSION &&
        width.toLong() * height <= MAX_SOURCE_PIXELS

private fun sampledPixels(width: Int, height: Int, sample: Int): Long =
    ((width + sample - 1) / sample).toLong() * ((height + sample - 1) / sample)

private fun kotlin.coroutines.CoroutineContext.isActiveForImage(bitmap: Bitmap?): Boolean {
    try {
        ensureActive()
    } catch (cancelled: CancellationException) {
        bitmap?.recycle()
        throw cancelled
    }
    if (bitmap == null) return false
    if (bitmap.width.toLong() * bitmap.height > MAX_DECODED_PIXELS) {
        bitmap.recycle()
        return false
    }
    return true
}
