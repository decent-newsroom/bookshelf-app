package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import org.junit.Assert.*
import org.junit.Test

class ReaderUiStateTest {
    private val reference = ChapterReference("30041:author:part", "author", "part", null, null)
    private val summary = BookSummary(
        id = "index-a", coordinate = "30040:author:book", pubkey = "author", identifier = "book",
        title = "Book", summary = null, authors = emptyList(), coverImageUrl = null, sourceUrl = null,
        language = null, releaseDate = null, version = null, type = "book", topics = emptyList(),
        relay = null, createdAt = 1, chapterCount = 1, chapterRefs = listOf(reference),
    )
    private val chapter = BookChapter(reference, 0, true, "Chapter", null, "Text", "part-a", 1)
    private val book = BookDetail(summary, listOf(chapter), 1, 0, false)
    private val active = ReaderUiState("first", selectedBook = book)
    private val newRevision = book.copy(chapters = listOf(chapter.copy(id = "part-b", content = "New text")))

    @Test fun closeReleasesContentAndAllowsOnlyTheLastReaderToFlush() {
        val closed = active.copy(operation = ReaderOperation.Batch, readerInitialChapterIndex = 0).closed()
        assertTrue(closed.acceptsProgress("first"))
        assertNull(closed.selectedBook)
        assertNull(closed.readerInitialChapterIndex)
        assertFalse(closed.isLoadingChapterBatch)
        assertSame(closed, closed.afterRevisionCheck("first", book, newRevision))

        val opening = ReaderUiState("second", loadingBook = summary)
        assertTrue(opening.isOpening("second"))
        assertFalse(opening.isOpening("first"))
        assertFalse(opening.closed().isOpening("second"))
        assertFalse(opening.acceptsProgress("first"))
        assertFalse(opening.acceptsProgress("second"))
        assertNull(opening.closed().loadingBook)
        val reopened = ReaderUiState("second", selectedBook = book)
        assertFalse(reopened.isOpening("second"))
        assertFalse(reopened.acceptsProgress("first"))
        assertSame(reopened, reopened.afterRevisionCheck("first", book, newRevision))
    }

    @Test fun changedChapterRevisionRequiresConfirmationAndPausesPrefetch() {
        val next = active.afterRevisionCheck("first", book, newRevision)
        assertSame(book, next.selectedBook)
        assertSame(book, next.pendingBookUpdate?.original)
        assertEquals("first", next.pendingBookUpdate?.session)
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
