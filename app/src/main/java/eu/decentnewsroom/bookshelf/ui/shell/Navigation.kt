package eu.decentnewsroom.bookshelf.ui.shell

import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.BookshelfTab

/** The destination behind a reader is also where an unsuccessful open reports its error. */
internal sealed interface Destination {
    val tab: BookshelfTab

    sealed interface Browse : Destination
    data class Tab(override val tab: BookshelfTab) : Browse
    data object Search : Browse {
        override val tab = BookshelfTab.Home
    }
    data object Community : Browse {
        override val tab = BookshelfTab.Home
    }

    data class Resolving(val known: BookSummary?) : Destination {
        override val tab = BookshelfTab.Home
    }

    data class Reader(val publication: ReaderPublicationId, val origin: Browse) : Destination {
        override val tab get() = origin.tab
    }
}

internal val Destination.browseDestination: Destination.Browse
    get() = when (this) {
        is Destination.Browse -> this
        is Destination.Resolving -> Destination.Tab(BookshelfTab.Home)
        is Destination.Reader -> this.origin
    }

internal fun Destination.afterBack(): Destination.Browse = when {
    this is Destination.Reader && publication is ReaderPublicationId.LocalEpub -> origin
    this is Destination.Reader && (origin == Destination.Community || tab == BookshelfTab.Audiobooks) -> origin
    else -> Destination.Tab(BookshelfTab.Home)
}

/** A missing or replaced directory must not leave the UI on an empty detail route. */
internal fun Destination.withoutCommunity(): Destination = when {
    this == Destination.Community -> Destination.Tab(BookshelfTab.Home)
    this is Destination.Reader && origin == Destination.Community -> copy(origin = Destination.Tab(BookshelfTab.Home))
    else -> this
}

internal fun matchingSummary(books: List<BookSummary>, coordinate: String): BookSummary? =
    books.asSequence().filter { it.coordinate == coordinate }
        .minWithOrNull(compareByDescending<BookSummary> { it.createdAt }.thenBy { it.id })
