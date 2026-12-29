package eu.decentnewsroom.bookshelf.data.epub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val EPUB_NORMALIZATION_VERSION = 2
internal const val MAX_EPUB_NORMALIZED_BYTES = 12 * 1024 * 1024

/** Rebuildable normalized markup. No publication state is stored in this directory. */
internal class EpubDerivativeCache(cacheDirectory: File) {
    private val directory = File(cacheDirectory, "epub")

    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) {
        synchronized(lock) { versionFiles().sumOf(File::length) }
    }

    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        synchronized(lock) {
            generation++
            if (!directory.deleteRecursively()) throw IOException("Could not clear EPUB formatting files.")
        }
    }

    suspend fun remove(bookHash: String): Unit = withContext(Dispatchers.IO) {
        synchronized(lock) {
            generation++
            if (!bookDirectory(bookHash).deleteRecursively()) throw IOException("Could not clear this EPUB’s formatting files.")
        }
    }

    fun snapshot(): Long = synchronized(lock) { generation }

    fun read(bookHash: String, documentPath: String, snapshot: Long): ByteArray? = synchronized(lock) {
        if (snapshot != generation) return@synchronized null
        val file = entry(bookHash, documentPath)
        if (!file.isFile) return@synchronized null
        val bytes = try {
            val size = file.length()
            checkSize(size)
            DataInputStream(file.inputStream()).use { stream ->
                val data = ByteArray(size.toInt())
                stream.readFully(data)
                if (stream.read() != -1) throw IOException("Invalid EPUB derivative size")
                data
            }
        } catch (_: IOException) {
            file.delete()
            return@synchronized null
        }
        val payload = bytes.copyOfRange(DIGEST_SIZE, bytes.size)
        if (!digest(payload).contentEquals(bytes.copyOfRange(0, DIGEST_SIZE))) {
            file.delete()
            return@synchronized null
        }
        file.setLastModified(System.currentTimeMillis())
        payload
    }

    fun write(bookHash: String, documentPath: String, snapshot: Long, payload: ByteArray) {
        if (payload.size !in 1..MAX_EPUB_NORMALIZED_BYTES) return
        val checksum = digest(payload)
        synchronized(lock) {
            if (snapshot != generation) return
            val file = entry(bookHash, documentPath)
            file.parentFile?.mkdirs()
            try {
                val temporary = File.createTempFile("write-", ".tmp", file.parentFile)
                try {
                    temporary.outputStream().use {
                        it.write(checksum)
                        it.write(payload)
                    }
                    Files.move(
                        temporary.toPath(), file.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                    )
                } finally {
                    temporary.delete()
                }
                trim()
            } catch (_: IOException) {
                // Cache writes are optional. The imported XHTML remains available to rebuild this entry.
            }
        }
    }

    private fun trim() {
        val all = versionFiles()
        for (file in all) {
            if (file.extension == "tmp" || !file.name.startsWith("v$EPUB_NORMALIZATION_VERSION-")) {
                file.delete()
                file.parentFile?.delete()
            }
        }
        val oldestFirst = all.filter(File::isFile).sortedBy(File::lastModified)
        var size = oldestFirst.sumOf(File::length)
        var count = oldestFirst.size
        for (file in oldestFirst) {
            if (size <= MAX_DISK_BYTES && count <= MAX_CACHE_FILES) break
            val length = file.length()
            if (file.delete()) {
                size -= length
                count--
                file.parentFile?.delete()
            }
        }
    }

    private fun versionFiles(): List<File> = directory.listFiles().orEmpty().filter {
        it.isDirectory && BOOK_HASH.matches(it.name)
    }.flatMap { it.listFiles().orEmpty().filter(File::isFile) }

    private fun entry(bookHash: String, path: String): File =
        File(bookDirectory(bookHash), "v$EPUB_NORMALIZATION_VERSION-${hex(digest(path.toByteArray(Charsets.UTF_8)))}.html")

    private fun bookDirectory(bookHash: String): File {
        require(BOOK_HASH.matches(bookHash)) { "Invalid EPUB identity" }
        return File(directory, bookHash)
    }

    private fun checkSize(size: Long) {
        if (size !in (DIGEST_SIZE + 1L)..(DIGEST_SIZE.toLong() + MAX_EPUB_NORMALIZED_BYTES)) {
            throw IOException("Invalid EPUB derivative size")
        }
    }

    companion object {
        private val BOOK_HASH = Regex("[0-9a-f]{64}")
        private val lock = Any()
        private var generation = 0L
        private const val DIGEST_SIZE = 32
        private const val MAX_DISK_BYTES = 64L * 1024 * 1024
        private const val MAX_CACHE_FILES = 192

        private fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
