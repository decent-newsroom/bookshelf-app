package eu.decentnewsroom.bookshelf.ui

import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.data.reader.readingPublicationFingerprint
import eu.decentnewsroom.bookshelf.data.reader.resolveBookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reading.ReadingOwner
import eu.decentnewsroom.bookshelf.data.reading.FinishedBook
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.data.reading.TrackedBook
import eu.decentnewsroom.bookshelf.fourChapterBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookReadingPresentationsTest {
    @Test
    fun localPositionWinsOverTheFurthestTrackedSectionOnSavedAndUnsavedCovers() {
        val book = fourChapterBook
        val progress = ReadingProgress("book", 1, 4, 500, chapterScrollOffsetPx = 20,
            hasStarted = true, fullChapterCount = 4, completeContent = true, chapterCoordinate = "chapter-1")
        val reading = ReadingState(tracked = listOf(TrackedBook("book", book, 3, 4, updatedAt = 2)))
        val positions = mapOf("book" to progress)
        val saved = BookReadingPresentations(positions, reading, listOf(book)).saved.getValue("book")
        assertEquals(25, saved.percentage)
        assertEquals(saved, BookReadingPresentations(positions, reading).forCover(book))
    }

    @Test
    fun accountHandoffHidesOldListsButPreservesDeviceLocalProgress() {
        val old = ReadingState(finished = listOf(FinishedBook("book", finishedAt = 1)))
        val signer = NostrSignerSession("old", "signer")
        val owner = ReadingOwner.Ready(signer)
        val filtered = owner.visibleState(signer.copy(pubkey = "new"), old)
        assertTrue(filtered.finished.isEmpty())
        val progress = ReadingProgress("book", 1, 4, 100, hasStarted = true, fullChapterCount = 4,
            completeContent = true, chapterCoordinate = "chapter-1")
        val result = BookReadingPresentations(mapOf("book" to progress), filtered, listOf(fourChapterBook)).saved
        assertEquals(25, result.getValue("book").percentage)
        assertEquals(old, owner.visibleState(signer, old))
    }

    @Test
    fun onlyDisplayedBooksWithActivityHaveBadges() {
        val history = ReadingState(
            finished = listOf(FinishedBook("hidden", finishedAt = 12), FinishedBook("book", finishedAt = 12)),
        )
        val progress = mapOf("another" to ReadingProgress("another", 1, 4, 500), "book" to ReadingProgress("book", 1, 4, 90_000))
        val displayed = listOf(fourChapterBook, fourChapterBook.copy(coordinate = "unread"))
        val saved = BookReadingPresentations(progress, history, displayed).saved
        assertEquals(setOf("book"), saved.keys)
        assertTrue(saved.getValue("book").isMarkedFinished)
        assertEquals(100, saved.getValue("book").percentage)
    }

    @Test
    fun readerAndCoverAgreeOnCompletionAndRejectAStaleEdition() {
        val original = fourChapterBook
        val progress = ReadingProgress(
            "book", 3, 4, 500, hasStarted = true, fullChapterCount = 4,
            completeContent = true, reachedEnd = true, contentFingerprint = "complete",
            publicationFingerprint = readingPublicationFingerprint(original),
        )
        val revised = original.copy(id = "revised")
        val index = BookReadingPresentations(mapOf("book" to progress), ReadingState(), listOf(original))
        for (edition in listOf(original, revised)) {
            val badge = requireNotNull(index.forCover(edition))
            val reader = resolveBookReadingPresentation(progress, null, null, edition, readingPublicationFingerprint(edition))
            assertEquals(edition == original, badge.isComplete)
            assertEquals(badge, reader)
        }
        assertTrue(index.saved.getValue("book").isComplete)
    }
}
