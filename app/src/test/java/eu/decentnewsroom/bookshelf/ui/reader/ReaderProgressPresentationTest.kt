package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.data.reader.readingPublicationFingerprint
import eu.decentnewsroom.bookshelf.data.reader.resolveBookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reading.TrackedBook
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.chapterReadingProgressLabel
import eu.decentnewsroom.bookshelf.fourChapterBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderProgressPresentationTest {
    @Test
    fun readerShowsLocalChapterAndFurthestTrackedSectionSeparately() {
        val progress = progress(index = 1)
        val synced = tracked(position = 3)
        val presentation = resolveBookReadingPresentation(null, synced, null, fourChapterBook)
        val local = readerPositionPresentation(progress, presentation, fourChapterBook)

        assertEquals("Chapter 2 of 4 | About 25% by chapter position", chapterReadingProgressLabel(progress, local))
        assertEquals(presentation.progressLabel, chapterReadingProgressLabel(progress, presentation))
        assertEquals("Furthest tracked section: 4 of 4", readerFurthestTrackedLabel(progress, synced, fourChapterBook))
        assertNull(readerFurthestTrackedLabel(progress, tracked(position = 1), fourChapterBook))
    }

    @Test
    fun freshReaderKeepsChapterOnePositionDespiteHigherTrackedProgress() {
        val book = fourChapterBook
        val progress = ReadingProgress.initial("book", 4)
        val trackedPresentation = resolveBookReadingPresentation(
            progress = null,
            tracked = tracked(position = 3),
            finished = null,
            book = book,
        )

        val localPresentation = readerPositionPresentation(progress, trackedPresentation, book)

        assertNull(localPresentation.fraction)
        assertFalse(localPresentation.hasStarted)
        assertEquals(
            "Chapter 1 of 4 | Not started",
            chapterReadingProgressLabel(progress, localPresentation),
        )
    }

    @Test
    fun furthestTrackedLabelRequiresKnownOrderAndResolvesReorderedSectionsByEventId() {
        val progress = progress()
        val previous = fourChapterBook.copy(id = "old-edition")
        val synced = tracked(position = 3, book = previous, sectionId = "event-1")
        val unavailable = "Furthest tracked section: unavailable"
        val unknown = fourChapterBook.copy(sectionStreamKnown = false)
        assertEquals("Furthest tracked section: 2 of 4", readerFurthestTrackedLabel(progress, synced, fourChapterBook))
        assertEquals(unavailable, readerFurthestTrackedLabel(progress, synced.copy(sectionId = "missing"), fourChapterBook))
        assertEquals(unavailable, readerFurthestTrackedLabel(progress, tracked(position = 3), unknown))
        assertNull(readerFurthestTrackedLabel(progress, null, fourChapterBook))
    }

    @Test
    fun completedLocalPresentationIsPreservedAndLocalProgressCanReachEnd() {
        val book = fourChapterBook
        val completedProgress = progress(index = 3).copy(
            reachedEnd = true,
            contentFingerprint = "verified-content",
            publicationFingerprint = readingPublicationFingerprint(book),
        )
        val completed = resolveBookReadingPresentation(completedProgress, null, null, book)
        val tracked = resolveBookReadingPresentation(null, tracked(position = 1), null, book)

        val local = readerPositionPresentation(completedProgress, completed, book)
        val fallback = readerPositionPresentation(completedProgress, tracked, book)

        assertEquals("Chapter 4 of 4 | 100% read", chapterReadingProgressLabel(completedProgress, local))
        assertTrue(fallback.isComplete)
        assertFalse(fallback.isMarkedFinished)
        val marked = completed.copy(isMarkedFinished = true)
        assertTrue(readerPositionPresentation(progress(), marked, book).isMarkedFinished)
    }

    private fun progress(index: Int = 0) = ReadingProgress(
        "book", index, 4, 500_000, hasStarted = true, fullChapterCount = 4,
        completeContent = true, chapterCoordinate = "chapter-$index",
    )

    private fun tracked(
        position: Int,
        book: BookSummary? = null,
        sectionId: String? = null,
    ) = TrackedBook(
        bookCoordinate = "book",
        book = book,
        position = position,
        total = 4,
        sectionId = sectionId,
        updatedAt = 1_000L,
    )
}
