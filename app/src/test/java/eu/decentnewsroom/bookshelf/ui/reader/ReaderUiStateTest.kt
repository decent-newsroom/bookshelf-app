package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.testBook
import org.junit.Assert.*
import org.junit.Test

class ReaderUiStateTest {
    private val reference = ChapterReference("30041:author:part", "author", "part", null, null)
    private val summary = testBook(id = "index-a", chapterRefs = listOf(reference))
    private val chapter = BookChapter(reference, 0, true, "Chapter", null, "Text", "part-a", 1)
    private val book = BookDetail(summary, listOf(chapter), 1, 0, false)
    private val active = ReaderUiState.Reading("first", book)
    private val newRevision = book.copy(chapters = listOf(chapter.copy(id = "part-b", content = "New text")))

    @Test fun closeReleasesContentAndAllowsOnlyTheLastReaderToFlush() {
        val closed = active.copy(operation = ReaderOperation.Batch, readerInitialChapterIndex = 0).closed()
        assertTrue(closed.acceptsProgress("first"))
        assertNull(closed.selectedBook)
        assertNull(closed.readerInitialChapterIndex)
        assertFalse(closed.isLoadingChapterBatch)
        assertSame(closed, closed.afterRevisionCheck("first", book, newRevision))

        val opening = ReaderUiState.Opening("second", summary)
        assertTrue(opening.isOpening("second"))
        assertFalse(opening.isOpening("first"))
        assertFalse(opening.acceptsProgress("first"))
        assertFalse(opening.acceptsProgress("second"))
        val reopened = ReaderUiState.Reading("second", book)
        assertFalse(reopened.isOpening("second"))
        assertFalse(reopened.acceptsProgress("first"))
        assertSame(reopened, reopened.afterRevisionCheck("first", book, newRevision))
    }

    @Test fun canceledOrFailedOpeningCannotFlushOrAcceptLateReaderWork() {
        val opening = ReaderUiState.Opening("pending", summary)
        assertTrue(opening.isLoadingBook)
        for (closed in listOf(opening.interrupted(), opening.closed())) {
            assertTrue(closed is ReaderUiState.Closed)
            assertFalse(closed.isOpening("pending"))
            assertFalse(closed.acceptsProgress("pending"))
            assertFalse(closed.acceptsProgress(""))
            assertNull(closed.loadingBook)
            assertSame(closed, closed.positioned("pending", book))
            assertSame(closed, closed.afterRevisionCheck("pending", book, newRevision))
        }
    }

    @Test fun interruptionPreservesTheResumeTargetUntilThisOpeningIsPositioned() {
        val restoring = ReaderUiState.Reading("restored", book, readerInitialChapterIndex = 0, operation = ReaderOperation.Batch)
        val interrupted = restoring.interrupted()
        assertSame(book, interrupted.selectedBook)
        assertTrue(interrupted.acceptsProgress("restored"))
        assertFalse(interrupted.isLoadingChapterBatch)
        assertEquals(0, interrupted.readerInitialChapterIndex)
        assertSame(interrupted, interrupted.positioned("first", book))
        val otherBook = book.copy(summary = summary.copy(coordinate = "30040:author:other"))
        assertSame(interrupted, interrupted.positioned("restored", otherBook))
        val positioned = interrupted.positioned("restored", book)
        assertNull(positioned.readerInitialChapterIndex)
        assertSame(book, positioned.selectedBook)
    }

    @Test fun changedChapterRevisionRequiresConfirmationAndPausesPrefetch() {
        val next = active.afterRevisionCheck("first", book, newRevision)
        assertSame(book, next.selectedBook)
        assertSame(book, next.pendingBookUpdate?.original)
        assertEquals("first", next.pendingBookUpdate?.session)
        assertSame(next, next.interrupted())
        assertFalse(next.canApplyBackground("first", book))
        assertNull(next.closed().pendingBookUpdate)
    }

    @Test fun missingBodyCanBeFilledWithoutChangingEditionOrTarget() {
        val incomplete = book.copy(
            chapters = listOf(chapter.copy(available = false, content = null, id = null)),
            availableChapterCount = 0, missingChapterCount = 1,
        )
        val pending = active.copy(selectedBook = incomplete, readerInitialChapterIndex = 0)
        val next = pending.afterRevisionCheck("first", incomplete, book)
        assertSame(book, next.selectedBook)
        assertEquals(0, next.readerInitialChapterIndex)
        assertNull(next.pendingBookUpdate)
    }

    @Test fun manualReaderOperationsAndReplacedSnapshotsRejectLateRefreshes() {
        val busy = active.copy(operation = ReaderOperation.Download)
        assertSame(busy, busy.afterRevisionCheck("first", book, newRevision))
        val replacement = active.copy(selectedBook = book.copy())
        assertSame(replacement, replacement.afterRevisionCheck("first", book, newRevision))
    }
}
