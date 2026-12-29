package eu.decentnewsroom.bookshelf.data.epub

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import eu.decentnewsroom.bookshelf.data.connectivity.isPublicMediaUrl
import eu.decentnewsroom.bookshelf.data.connectivity.publicMediaClientBuilder
import okhttp3.Request
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Metadata for an app-private, unchanged EPUB file. The id identifies the exact file bytes. */
data class EpubBook(
    val id: String,
    val title: String,
    val author: String,
    val coverPath: String? = null,
    val language: String = "",
    val identifier: String = "",
    val publisher: String = "",
    val description: String = "",
)

class EpubRepository(context: Context) {
    private val directory = File(context.filesDir, "bookshelf/epubs")
    private val cacheDir = context.cacheDir
    private val resolver = context.contentResolver

    /** Copies and validates before making an import visible; identical files are deduplicated. */
    suspend fun importEpub(uri: Uri): EpubBook = importStream(null) {
        resolver.openInputStream(uri) ?: throw IOException("Cannot open the selected EPUB")
    }

    suspend fun importLink(link: String): EpubBook = withContext(Dispatchers.IO) {
        val url = link.trim().toHttpUrlOrNull()
            ?: throw IOException("Enter a valid public HTTPS EPUB link")
        if (!url.isPublicMediaUrl()) throw IOException("Enter a valid public HTTPS EPUB link")
        val expected = blossomHash(link)
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("EPUB server returned HTTP ${response.code}")
            val body = response.body
            if (body.contentLength() > EPUB_ARCHIVE_BYTES) epubLimit("EPUB exceeds the 256 MiB import limit")
            importStream(expected) { body.byteStream() }
        }
    }

    private suspend fun importStream(expectedHash: String?, open: () -> InputStream): EpubBook = withContext(Dispatchers.IO) {
        val coroutine = currentCoroutineContext()
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Could not create EPUB storage")
        val temporary = File.createTempFile("import-", ".tmp", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = open()
            input.use { source ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var size = 0L
                    while (true) {
                        coroutine.ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > EPUB_ARCHIVE_BYTES) epubLimit("EPUB exceeds the 256 MiB import limit")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val id = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (expectedHash != null && id != expectedHash) throw IOException("Downloaded file does not match the Blossom link hash")
            val existing = synchronized(LOCK) { readInstalledBook(id) }
            if (existing != null) return@withContext existing

            val parsed = inspectEpub(temporary, id, validateExpansion = true, coroutine::ensureActive)
            synchronized(LOCK) {
                coroutine.ensureActive()
                val duplicate = readInstalledBook(id)
                if (duplicate != null) return@synchronized duplicate
                val destination = original(id)
                val cover = File(directory, "$id.cover")
                if (!destination.isFile) deleteReadingFiles(id)
                deleteFile(destination)
                deleteFile(cover)
                if (!temporary.renameTo(destination)) throw IOException("Could not save EPUB")
                try {
                    parsed.cover?.takeIf(::hasSafeCoverDimensions)?.let(cover::writeBytes)
                    val book = parsed.book.copy(coverPath = cover.takeIf(File::isFile)?.absolutePath)
                    writeBook(book)
                    book
                } catch (error: Exception) {
                    destination.delete()
                    cover.delete()
                    throw error
                }
            }
        } finally {
            temporary.delete()
        }
    }

    suspend fun books(): List<EpubBook> = withContext(Dispatchers.IO) {
        val coroutine = currentCoroutineContext()
        synchronized(LOCK) {
            directory.listFiles().orEmpty().filter { METADATA_NAME.matches(it.name) }
                .sortedBy(File::lastModified)
                .distinctBy { it.name.substringBefore('.') }
                .mapNotNull {
                    coroutine.ensureActive()
                    readInstalledBook(it.name.substringBefore('.'))
                }
        }
    }

    internal suspend fun book(id: String): EpubBook? = withContext(Dispatchers.IO) {
        synchronized(LOCK) { readInstalledBook(id) }
    }

    fun file(book: EpubBook): File = original(book.id)

    internal suspend fun openPackage(book: EpubBook): EpubPackage = withContext(Dispatchers.IO) {
        val coroutine = currentCoroutineContext()
        inspectEpub(file(book), book.id, validateExpansion = false, coroutine::ensureActive).index
    }

    internal fun <T> withExistingBook(id: String, block: () -> T): T? = synchronized(LOCK) {
        if (original(id).isFile) block() else null
    }

    internal fun importGeneration(id: String): Long? = withExistingBook(id) {
        importGenerations.getOrPut(original(id)) { ++nextImportGeneration }
    }

    internal fun <T> withExistingBook(id: String, generation: Long, block: () -> T): T? =
        withExistingBook(id) {
            if (importGenerations[original(id)] == generation) block() else null
        }

    internal fun positionFile(id: String): File {
        require(HASH.matches(id))
        return File(directory, "$id.position.json")
    }

    internal fun highlightsFile(id: String): File {
        require(HASH.matches(id))
        return File(directory, "$id.highlights.json")
    }

    /** Removes the app-private import and its data; the picker source is never retained or deleted. */
    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        val coroutine = currentCoroutineContext()
        require(HASH.matches(id))
        withContext(NonCancellable) {
            synchronized(LOCK) {
                coroutine.ensureActive()
                val original = original(id)
                deleteFile(original)
                importGenerations.remove(original)
                deleteAtomicFile(File(directory, "$id.json"))
                deleteReadingFiles(id)
                deleteFile(File(directory, "$id.cover"))
            }
            EpubDerivativeCache(cacheDir).remove(id)
        }
    }

    private fun original(id: String): File {
        require(HASH.matches(id))
        return File(directory, "$id.epub")
    }

    private fun deleteFile(file: File) {
        if (file.exists() && !file.delete()) throw IOException("Could not delete the EPUB file")
    }

    private fun deleteReadingFiles(id: String) {
        deleteAtomicFile(positionFile(id))
        deleteAtomicFile(highlightsFile(id))
    }

    private fun deleteAtomicFile(file: File) {
        AtomicFile(file).delete()
        deleteFile(file)
        deleteFile(File(file.path + ".bak"))
        deleteFile(File(file.path + ".new"))
    }

    private fun hasSafeCoverDimensions(bytes: ByteArray): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return validImageBounds(options.outWidth, options.outHeight)
    }

    private fun readInstalledBook(id: String): EpubBook? {
        if (!original(id).isFile) return null
        return try {
            val json = JSONObject(AtomicFile(File(directory, "$id.json")).openRead().bufferedReader().use { it.readText() })
            EpubBook(
                id, json.getString("title"), json.optString("author"),
                File(directory, "$id.cover").takeIf(File::isFile)?.absolutePath,
                json.optString("language"), json.optString("identifier"), json.optString("publisher"),
                json.optString("description"),
            )
        } catch (_: IOException) {
            null
        } catch (_: org.json.JSONException) {
            null
        }
    }

    private fun writeBook(book: EpubBook) {
        val atomic = AtomicFile(File(directory, "${book.id}.json"))
        val output = atomic.startWrite()
        try {
            val json = JSONObject().put("title", book.title).put("author", book.author)
                .put("language", book.language).put("identifier", book.identifier)
                .put("publisher", book.publisher).put("description", book.description)
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Exception) {
            atomic.failWrite(output)
            throw error
        }
    }

    companion object {
        private val client = publicMediaClientBuilder { true }.callTimeout(5, TimeUnit.MINUTES).build()
        private val LOCK = Any()
        private val importGenerations = mutableMapOf<File, Long>()
        private var nextImportGeneration = 0L
        private val HASH = Regex("[0-9a-f]{64}")
        private val METADATA_NAME = Regex("[0-9a-f]{64}\\.json(?:\\.bak)?")
    }
}

