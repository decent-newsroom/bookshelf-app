package eu.decentnewsroom.bookshelf.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.data.reader.resolveBookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.domain.BookSummary

/** Sorting and Continue Reading need saved positions. Other covers resolve only when displayed. */
internal class BookReadingPresentations(
    private val progress: Map<String, ReadingProgress>,
    reading: ReadingState,
    savedBooks: List<BookSummary> = emptyList(),
) {
    private val tracked = reading.tracked.associateBy { it.bookCoordinate }
    private val finished = reading.finished.associateBy { it.bookCoordinate }
    private val savedEditions = savedBooks.associateBy { it.coordinate }
    val saved: Map<String, BookReadingPresentation> = buildMap {
        for ((coordinate, book) in savedEditions) {
            resolve(book)?.let { put(coordinate, it) }
        }
    }

    /** A search or catalog can display a different edition at the same Nostr coordinate. */
    fun forCover(book: BookSummary): BookReadingPresentation? =
        if (savedEditions[book.coordinate] == book) saved[book.coordinate] else resolve(book)

    private fun resolve(book: BookSummary): BookReadingPresentation? {
        val coordinate = book.coordinate
        val local = progress[coordinate]
        val tracking = tracked[coordinate]
        val completion = finished[coordinate]
        if (local == null && tracking == null && completion == null) return null
        return resolveBookReadingPresentation(local, tracking, completion, book)
    }
}

internal val LocalBookReadingPresentations = compositionLocalOf<BookReadingPresentations?> { null }

@Composable
internal fun rememberCoverPresentation(book: BookSummary): BookReadingPresentation? {
    if (book.isAudiobook) return null
    val presentations = LocalBookReadingPresentations.current
    return remember(presentations, book) { presentations?.forCover(book) }
}

@Composable
internal fun WithBookPresentations(
    progress: Map<String, ReadingProgress>,
    reading: ReadingState,
    savedBooks: List<BookSummary> = emptyList(),
    content: @Composable (Map<String, BookReadingPresentation>) -> Unit,
) {
    val presentations = remember(progress, reading.tracked, reading.finished, savedBooks) {
        BookReadingPresentations(progress, reading, savedBooks)
    }
    CompositionLocalProvider(LocalBookReadingPresentations provides presentations) {
        content(presentations.saved)
    }
}
