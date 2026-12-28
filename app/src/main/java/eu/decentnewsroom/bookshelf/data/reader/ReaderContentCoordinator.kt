package eu.decentnewsroom.bookshelf.data.reader


import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.mercury.BOOK_CHAPTER_BATCH_SIZE
import kotlinx.coroutines.CancellationException
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCache
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import eu.decentnewsroom.bookshelf.domain.PublicationOutlineNode
import eu.decentnewsroom.bookshelf.domain.effectiveOutline

class ReaderContentCoordinator(
    private val repository: MercuryBookRepository,
    private val offlineBookCache: OfflineBookCache,
    private val chapterHtmlCache: ChapterHtmlCache,
    private val isInternetAvailable: () -> Boolean,
) {
    /** Return a retained snapshot without waiting for network or rendering work. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun cached(book: BookSummary, isSaved: Boolean): BookDetail? =
        offlineBookCache.load(book.coordinate)

    /** Refresh a displayed snapshot without writing over concurrent reader downloads. */
    suspend fun refreshOpened(cached: BookDetail, book: BookSummary): BookDetail {
        check(isInternetAvailable())
        val baseline = listOf(cached.summary, book)
            .maxWith(compareBy<BookSummary> { it.createdAt }.thenBy { it.id })
            .copy(discoveryRelayHint = book.discoveryRelayHint ?: cached.summary.discoveryRelayHint)
        val remote = repository.openLatestBook(baseline)
        val previous = cached.chapters.associateBy { it.reference.coordinate }
        val chapters = remote.chapters.map { chapter ->
            val old = previous[chapter.reference.coordinate]
            if (old != null && old.available && old.matchesPinnedRevision(chapter) &&
                old.createdAt != null && chapter.createdAt != null &&
                (old.createdAt > chapter.createdAt ||
                    (old.createdAt == chapter.createdAt && old.id.orEmpty() > chapter.id.orEmpty()))) {
                old.copy(reference = chapter.reference, position = chapter.position, occurrenceKey = chapter.occurrenceKey)
            } else chapter
        }
        return prepareForDisplay(mergeReaderSnapshots(cached, remote.copy(chapters = chapters)))
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun open(book: BookSummary, isSaved: Boolean): BookDetail {
        val cached = offlineBookCache.load(book.coordinate)
        if (!isInternetAvailable()) {
            val saved = cached ?: throw OfflineBookUnavailableException
            return if (saved.summary.isAudiobook) saved else chapterHtmlCache.renderNormalizedBlocks(saved)
        }
        val remote = try {
            repository.openBook(book.copy(discoveryRelayHint = book.discoveryRelayHint ?: cached?.summary?.discoveryRelayHint))
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            cached ?: throw exception
        }
        val detail = prepareForDisplay(mergeReaderSnapshots(cached, remote))
        saveSnapshot(detail)
        return detail
    }

    suspend fun cacheOpenedBook(detail: BookDetail) = saveSnapshot(detail)

    /** Load a bounded group of chapters, retaining downloaded groups in the saved snapshot. */
    suspend fun loadChapterBatch(detail: BookDetail, index: Int, isSaved: Boolean): BatchLoadResult {
        check(isInternetAvailable()) { "Connect to the internet to load more chapters." }
        val loaded = prepareForDisplay(repository.loadChapterBatch(detail, index))
        if (!isSaved) return BatchLoadResult(loaded, true)
        val saved = try {
            val previous = offlineBookCache.load(detail.summary.coordinate)
            val combined = mergeReaderSnapshots(previous, loaded)
            offlineBookCache.save(combined)
            true
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            false
        }
        return BatchLoadResult(loaded, saved)
    }

    suspend fun retryOutline(detail: BookDetail, isSaved: Boolean): BatchLoadResult {
        check(isInternetAvailable()) { "Connect to the internet to retry the book outline." }
        val refreshed = prepareForDisplay(mergeReaderSnapshots(detail, repository.retryOutline(detail)))
        if (!isSaved) return BatchLoadResult(refreshed, true)
        return BatchLoadResult(refreshed, try {
            val previous = offlineBookCache.load(detail.summary.coordinate)
            offlineBookCache.save(mergeReaderSnapshots(previous, refreshed))
            true
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            false
        })
    }

    /** Persist each batch atomically so cancellation or a failed download retains earlier batches. */
    suspend fun downloadRemainingChapters(detail: BookDetail): BatchDownloadResult {
        check(isInternetAvailable()) { "Connect to the internet to download chapters." }
        var current = detail
        var stored = mergeReaderSnapshots(offlineBookCache.load(detail.summary.coordinate), detail)
        offlineBookCache.save(stored)
        for (index in stored.chapters.indices step BOOK_CHAPTER_BATCH_SIZE) {
            if (!isInternetAvailable()) throw IllegalStateException("Internet connection was lost.")
            val end = minOf(index + BOOK_CHAPTER_BATCH_SIZE, stored.chapters.size)
            if (stored.chapters.subList(index, end).all { it.available }) continue
            current = repository.loadChapterBatch(current, index)
            current = prepareForDisplay(current)
            stored = mergeReaderSnapshots(stored, current)
            offlineBookCache.save(stored)
        }
        return BatchDownloadResult(stored, stored.chapters.count { !it.available }, stored.summary.sectionStreamKnown)
    }

    suspend fun retryAudiobookChapters(detail: BookDetail): BookDetail {
        check(isInternetAvailable()) { "Connect to the internet to retry missing chapters." }
        return mergeReaderSnapshots(detail, repository.retryAudiobookChapters(detail))
    }

    suspend fun refresh(book: BookSummary): BookDetail {
        if (!isInternetAvailable()) throw IllegalStateException("Connect to the internet to refresh this book.")
        val cached = offlineBookCache.load(book.coordinate)
        val detail = fetchCompleteUpdate(book, cached)
        // Unlike ordinary opening, refresh must report persistence failures to its caller.
        offlineBookCache.save(detail)
        return detail
    }

    suspend fun fetchCompleteUpdate(book: BookSummary, cached: BookDetail?): BookDetail {
        if (!isInternetAvailable()) throw IllegalStateException("Connect to the internet to refresh this book.")
        val baseline = listOfNotNull(book, cached?.summary)
            .maxWith(compareBy<BookSummary> { it.createdAt }.thenBy { it.id })
            .copy(discoveryRelayHint = book.discoveryRelayHint ?: cached?.summary?.discoveryRelayHint)
        val remote = repository.refreshBook(baseline)
        check(remote.summary.sectionStreamKnown && !remote.truncated && remote.missingChapterCount == 0) {
            "The full updated book could not be downloaded. Your existing copy has been kept."
        }
        check(cached == null || !remote.hasOlderChaptersThan(cached)) {
            "Only older chapters are available. Your existing copy has been kept."
        }
        return prepareForDisplay(remote)
    }

    suspend fun saveConfirmedUpdate(detail: BookDetail) = offlineBookCache.save(detail)

    private suspend fun prepareForDisplay(detail: BookDetail): BookDetail =
        if (detail.summary.isAudiobook) detail else chapterHtmlCache.renderBook(detail)

    private suspend fun saveSnapshot(detail: BookDetail) {
        try {
            val previous = offlineBookCache.load(detail.summary.coordinate)
            // A failed expansion must not replace a more useful durable offline copy.
            if (!detail.summary.sectionStreamKnown && previous != null &&
                previous.chapters.count(BookChapter::available) > detail.chapters.count(BookChapter::available)
            ) return
            offlineBookCache.save(mergeReaderSnapshots(previous, detail))
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // A capacity or storage failure must not prevent reading or saving the book itself.
        }
    }

}

data class BatchLoadResult(val detail: BookDetail, val saved: Boolean)
data class BatchDownloadResult(val detail: BookDetail, val missing: Int, val structureComplete: Boolean)

object OfflineBookUnavailableException : IllegalStateException()

/** Ignore rendering, cache paths, and newly available bodies when detecting publisher changes. */
internal fun hasReaderPublicationChanges(previous: BookDetail, updated: BookDetail): Boolean {
    if (previous.summary.id != updated.summary.id) return true
    val oldChapters = previous.chapters.associateBy { it.reference.coordinate }
    return updated.chapters.any { chapter ->
        val old = oldChapters[chapter.reference.coordinate]
        old?.available == true && chapter.available && old.id != null && chapter.id != null && old.id != chapter.id
    }
}

internal fun BookDetail.hasOlderChaptersThan(baseline: BookDetail): Boolean {
    val previousChapters = baseline.chapters.associateBy { it.reference.coordinate }
    return chapters.any { chapter ->
        val previous = previousChapters[chapter.reference.coordinate]
        previous?.createdAt != null && chapter.createdAt != null &&
            (chapter.createdAt < previous.createdAt ||
                (chapter.createdAt == previous.createdAt && chapter.id.orEmpty() < previous.id.orEmpty()))
    }
}

/** Current complete structure is authoritative; fallback is confined to unresolved matching branches. */
internal fun mergeReaderSnapshots(cached: BookDetail?, remote: BookDetail): BookDetail {
    if (cached == null || cached === remote || cached.summary.isAudiobook != remote.summary.isAudiobook) return remote
    val cachedByOccurrence = cached.chapters.associateBy { it.occurrenceKey }
    val cachedByCoordinate = cached.chapters.associateBy { it.reference.coordinate }
    val remoteByOccurrence = remote.chapters.associateBy { it.occurrenceKey }
    val remoteByCoordinate = remote.chapters.associateBy { it.reference.coordinate }
    val oldOutline = cached.effectiveOutline()
    val nodes = mutableListOf<PublicationOutlineNode>()
    var grafted = false
    var fallbackNodeCount = 0
    val currentOutline = remote.effectiveOutline()
    for ((nodeIndex, node) in currentOutline.withIndex()) {
        nodes.add(node)
        if (!node.isDivision || node.resolution == OutlineResolution.RESOLVED ||
            node.resolution == OutlineResolution.CYCLE || node.resolution == OutlineResolution.MALFORMED
        ) continue
        // A previous fallback (or a partial resolver result) already carries this branch.
        // Grafting it again would duplicate occurrence keys and reader rows.
        if (currentOutline.getOrNull(nodeIndex + 1)?.depth?.let { it > node.depth } == true) continue
        val oldIndex = oldOutline.indexOfFirst {
            it.occurrenceKey == node.occurrenceKey && it.reference.coordinate == node.reference.coordinate
        }
        if (oldIndex < 0) continue
        val descendants = oldOutline.drop(oldIndex + 1).takeWhile { it.depth > node.depth }
        if (descendants.isEmpty() || currentOutline.size + fallbackNodeCount + descendants.size > 5_000) continue
        nodes[nodes.lastIndex] = node.copy(resolution = OutlineResolution.STALE,
            diagnostic = "Cached division; current structure is unavailable.")
        nodes.addAll(descendants.map {
            if (it.resolution == OutlineResolution.MALFORMED) it else it.copy(resolution = OutlineResolution.STALE)
        })
        fallbackNodeCount += descendants.size
        grafted = true
    }
    if (!grafted) {
        var staleBody = false
        val chapters = remote.chapters.map { chapter ->
            if (chapter.available) chapter else {
                val fallback = cachedByOccurrence[chapter.occurrenceKey]
                    ?: cachedByCoordinate[chapter.reference.coordinate]
                fallback?.takeIf { it.available && it.matchesPinnedRevision(chapter) }?.let {
                    if (!chapter.isDeferred) staleBody = true
                    it.copy(reference = chapter.reference, position = chapter.position,
                        occurrenceKey = chapter.occurrenceKey)
                } ?: chapter
            }
        }
        val available = chapters.count(BookChapter::available)
        return remote.copy(chapters = chapters, availableChapterCount = available,
            missingChapterCount = chapters.size - available,
            truncated = (remote.truncated && chapters.size < remote.summary.chapterCount) ||
                chapters.any(BookChapter::isDeferred) || staleBody)
    }
    var ordinal = 0
    val outline = nodes.map { node ->
        if (node.chapterIndex != null) node.copy(chapterIndex = ordinal++) else node
    }
    val leaves = outline.filter { it.chapterIndex != null }
    val chapters = leaves.map { node ->
        val fresh = remoteByOccurrence[node.occurrenceKey] ?: remoteByCoordinate[node.reference.coordinate]
        val old = cachedByOccurrence[node.occurrenceKey] ?: cachedByCoordinate[node.reference.coordinate]
        val chapter = fresh?.takeIf(BookChapter::available)
            ?: old?.takeIf { it.available && (fresh == null || it.matchesPinnedRevision(fresh)) }
            ?: fresh ?: old
        chapter?.copy(reference = node.reference.asChapter(), position = node.chapterIndex!! + 1,
            occurrenceKey = node.occurrenceKey) ?: BookChapter(node.reference.asChapter(), node.chapterIndex!! + 1,
            false, node.title, null, null, null, null, occurrenceKey = node.occurrenceKey)
    }
    val available = chapters.count(BookChapter::available)
    return remote.copy(
        summary = remote.summary.copy(chapterRefs = leaves.map { it.reference.asChapter() },
            chapterCount = leaves.size, sectionStreamKnown = false),
        outline = outline, chapters = chapters, availableChapterCount = available,
        missingChapterCount = chapters.size - available, truncated = remote.truncated,
    )
}

private fun BookChapter.matchesPinnedRevision(current: BookChapter): Boolean {
    val expected = current.reference.eventId ?: return true
    return expected.equals(id ?: reference.eventId, ignoreCase = true)
}