/** Extract the content address from a public Blossom blob URL. */
internal fun blossomHash(link: String): String? {
    val url = link.trim().toHttpUrlOrNull() ?: return null
    if (!url.isPublicMediaUrl()) return null
    val name = url.pathSegments.lastOrNull() ?: return null
    return Regex("(?i)^([0-9a-f]{64})(?:\\.[a-z0-9]+)?$").matchEntire(name)
        ?.groupValues?.get(1)?.lowercase()
}

/** Recognize Gutenberg's stable ebook, file and cache URL forms. */
internal fun gutenbergIdFromUrl(link: String): String? {
    val url = link.trim().toHttpUrlOrNull() ?: return null
    if (!url.isPublicMediaUrl()) return null
    if (url.host != "gutenberg.org" && !url.host.endsWith(".gutenberg.org")) return null
    return Regex("^/(?:ebooks|files|cache/epub)/(\\d+)(?:/|\\.(?:epub|html|txt)|$)")
        .find(url.encodedPath)?.groupValues?.get(1)?.trimStart('0')?.ifEmpty { "0" }
}

internal fun gutenbergIdFromIdentifier(identifier: String): String? =
    Regex("(?i)^pg(\\d+)(?:[-_].*)?$").matchEntire(identifier.trim())
        ?.groupValues?.get(1)?.trimStart('0')?.ifEmpty { "0" }
