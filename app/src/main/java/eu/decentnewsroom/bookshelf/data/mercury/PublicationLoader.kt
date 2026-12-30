package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import eu.decentnewsroom.bookshelf.domain.PublicationChildReference

internal const val BOOK_CHAPTER_BATCH_SIZE = 50
private const val MAX_CHAPTERS = 500

internal data class ResolvedPublication(
    val detail: BookDetail,
    val indexes: Map<String, NostrEvent>,
)

/** Expand an outline once, then fill it in publisher order, preserving repeated occurrences. */
internal class PublicationLoader(
    private val apiClient: MercuryApiClient,
    private val mapper: PublicationMapper,
    private val references: PublicationReferenceResolver,
    private val chapterEventSource: ChapterEventSource?,
) {
    suspend fun getBook(eventId: String): BookDetail? {
        val indexEvent = apiClient.getEvent(eventId.lowercase(), BookKinds.PUBLICATION_INDEX) ?: return null
        val book = mapper.mapIndexEvent(indexEvent) ?: return null
        return openBook(book)
    }

    /**
     * Opens an already-resolved publication index without requiring its event to be mirrored by Mercury.
     * This lets independently published books saved through a verified relay retain their chapter relay hints.
     */
    suspend fun openBook(book: BookSummary): BookDetail = resolveBook(book).detail

    /** Check the root revision while retaining the bounded, initial chapter load. */
    suspend fun openLatestBook(book: BookSummary): BookDetail {
        val reference = PublicationChildReference(BookKinds.PUBLICATION_INDEX, book.coordinate,
            book.pubkey, book.identifier, book.discoveryRelayHint ?: book.relay)
        val latest = references.fetchLatestIndex(reference)?.let(mapper::mapIndexEvent)
        val baseline = listOfNotNull(book, latest)
            .maxWith(compareBy<BookSummary> { it.createdAt }.thenBy { it.id })
            .copy(discoveryRelayHint = book.discoveryRelayHint)
        return resolveBook(baseline).detail
    }

    internal suspend fun retryAudiobookChapters(detail: BookDetail): BookDetail =
        resolveBook(detail.summary, previousChapters = detail.chapters).detail

    /** Retry unresolved index branches without changing the publication root. */
    suspend fun retryOutline(detail: BookDetail): BookDetail {
        val byKey = detail.outline.associateBy { it.occurrenceKey }
        val priority = mutableSetOf<String>()
        detail.outline.filter { node -> node.isDivision && node.resolution in setOf(
            OutlineResolution.UNAVAILABLE, OutlineResolution.TIMEOUT, OutlineResolution.STALE,
            OutlineResolution.LIMIT,
        ) }.forEach { unresolved ->
            var node: eu.decentnewsroom.bookshelf.domain.PublicationOutlineNode? = unresolved
            while (node != null) {
                priority += node.reference.coordinate
                node = node.parentKey?.let(byKey::get)
            }
        }
        return resolveBook(detail.summary, previousChapters = detail.chapters,
            priorityCoordinates = priority).detail
    }

    /** Explicit refresh follows coordinates, ignoring historical event-ID hints. */
    suspend fun refreshBook(book: BookSummary): BookDetail {
        val reference = PublicationChildReference(BookKinds.PUBLICATION_INDEX, book.coordinate,
            book.pubkey, book.identifier, book.discoveryRelayHint ?: book.relay)
        val event = references.fetchLatestIndex(reference)
            ?: throw MercuryApiException("The current book index is unavailable.")
        val latest = mapper.mapIndexEvent(event)
            ?: throw MercuryApiException("The current book index is invalid.")
        if (latest.createdAt < book.createdAt || (latest.createdAt == book.createdAt && latest.id < book.id)) {
            throw MercuryApiException("Only an older book index is available.")
        }
        return resolveBook(latest.copy(discoveryRelayHint = book.discoveryRelayHint), refresh = true).detail
    }

    suspend fun loadForBroadcast(book: BookSummary): ResolvedPublication =
        resolveBook(book, forBroadcast = true)

    private suspend fun resolveBook(
        book: BookSummary,
        refresh: Boolean = false,
        forBroadcast: Boolean = false,
        previousChapters: List<BookChapter> = emptyList(),
        priorityCoordinates: Set<String> = emptySet(),
    ): ResolvedPublication {
        val structure = PublicationOutlineResolver(fetchIndex = { reference ->
            suspend fun load(ref: PublicationChildReference): NostrEvent? =
                if (refresh) references.fetchLatestIndex(ref.copy(eventId = null)) else references.fetchIndex(ref)
            load(reference) ?: book.discoveryRelayHint?.takeIf { it != reference.relay }
                ?.let { load(reference.copy(relay = it)) }
        }, priorityCoordinates = priorityCoordinates).resolve(book)
        val leafNodes = structure.outline.filter { it.chapterIndex != null }
        val allRefs = leafNodes.map { it.reference.asChapter() }
        val initialLimit = when {
            refresh && !book.isAudiobook -> allRefs.size
            book.isAudiobook || forBroadcast -> MAX_CHAPTERS
            else -> BOOK_CHAPTER_BATCH_SIZE
        }
        val refs = allRefs.take(initialLimit).map { if (refresh) it.copy(eventId = null) else it }
        val loaded = if (refresh && !book.isAudiobook) {
            loadRefreshChapters(refs, book.discoveryRelayHint)
        } else {
            loadChapterReferences(refs, previousChapters, refresh, book.isAudiobook,
                keepSourceEvents = !book.isAudiobook || forBroadcast, sourceRelay = book.discoveryRelayHint)
        }
        val chapters = if (book.isAudiobook || refresh || forBroadcast) {
            loaded.mapIndexed { index, chapter -> chapter.copy(occurrenceKey = leafNodes[index].occurrenceKey) }
        } else {
            allRefs.mapIndexed { index, ref ->
                loaded.getOrNull(index)?.copy(occurrenceKey = leafNodes[index].occurrenceKey)
                    ?: mapper.mapChapter(ref, null, index + 1, false).copy(
                        occurrenceKey = leafNodes[index].occurrenceKey, isDeferred = true)
            }
        }
        val loadedNodes = structure.outline.map { node ->
            node.chapterIndex?.let { chapters.getOrNull(it) }?.let { chapter ->
                node.copy(title = chapter.title, eventId = chapter.id,
                    resolution = if (node.resolution != OutlineResolution.RESOLVED) node.resolution
                        else if (chapter.available || chapter.isDeferred) OutlineResolution.RESOLVED else OutlineResolution.UNAVAILABLE,
                    diagnostic = node.diagnostic ?: if (chapter.available || chapter.isDeferred) null else "Chapter body is unavailable.")
            } ?: node
        }
        val available = chapters.count(BookChapter::available)
        val detail = BookDetail(
            summary = book.copy(chapterRefs = allRefs, chapterCount = allRefs.size,
                sectionStreamKnown = structure.complete,
                structureFingerprint = structure.fingerprint.takeIf {
                    !structure.complete || book.directChildren.any { it.kind == BookKinds.PUBLICATION_INDEX }
                }),
            chapters = chapters,
            availableChapterCount = available,
            missingChapterCount = chapters.size - available,
            truncated = allRefs.size > initialLimit,
            outline = loadedNodes,
        )
        return ResolvedPublication(detail, structure.indexes)
    }

    /** Fetch each distinct coordinate once in bounded pages. */
    private suspend fun loadRefreshChapters(refs: List<ChapterReference>, sourceRelay: String?): List<BookChapter> {
        val unique = refs.distinctBy { it.coordinate }
        val selected = mutableMapOf<String, BookChapter>()
        for (page in unique.chunked(BOOK_CHAPTER_BATCH_SIZE)) {
            val chapters = loadChapterReferences(page, emptyList(), refresh = true,
                audiobook = false, keepSourceEvents = true, sourceRelay = sourceRelay)
            chapters.forEach { chapter ->
                selected[chapter.reference.coordinate] = chapter
            }
        }
        return refs.mapIndexed { index, ref ->
            selected.getValue(ref.coordinate).copy(reference = ref, position = index + 1)
        }
    }

    private suspend fun loadChapterReferences(
        refs: List<ChapterReference>,
        previousChapters: List<BookChapter>,
        refresh: Boolean,
        audiobook: Boolean,
        keepSourceEvents: Boolean,
        sourceRelay: String? = null,
    ): List<BookChapter> {
        val previousByCoordinate = previousChapters.filter(BookChapter::available).associateBy { it.reference.coordinate }
        val retained = refs.distinctBy { it.coordinate }.mapNotNull { ref ->
            previousByCoordinate[ref.coordinate]?.takeIf {
                ref.eventId == null || ref.eventId == it.reference.eventId || ref.eventId.equals(it.id, ignoreCase = true)
            }?.let { ref.coordinate to it }
        }.toMap()
        val unresolved = refs.filterNot { it.coordinate in retained }
        val candidates = mutableListOf<NostrEvent>()
        if (unresolved.isNotEmpty()) chapterEventSource?.let { source ->
            candidates += captureNonCancellation {
                source.fetchChaptersWithSourceRelay(unresolved.distinctBy { it.coordinate }, sourceRelay)
            }.getOrDefault(emptyList())
        }
        fun matching(ref: ChapterReference): List<NostrEvent> = candidates.filter {
            matchesPublicationChild(it, PublicationChildReference.fromChapter(ref))
        }
        val missingIds = unresolved.filter { ref ->
            ref.eventId != null && matching(ref).none { it.id.equals(ref.eventId, true) }
        }.mapNotNull { it.eventId }.distinct()
        if (missingIds.isNotEmpty()) candidates += captureNonCancellation {
            apiClient.getEventsByIds(missingIds, allowPartial = true)
        }.getOrDefault(emptyList())
        val missingCoordinates = unresolved.filter { refresh || matching(it).isEmpty() }.map { it.coordinate }.distinct()
        if (missingCoordinates.isNotEmpty()) candidates += captureNonCancellation {
            apiClient.getChaptersByCoordinates(missingCoordinates, allowPartial = true)
        }.getOrDefault(emptyList())
        // Freeze one revision per coordinate, even if that coordinate occurs under multiple divisions.
        val selected = unresolved.distinctBy { it.coordinate }.associate { ref ->
            val events = matching(ref)
            ref.coordinate to (ref.eventId?.let { id -> events.firstOrNull { it.id.equals(id, true) } }
                ?: events.maxWithOrNull(compareBy<NostrEvent> { it.createdAt }.thenBy { it.id }))
        }
        return refs.mapIndexed { index, ref ->
            val event = selected[ref.coordinate]
            val chapter = retained[ref.coordinate] ?: mapper.mapChapter(ref, event, index + 1, audiobook)
            chapter.copy(reference = ref, position = index + 1,
                sourceEvent = if (keepSourceEvents) event ?: chapter.sourceEvent else null, isDeferred = false)
        }
    }

    /** Load a bounded page without re-resolving the publication outline. */
    suspend fun loadChapterBatch(detail: BookDetail, targetIndex: Int): BookDetail {
        require(!detail.summary.isAudiobook && targetIndex in detail.chapters.indices)
        val start = targetIndex / BOOK_CHAPTER_BATCH_SIZE * BOOK_CHAPTER_BATCH_SIZE
        val end = minOf(start + BOOK_CHAPTER_BATCH_SIZE, detail.chapters.size)
        val requested = detail.chapters.subList(start, end)
        val fetch = requested.filter { !it.available }
        if (fetch.isEmpty()) return detail
        val loaded = loadChapterReferences(fetch.map { it.reference }, emptyList(), refresh = false,
            audiobook = false, keepSourceEvents = true, sourceRelay = detail.summary.discoveryRelayHint)
        val replacements = fetch.indices.associate { index -> fetch[index].occurrenceKey to loaded[index] }
        val chapters = detail.chapters.map { old ->
            replacements[old.occurrenceKey]?.copy(position = old.position, occurrenceKey = old.occurrenceKey) ?: old
        }
        val outline = detail.outline.map { node ->
            node.chapterIndex?.let { chapters.getOrNull(it) }?.let { chapter ->
                node.copy(title = chapter.title, eventId = chapter.id,
                    resolution = if (chapter.available || chapter.isDeferred) OutlineResolution.RESOLVED else OutlineResolution.UNAVAILABLE,
                    diagnostic = if (chapter.available || chapter.isDeferred) null else "Chapter body is unavailable.")
            } ?: node
        }
        val available = chapters.count(BookChapter::available)
        return detail.copy(chapters = chapters, outline = outline, availableChapterCount = available,
            missingChapterCount = chapters.size - available,
            truncated = chapters.any(BookChapter::isDeferred) || detail.summary.chapterRefs.size > chapters.size)
    }
}
