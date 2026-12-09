package eu.decentnewsroom.bookshelf.data.audiobook

import android.util.AtomicFile
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookCache
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

enum class AudiobookDownloadPhase { QUEUED, DOWNLOADING, WAITING_FOR_NETWORK, COMPLETE, PARTIAL, FAILED }

data class AudiobookDownloadStatus(
    val book: BookSummary,
    val completedTrackCount: Int,
    val totalTrackCount: Int,
    val phase: AudiobookDownloadPhase,
    val sizeBytes: Long,
    val previousCopyAvailable: Boolean,
    val canOpenOffline: Boolean,
    val failureMessage: String? = null,
    val playlistRevision: String,
    internal val playbackPlaylist: BookDetail,
) {
    fun isCurrent(detail: BookDetail): Boolean = playlistRevision == audioPlaylistRevision(detail)
}

data class AudiobookDownloadStats(val entryCount: Int = 0, val sizeBytes: Long = 0)

/** A recording can appear more than once in an outline and within different books. */
fun audioCacheKey(chapter: BookChapter): String? {
    val revision = chapter.id ?: return null
    val audio = chapter.audio ?: return null
    return audioDigest("$revision\n${audio.url}".encodeToByteArray())
}

internal fun audioPlaylistRevision(detail: BookDetail): String = audioDigest(buildString {
    append(detail.summary.id)
    append('\n')
    append(detail.summary.structureFingerprint.orEmpty())
    append('\n')
    append(detail.summary.sectionStreamKnown)
    append('\n')
    append(detail.truncated)
    detail.chapters.forEach { chapter ->
        append('\n')
        append(chapter.occurrenceKey.length)
        append(':')
        append(chapter.occurrenceKey)
        append(':')
        append(audioCacheKey(chapter).orEmpty())
    }
}.encodeToByteArray())

@Serializable
internal data class AudiobookEdition(val fileId: String, val paused: Boolean = false)

@Serializable
internal data class AudiobookAlbum(val current: AudiobookEdition, val pending: AudiobookEdition? = null) {
    fun adoptCompletedUpdate(required: Set<String>, completed: Set<String>): AudiobookAlbum {
        val update = pending ?: return this
        return if (!update.paused && required.isNotEmpty() && completed.containsAll(required)) {
            AudiobookAlbum(update)
        } else this
    }
}

/** Playlist metadata remains available independently of reader-cache eviction and clearing. */
internal class AudiobookDownloadCatalog(directory: File) {
    private val catalog = AtomicFile(File(directory, "catalog.json"))
    private val details = File(directory, "playlists")
    private val json = Json { ignoreUnknownKeys = true }
    private val decoded = mutableMapOf<String, BookDetail>()

    fun load(): Map<String, AudiobookAlbum> {
        val bytes = try {
            catalog.openRead().use {
                check(it.channel.size() <= MAX_CATALOG_BYTES) { "The audiobook download catalog is too large." }
                it.readBytes()
            }
        } catch (_: FileNotFoundException) {
            return emptyMap()
        }
        check(bytes.size <= MAX_CATALOG_BYTES) { "The audiobook download catalog is too large." }
        return json.decodeFromString(bytes.decodeToString())
    }

    fun save(albums: Map<String, AudiobookAlbum>) {
        val bytes = json.encodeToString(albums).encodeToByteArray()
        check(bytes.size <= MAX_CATALOG_BYTES) { "The audiobook download catalog is too large." }
        catalog.writeAtomically(bytes)
    }

    fun put(detail: BookDetail): AudiobookEdition {
        val bytes = OfflineBookCache.encodeDetail(detail)
        val fileId = audioDigest(bytes)
        val file = details.resolve("$fileId.json")
        if (!file.isFile) AtomicFile(file).writeAtomically(bytes)
        decoded[fileId] = detail.copy(chapters = detail.chapters.map { it.copy(sourceEvent = null) })
        return AudiobookEdition(fileId)
    }

    fun get(edition: AudiobookEdition, coordinate: String): BookDetail? {
        val fileId = edition.fileId
        if (!FILE_ID.matches(fileId)) return null
        val detail = decoded[fileId] ?: runCatching {
            details.resolve("$fileId.json").inputStream().use { input ->
                if (input.channel.size() > OfflineBookCache.MAX_DETAIL_BYTES) return@use null
                val bytes = input.readBytes()
                if (audioDigest(bytes) != fileId) return@use null
                OfflineBookCache.decodeDetail(bytes, coordinate)?.also { decoded[fileId] = it }
            }
        }.getOrNull()
        return detail?.takeIf { it.summary.coordinate == coordinate && it.summary.isAudiobook }
    }

    fun prune(albums: Map<String, AudiobookAlbum>) {
        val retained = albums.values.flatMap { listOfNotNull(it.current.fileId, it.pending?.fileId) }.toSet()
        decoded.keys.retainAll(retained)
        details.listFiles()?.filter { it.name.substringBefore('.') !in retained }?.forEach { file ->
            if (file.isFile && !file.delete() && file.exists()) throw IOException("Could not remove the downloaded playlist.")
        }
    }
}

private fun AtomicFile.writeAtomically(bytes: ByteArray) {
    val output = startWrite()
    try {
        output.write(bytes)
        finishWrite(output)
    } catch (failure: Exception) {
        failWrite(output)
        throw failure
    }
}

internal fun audioDigest(bytes: ByteArray): String = buildString(64) {
    for (byte in MessageDigest.getInstance("SHA-256").digest(bytes)) {
        val value = byte.toInt() and 0xff
        append(HEX_DIGITS[value ushr 4])
        append(HEX_DIGITS[value and 0xf])
    }
}

private const val MAX_CATALOG_BYTES = 4 * 1024 * 1024
private const val HEX_DIGITS = "0123456789abcdef"
private val FILE_ID = Regex("[a-f0-9]{64}")
