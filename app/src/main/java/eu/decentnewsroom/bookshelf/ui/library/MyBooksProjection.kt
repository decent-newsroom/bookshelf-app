package eu.decentnewsroom.bookshelf.ui.library

import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.domain.BookSummary

internal enum class LibrarySort(val title: String) { INDEX("Bookshelf order"), TITLE("Title"), AUTHOR("Author"), PROGRESS("Percentage read"), OPENED("Last opened") }

internal data class LibraryOptions(
    val query: String = "",
    val sort: LibrarySort = LibrarySort.INDEX,
    val descending: Boolean = false,
    val authors: Set<String> = emptySet(),
    val labels: Set<String> = emptySet(),
    val hideRead: Boolean = false,
    val groupLabels: Boolean = false,
) {
    val hasFilters get() = query.isNotBlank() || authors.isNotEmpty() || labels.isNotEmpty() || hideRead
    fun clearFilters() = copy(query = "", authors = emptySet(), labels = emptySet(), hideRead = false)
    fun selectSort(value: LibrarySort) = copy(sort = value, descending = value == LibrarySort.OPENED)
}

private fun savedRows(
    books: List<BookSummary>,
    labelsByBook: Map<String, Set<String>>,
    presentations: Map<String, BookReadingPresentation>,
    progress: Map<String, ReadingProgress>,
    audiobookOpenedAt: Map<String, Long>,
): List<ShelfRow.Saved> =
    books.map { book ->
        ShelfRow.Saved(
            book,
            labelsByBook[book.coordinate].orEmpty(),
            presentations[book.coordinate]?.percentage?.toFloat(),
            presentations[book.coordinate]?.isComplete == true,
            (if (book.isAudiobook) audiobookOpenedAt[book.coordinate] else progress[book.coordinate]?.updatedAtMillis)?.takeIf { it > 0 },
        )
    }

internal fun projectMyBooks(
    books: List<BookSummary>, options: LibraryOptions, labelsByBook: Map<String, Set<String>>,
    presentations: Map<String, BookReadingPresentation>, progress: Map<String, ReadingProgress>,
    contentMatches: Set<String> = emptySet(),
    audiobookOpenedAt: Map<String, Long> = emptyMap(),
): List<BookSummary> {
    return projectShelf(
        savedRows(books, labelsByBook, presentations, progress, audiobookOpenedAt),
        options,
        contentMatches,
    ).map { (it as ShelfRow.Saved).book }
}

internal sealed interface ShelfRow {
    val id: ReaderPublicationId
    val title: String
    val authors: List<String>
    val labels: Set<String>
    val percentage: Float?
    val complete: Boolean
    val openedAt: Long?

    data class Saved(
        val book: BookSummary,
        override val labels: Set<String>,
        override val percentage: Float?,
        override val complete: Boolean,
        override val openedAt: Long?,
    ) : ShelfRow {
        override val id = ReaderPublicationId.Nostr(book.coordinate)
        override val title get() = book.title
        override val authors get() = book.authors
    }

    data class Local(val book: EpubBook, override val percentage: Float? = null, override val openedAt: Long? = null) : ShelfRow {
        override val id = ReaderPublicationId.LocalEpub(book.id)
        override val title get() = book.title
        override val authors get() = listOf(book.author)
        override val labels get() = emptySet<String>()
        override val complete get() = percentage == 100f
    }
}

internal fun projectShelf(rows: List<ShelfRow>, options: LibraryOptions, contentMatches: Set<String> = emptySet()): List<ShelfRow> {
    val query = options.query.trim()
    val filtered = rows.filter { row ->
        (query.isEmpty() || row.title.contains(query, true) || row.authors.any { it.contains(query, true) } ||
            (row is ShelfRow.Saved && row.book.coordinate in contentMatches)) &&
            (options.authors.isEmpty() || row.authors.any { it in options.authors }) &&
            (options.labels.isEmpty() || row.labels.any { it in options.labels }) &&
            (!options.hideRead || !row.complete)
    }
    if (options.sort == LibrarySort.INDEX) return if (options.descending) filtered.reversed() else filtered
    fun key(row: ShelfRow): Comparable<*>? = when (options.sort) {
        LibrarySort.INDEX -> null
        LibrarySort.TITLE -> row.title.lowercase()
        LibrarySort.AUTHOR -> row.authors.firstOrNull()?.takeIf { it.isNotBlank() }?.lowercase()
        LibrarySort.PROGRESS -> row.percentage
        LibrarySort.OPENED -> row.openedAt
    }
    return filtered.sortedWith { a, b ->
        val first = key(a)
        val second = key(b)
        val order = when {
            first == null && second == null -> 0
            first == null -> 1
            second == null -> -1
            else -> {
                @Suppress("UNCHECKED_CAST")
                val value = (first as Comparable<Any>).compareTo(second)
                if (options.descending) -value else value
            }
        }
        if (order != 0) order else compareValuesBy(a, b, { it.title.lowercase() }, {
            when (val id = it.id) {
                is ReaderPublicationId.Nostr -> id.coordinate
                is ReaderPublicationId.LocalEpub -> id.sha256
            }
        })
    }
}

internal data class ShelfProjection(
    val size: Int,
    val groups: List<Pair<String, List<ShelfRow>>>,
    val authors: List<String>,
    val labels: List<String>,
) {
    val hasMatches get() = groups.any { it.second.isNotEmpty() }
}

/** Derive from the current account's labels on each handoff, never retain a previous owner's rows. */
internal fun MyBooksUiState.project(
    books: List<BookSummary>,
    labelsByBook: Map<String, Set<String>>,
    presentations: Map<String, BookReadingPresentation>,
    progress: Map<String, ReadingProgress>,
    audiobookOpenedAt: Map<String, Long>,
): ShelfProjection {
    val all = savedRows(books, labelsByBook, presentations, progress, audiobookOpenedAt) + epubs
    val visible = projectShelf(all, options, contentMatches)
    val groups = if (options.groupLabels) {
        val names = visible.flatMap { it.labels }.distinct().sortedBy { it.lowercase() }
        names.map { name -> name to visible.filter { name in it.labels } } +
            listOf("Unlabeled" to visible.filter { it.labels.isEmpty() }).filter { it.second.isNotEmpty() }
    } else listOf("" to visible)
    return ShelfProjection(
        size = all.size,
        groups = groups,
        authors = (all.flatMap { it.authors }.filter { it.isNotBlank() } + options.authors).distinct().sortedBy { it.lowercase() },
        labels = (labelsByBook.values.flatten() + options.labels).distinct().sortedBy { it.lowercase() },
    )
}
