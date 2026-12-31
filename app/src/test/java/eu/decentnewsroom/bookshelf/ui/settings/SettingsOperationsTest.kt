package eu.decentnewsroom.bookshelf.ui.settings

import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadStats
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationCacheStats
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingCacheStats
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookCacheStats
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCacheStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsOperationsTest {
    private val idle = SettingsUiState(readerPreferences = ReaderPreferences())

    @Test
    fun retryAndClearCannotRunTogether() {
        val retrying = requireNotNull(idle.beginPublication(PendingPublicationOperation.Retrying))
        assertTrue(retrying.isRetrying)
        assertFalse(retrying.isClearingPending)
        assertNull(retrying.beginPublication(PendingPublicationOperation.Clearing))
        assertNull(retrying.beginPublication(PendingPublicationOperation.Retrying))

        val clearing = requireNotNull(idle.beginPublication(PendingPublicationOperation.Clearing))
        assertTrue(clearing.isClearingPending)
        assertFalse(clearing.isRetrying)
        assertNull(clearing.beginPublication(PendingPublicationOperation.Retrying))
        assertNull(clearing.beginStorage(StorageOperation.Refreshing))
    }

    @Test
    fun retryNeedsPendingWorkAndAnAvailableRouteButNoActiveSigner() {
        assertFalse(idle.copy(isOnline = true).canRetryPublications)
        val offline = idle.copy(pendingReviewDetails = listOf("Review A"))
        assertTrue(offline.hasPendingPublications)
        assertFalse(offline.canRetryPublications)
        assertTrue(offline.copy(localRelayUrl = "ws://localhost").canRetryPublications)
        val online = idle.copy(isOnline = true, pendingHighlightDetails = listOf("Highlight A"))
        assertTrue(online.canRetryPublications)
        assertFalse(online.copy(pendingOperation = PendingPublicationOperation.Retrying).canRetryPublications)
        assertFalse(online.copy(pendingOperation = PendingPublicationOperation.Clearing).canRetryPublications)
    }

    @Test
    fun duplicateRefreshesCannotInterruptAnActiveScanOrClear() {
        for (operation in listOf(StorageOperation.Refreshing, StorageOperation.Clearing)) {
            val busy = requireNotNull(idle.beginStorage(operation))
            assertNull(busy.beginStorage(StorageOperation.Refreshing))
            assertNull(busy.beginStorage(StorageOperation.Clearing))
        }
    }

    @Test
    fun delayedScanDoesNotOverwriteNewOutboxCountsOrTheirMessage() {
        val scanning = requireNotNull(idle.beginStorage(StorageOperation.Refreshing))
        val updated = scanning.copy(
            pendingHighlightDetails = listOf("Awaiting a relay"),
            pendingReviewDetails = listOf("Review A", "Review B", "Review C"),
            publicationMessage = "Could not retry pending publications.",
        )
        val finished = updated.finishStorage(StorageStats(epubCacheBytes = 42L), result = null)
        assertEquals(42L, finished.storage.totalBytes)
        assertEquals(1, finished.pendingHighlightCount)
        assertEquals(3, finished.pendingReviewCount)
        assertEquals(updated.publicationMessage, finished.publicationMessage)
        assertFalse(finished.isRefreshingStats)
        assertEquals(finished.storage, finished.finishStorage(null, "Read failed").storage)
    }

    @Test
    fun manualRefreshRecoversAnOutboxReadFailureAndObservesLaterWrites() = runBlocking {
        val revisions = MutableStateFlow(0L)
        val refresh = MutableStateFlow(0L)
        var reads = 0
        val updates = pendingUpdates(revisions, refresh) {
            reads++
            if (reads == 1) error("Disk unavailable")
            revisions.value
        }
        withTimeout(5_000) {
            updates.take(3).collect { result ->
                when (reads) {
                    1 -> {
                        assertTrue(result.isFailure)
                        refresh.value++
                    }
                    2 -> {
                        assertEquals(0L, result.getOrThrow())
                        revisions.value++
                    }
                    3 -> assertEquals(1L, result.getOrThrow())
                }
            }
        }
        assertEquals(3, reads)
    }

    @Test
    fun storageTotalIncludesEveryCache() {
        val stats = StorageStats(
            epubCacheBytes = 1L,
            chapterCacheStats = ChapterHtmlCacheStats(sizeBytes = 2L),
            recommendationCacheStats = BookRecommendationCacheStats(sizeBytes = 4L),
            ratingCacheStats = BookRatingCacheStats(sizeBytes = 8L),
            offlineBookCacheStats = OfflineBookCacheStats(sizeBytes = 16L),
            audiobookDownloadStats = AudiobookDownloadStats(sizeBytes = 32L),
        )
        assertEquals(63L, stats.totalBytes)
    }

    @Test
    fun zeroAllowanceRemainsUnlimitedAndOverflowIsRejected() {
        val bytesPerMb = 1024L * 1024L
        val largest = Long.MAX_VALUE / bytesPerMb
        assertEquals(0L, allowanceBytesFor(0L))
        assertEquals(largest * bytesPerMb, allowanceBytesFor(largest))
        assertNull(allowanceBytesFor(largest + 1L))
        assertNull(allowanceBytesFor(-1L))
    }

    @Test
    fun failedClearReportsTheFailureAndContinuesOnlyWithConfirmedCaches() = runBlocking {
        val cleared = mutableListOf<CacheSelection>()
        val selected = linkedSetOf(CacheSelection.Chapters, CacheSelection.Ratings)
        val message = clearCaches(selected) { cache ->
            cleared += cache
            if (cache == CacheSelection.Chapters) error("Disk unavailable")
        }
        assertEquals(selected.toList(), cleared)
        assertEquals("Could not clear: Chapter formatting. Other selected caches were cleared.", message)
    }

    @Test
    fun cancellationStopsFurtherClears() = runBlocking {
        val attempted = mutableListOf<CacheSelection>()
        try {
            clearCaches(linkedSetOf(CacheSelection.Epub, CacheSelection.Audiobooks)) {
                attempted += it
                throw CancellationException()
            }
            error("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(listOf(CacheSelection.Epub), attempted)
        }
    }
}
