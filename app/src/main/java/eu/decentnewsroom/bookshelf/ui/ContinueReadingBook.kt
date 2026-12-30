package eu.decentnewsroom.bookshelf.ui

import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.domain.BookSummary

data class ContinueReadingBook(
    val book: BookSummary,
    val progress: ReadingProgress,
)

internal fun mostRecentlyOpenedSavedBook(
    savedBooks: List<BookSummary>,
    readingProgress: Map<String, ReadingProgress>,
    finishedCoordinates: Set<String> = emptySet(),
    rereadingCoordinates: Set<String> = emptySet(),
): ContinueReadingBook? =
    savedBooks
        .filter { it.coordinate !in finishedCoordinates || it.coordinate in rereadingCoordinates }
        .mapNotNull { book -> readingProgress[book.coordinate]?.let { ContinueReadingBook(book, it) } }
        .maxByOrNull { it.progress.updatedAtMillis }
