package eu.decentnewsroom.bookshelf.data.reader

import android.content.Context
import eu.decentnewsroom.bookshelf.data.mercury.AudiobookMetadata
import eu.decentnewsroom.bookshelf.domain.AudiobookTrack
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.PublicationOutlineNode
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.publicationOccurrenceKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/**
 * Reader snapshots for saved books and recently opened temporary books.
 *
 * This cache deliberately excludes [eu.decentnewsroom.bookshelf.domain.NostrEvent]
 * (the signed source event is not needed to render a cached book). Entries are
 * retained under a configurable total storage allowance. A single snapshot is
 * kept even if it exceeds that allowance.
 */
class OfflineBookCache private constructor(
    private val directory: File,
    private val maxEntries: Int,
    initialTotalBytes: Long,
    private val persistAllowance: (Long) -> Unit,
    private val savedCoordinates: () -> Set<String>,
    private val nowMillis: () -> Long,
    private val maxChapters: Int,
) {
    constructor(context: Context, savedCoordinates: () -> Set<String> = { emptySet() }) : this(
        directory = File(File(context.applicationContext.filesDir, STORAGE_DIRECTORY), CACHE_DIRECTORY),
        maxEntries = MAX_ENTRIES,
        initialTotalBytes = context.applicationContext.getSharedPreferences("offline-reader-cache", Context.MODE_PRIVATE)
            .getLong("allowanceBytes", MAX_TOTAL_BYTES).coerceAtLeast(0L),
        persistAllowance = { value -> context.applicationContext.getSharedPreferences("offline-reader-cache", Context.MODE_PRIVATE)
            .edit().putLong("allowanceBytes", value).apply() },
        savedCoordinates = savedCoordinates,
        nowMillis = System::currentTimeMillis,
        maxChapters = MAX_CHAPTERS,
    )

    /** Test and platform-neutral constructor; [cacheRoot] is the app files directory. */
    internal constructor(
        cacheRoot: File,
        cacheDirectoryName: String = CACHE_DIRECTORY,
        maxEntries: Int = MAX_ENTRIES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
        maxChapters: Int = MAX_CHAPTERS,
        savedCoordinates: () -> Set<String> = { emptySet() },
        nowMillis: () -> Long = System::currentTimeMillis,
    ) : this(
        directory = File(File(cacheRoot, STORAGE_DIRECTORY), cacheDirectoryName),
        maxEntries = maxEntries,
        initialTotalBytes = maxTotalBytes,
        persistAllowance = {},
        savedCoordinates = savedCoordinates,
        nowMillis = nowMillis,
        maxChapters = maxChapters,
    )

    private val mutex = Mutex()
    @Volatile private var maxTotalBytes: Long = initialTotalBytes

    /** Zero means no configured total limit. Changes apply when the next snapshot is saved. */
    val storageAllowanceBytes: Long get() = maxTotalBytes

    fun setStorageAllowanceBytes(value: Long) {
        require(value >= 0L)
        persistAllowance(value)
        maxTotalBytes = value
    }

    init {
        require(maxEntries > 0) { "maxEntries must be positive." }
        require(initialTotalBytes >= 0) { "Storage allowance must not be negative." }
        require(maxChapters > 0) { "maxChapters must be positive." }
    }

    /** Saves a complete reader snapshot. Existing snapshots are replaced atomically. */
    suspend fun save(book: BookDetail) = withContext(Dispatchers.IO) {
        mutex.withLock {
            pruneExpired()
            val bytes = encodeDetail(book, Long.MAX_VALUE, maxChapters)
            directory.mkdirs()
            val destination = fileFor(book.summary.coordinate)
            val temporary = File(directory, destination.name + ".tmp")
            try {
                temporary.writeBytes(bytes)
                runCatching {
                    Files.move(temporary.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                }.recoverCatching {
                    Files.move(temporary.toPath(), destination.toPath(), REPLACE_EXISTING)
                }.getOrElse { throw IllegalStateException("Could not update offline book cache.", it) }
            } finally {
                temporary.delete()
            }
            prune(destination)
        }
    }

    /** Returns a valid cached snapshot, or null for a miss/corrupt entry. */
    /** Alias retained for callers that describe this operation as storing a snapshot. */
    suspend fun store(book: BookDetail) = save(book)

    suspend fun load(bookCoordinate: String): BookDetail? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (bookCoordinate.isBlank()) return@withLock null
            pruneExpired()
            val file = fileFor(bookCoordinate)
            if (!file.isFile || file.length() > Int.MAX_VALUE.toLong()) return@withLock null
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@withLock null
            decodeDetail(bytes, bookCoordinate, Long.MAX_VALUE, maxChapters)?.also {
                file.setLastModified(nowMillis())
            }
        }
    }

    /** Searches only available cached chapter text without changing cache eviction order. */
    suspend fun findContentMatches(coordinates: List<String>, query: String): Set<String> = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext emptySet()
        val matches = mutableSetOf<String>()
        for (coordinate in coordinates.distinct()) {
            currentCoroutineContext().ensureActive()
            val book = mutex.withLock {
                val file = fileFor(coordinate)
                if (!file.isFile || file.length() > Int.MAX_VALUE.toLong()) null
                else runCatching { file.readBytes() }.getOrNull()?.let { decodeDetail(it, coordinate, Long.MAX_VALUE, maxChapters) }
            }
            if (book?.chapters?.any { chapter ->
                    chapter.available && (chapter.title.contains(needle, ignoreCase = true) ||
                        chapter.summary?.contains(needle, ignoreCase = true) == true ||
                        chapter.content?.contains(needle, ignoreCase = true) == true)
                } == true) matches.add(coordinate)
        }
        matches
    }

    suspend fun remove(bookCoordinate: String) = withContext(Dispatchers.IO) {
        mutex.withLock { if (bookCoordinate.isNotBlank()) fileFor(bookCoordinate).delete() }
    }

    suspend fun clear(): OfflineBookCacheStats = withContext(Dispatchers.IO) {
        mutex.withLock {
            directory.listFiles()?.forEach { it.deleteRecursively() }
            readStats()
        }
    }

    suspend fun stats(): OfflineBookCacheStats = withContext(Dispatchers.IO) {
        mutex.withLock { pruneExpired(); readStats() }
    }

    private fun pruneExpired() {
        val protectedFiles = savedCoordinates().mapTo(mutableSetOf()) { fileFor(it).name }
        val cutoff = nowMillis() - TEMPORARY_TTL_MILLIS
        snapshotFiles().forEach { file ->
            if (file.name !in protectedFiles && file.lastModified() <= cutoff) file.delete()
        }
    }

    private fun prune(protectedFile: File) {
        val files = snapshotFiles().sortedBy(File::lastModified).toMutableList()
        var totalBytes = files.sumOf(File::length)
        while (files.size > maxEntries || (maxTotalBytes > 0 && totalBytes > maxTotalBytes)) {
            val oldestIndex = files.indexOfFirst { it != protectedFile }
            if (oldestIndex < 0) break
            val oldest = files.removeAt(oldestIndex)
            val size = oldest.length()
            if (!oldest.delete()) break
            totalBytes -= size
        }
    }

    private fun readStats(): OfflineBookCacheStats {
        val files = snapshotFiles()
        return OfflineBookCacheStats(files.size, files.sumOf(File::length))
    }

    private fun snapshotFiles(): List<File> = directory.listFiles { file ->
        file.isFile && file.extension == "json"
    }?.toList().orEmpty()

    private fun fileFor(coordinate: String): File = File(directory, "${sha256(coordinate)}.json")

    @Serializable
    private data class Snapshot(
        val version: Int,
        val coordinate: String,
        val summary: BookSummary,
        val chapters: List<CachedChapter>,
        val availableChapterCount: Int,
        val missingChapterCount: Int,
        val truncated: Boolean,
        val outline: List<PublicationOutlineNode> = emptyList(),
    ) {
        fun toBookDetail() = BookDetail(
            summary = summary,
            chapters = chapters.map(CachedChapter::toBookChapter),
            availableChapterCount = availableChapterCount,
            missingChapterCount = missingChapterCount,
            truncated = truncated,
            outline = outline,
        )

        fun isSafeFor(expectedCoordinate: String, chapterLimit: Int): Boolean {
            if (version !in 1..CACHE_VERSION || coordinate != expectedCoordinate ||
                summary.coordinate != expectedCoordinate || chapters.size > chapterLimit ||
                summary.chapterRefs.size > MAX_OUTLINE_NODES || summary.childRefs.size > MAX_OUTLINE_NODES ||
                availableChapterCount < 0 || missingChapterCount < 0 ||
                availableChapterCount + missingChapterCount != chapters.size ||
                summary.audioDurationSeconds?.let { !summary.isAudiobook || !AudiobookMetadata.isValidDuration(it) } == true ||
                (!summary.isAudiobook && chapters.any { it.audio != null }) ||
                chapters.any { !it.isSafe() } || outline.size > MAX_OUTLINE_NODES
            ) return false
            if (version >= 2 && summary.sectionStreamKnown) {
                if (summary.chapterCount != summary.chapterRefs.size ||
                    (outline.isEmpty() && summary.childRefs.any { it.kind == BookKinds.PUBLICATION_INDEX }) ||
                    outline.any { node ->
                        if (node.isDivision) node.resolution != OutlineResolution.RESOLVED
                        else node.chapterIndex == null || node.resolution !in setOf(
                            OutlineResolution.RESOLVED, OutlineResolution.UNAVAILABLE,
                        )
                    }
                ) return false
            }
            if (outline.isEmpty()) return true // Legacy flat cache, retaining its original completeness rules.
            val ancestors = mutableListOf<PublicationOutlineNode>()
            val keys = HashSet<String>()
            val leaves = ArrayList<PublicationOutlineNode>()
            var leafIndex = 0
            for (node in outline) {
                if (node.depth !in 0..MAX_OUTLINE_DEPTH || node.occurrenceKey.length !in 1..MAX_KEY_CHARS ||
                    !keys.add(node.occurrenceKey) || node.title.length > MAX_TEXT_CHARS ||
                    (node.diagnostic?.length ?: 0) > MAX_TEXT_CHARS || node.depth > ancestors.size
                ) return false
                while (ancestors.size > node.depth) ancestors.removeAt(ancestors.lastIndex)
                val parent = ancestors.lastOrNull()
                if (node.parentKey != parent?.occurrenceKey || parent?.isDivision == false) return false
                if (node.reference.kind != BookKinds.PUBLICATION_INDEX &&
                    node.reference.kind != BookKinds.PUBLICATION_CONTENT) return false
                if (node.reference.coordinate.length > MAX_KEY_CHARS ||
                    node.reference.pubkey.length > MAX_KEY_CHARS || node.reference.identifier.length > MAX_KEY_CHARS ||
                    (node.reference.relay?.length ?: 0) > MAX_KEY_CHARS ||
                    (node.reference.eventId?.length ?: 0) > MAX_KEY_CHARS
                ) return false
                if (node.resolution != OutlineResolution.MALFORMED) {
                    val ref = node.reference
                    if (ref.coordinate != "${ref.kind}:${ref.pubkey}:${ref.identifier}" ||
                        ref.pubkey.length != 64 || !ref.pubkey.all { it in "0123456789abcdefABCDEF" } ||
                        ref.identifier.isBlank() || ref.coordinate.length > MAX_KEY_CHARS ||
                        node.occurrenceKey != publicationOccurrenceKey(parent?.occurrenceKey ?: coordinate, ref.coordinate)
                    ) return false
                }
                if (node.isDivision && node.chapterIndex != null) return false
                if (node.chapterIndex != null) {
                    if (node.chapterIndex != leafIndex++ ||
                        summary.chapterRefs.getOrNull(node.chapterIndex)?.coordinate != node.reference.coordinate
                    ) return false
                    leaves.add(node)
                }
                ancestors.add(node)
            }
            if (leafIndex != summary.chapterRefs.size) return false
            // Earlier hand-built flat snapshots used zero-based positions; live chapter models use one-based.
            val positionBase = chapters.firstOrNull()?.position ?: 1
            if (positionBase !in 0..1) return false
            return chapters.withIndex().all { (index, chapter) ->
                val node = leaves.getOrNull(index)
                node != null && chapter.position == index + positionBase && chapter.occurrenceKey == node.occurrenceKey &&
                    chapter.reference.coordinate == node.reference.coordinate
            }
        }

        companion object {
            fun from(book: BookDetail) = Snapshot(
                version = CACHE_VERSION,
                coordinate = book.summary.coordinate,
                summary = book.summary,
                chapters = book.chapters.map(CachedChapter::from),
                availableChapterCount = book.availableChapterCount,
                missingChapterCount = book.missingChapterCount,
                truncated = book.truncated,
                outline = book.outline,
            )
        }
    }

    @Serializable
    private data class CachedChapter(
        val reference: ChapterReference,
        val position: Int,
        val available: Boolean,
        val title: String,
        val summary: String?,
        val content: String?,
        val id: String?,
        val createdAt: Long?,
        val renderedHtml: String?,
        val occurrenceKey: String = reference.coordinate,
        val audio: AudiobookTrack? = null,
        val isDeferred: Boolean = false,
    ) {
        fun toBookChapter() = BookChapter(
            reference = reference,
            position = position,
            available = available,
            title = title,
            summary = summary,
            content = content,
            id = id,
            createdAt = createdAt,
            renderedHtml = renderedHtml,
            occurrenceKey = occurrenceKey,
            audio = audio,
            isDeferred = isDeferred,
        )

        fun isSafe(): Boolean = position in 0..MAX_OUTLINE_NODES && title.length <= MAX_TEXT_CHARS &&
            occurrenceKey.length in 1..MAX_KEY_CHARS && reference.coordinate.length <= MAX_KEY_CHARS &&
            reference.identifier.length <= MAX_KEY_CHARS && reference.pubkey.length <= MAX_KEY_CHARS &&
            (summary == null || summary.length <= MAX_TEXT_CHARS) &&
            (!isDeferred || (!available && content == null && renderedHtml == null && audio == null)) &&
            (audio == null || (available && AudiobookMetadata.isValidTrack(audio)))

        companion object {
            fun from(chapter: BookChapter) = CachedChapter(
                reference = chapter.reference,
                position = chapter.position,
                available = chapter.available,
                title = chapter.title,
                summary = chapter.summary,
                content = chapter.content,
                id = chapter.id,
                createdAt = chapter.createdAt,
                renderedHtml = chapter.renderedHtml,
                occurrenceKey = chapter.occurrenceKey,
                audio = chapter.audio,
                isDeferred = chapter.isDeferred,
            )
        }
    }

    companion object {
        private const val STORAGE_DIRECTORY = "bookshelf"
        private const val CACHE_DIRECTORY = "reader-cache-v1"
        private const val CACHE_VERSION = 2
        private const val MAX_OUTLINE_NODES = 5_000
        private const val MAX_OUTLINE_DEPTH = 16
        private const val MAX_KEY_CHARS = 16_384
        private const val MAX_ENTRIES = Int.MAX_VALUE
        internal const val TEMPORARY_TTL_MILLIS = 7L * 24 * 60 * 60 * 1000
        // A snapshot can retain placeholders for every leaf in the bounded outline;
        // the outline limit still bounds the number of cached occurrences.
        private const val MAX_CHAPTERS = MAX_OUTLINE_NODES
        private const val LEGACY_CAPPED_CHAPTER_COUNT = 500
        internal const val MAX_DETAIL_BYTES = 64L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 1024L * 1024 * 1024
        private const val MAX_TEXT_CHARS = 1_000_000
        // Persist the known-stream flag even when true, distinguishing refreshed
        // exactly-500-section books from ambiguous pre-tracking cache snapshots.
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

        /** Bounded playlist metadata for download manifests kept outside the reader cache. */
        internal fun encodeDetail(book: BookDetail): ByteArray =
            encodeDetail(book, MAX_DETAIL_BYTES, MAX_CHAPTERS)

        internal fun decodeDetail(bytes: ByteArray, coordinate: String): BookDetail? =
            decodeDetail(bytes, coordinate, MAX_DETAIL_BYTES, MAX_CHAPTERS)

        private fun encodeDetail(book: BookDetail, maxBytes: Long, chapterLimit: Int): ByteArray {
            require(book.summary.coordinate.isNotBlank()) { "Book coordinate must not be blank." }
            require(book.chapters.size <= chapterLimit) { "Book has too many chapters to cache." }
            val snapshot = Snapshot.from(book)
            require(snapshot.isSafeFor(book.summary.coordinate, chapterLimit)) { "Invalid reader outline." }
            val encoded = json.encodeToString(Snapshot.serializer(), snapshot).toByteArray(Charsets.UTF_8)
            require(encoded.size.toLong() <= maxBytes) { "Book snapshot is too large to cache." }
            return encoded
        }

        private fun decodeDetail(bytes: ByteArray, coordinate: String, maxBytes: Long, chapterLimit: Int): BookDetail? {
            if (coordinate.isBlank() || bytes.size.toLong() > maxBytes) return null
            return runCatching {
                val encoded = json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
                val decoded = json.decodeFromJsonElement(Snapshot.serializer(), encoded)
                // Earlier Mercury metadata silently stopped at 500 refs.
                val legacyCappedStream = decoded.summary.chapterCount == LEGACY_CAPPED_CHAPTER_COUNT &&
                    encoded["summary"]?.jsonObject?.containsKey("sectionStreamKnown") != true
                val snapshot = if (legacyCappedStream) decoded.copy(
                    summary = decoded.summary.copy(sectionStreamKnown = false), truncated = true,
                ) else decoded
                snapshot.takeIf { it.isSafeFor(coordinate, chapterLimit) }?.toBookDetail()
            }.getOrNull()
        }

        private fun sha256(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { byte -> "%02x".format(byte) }
        }
    }
}

data class OfflineBookCacheStats(
    val entryCount: Int = 0,
    val sizeBytes: Long = 0,
)




