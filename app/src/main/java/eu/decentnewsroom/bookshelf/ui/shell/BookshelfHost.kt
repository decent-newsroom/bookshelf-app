package eu.decentnewsroom.bookshelf.ui.shell

import androidx.lifecycle.ViewModelProvider
import eu.decentnewsroom.bookshelf.data.discovery.CommunityShelf
import eu.decentnewsroom.bookshelf.data.epub.EpubDerivativeCache
import eu.decentnewsroom.bookshelf.data.epub.EpubReadingStore
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchResult
import eu.decentnewsroom.bookshelf.data.onboarding.OnboardingTipStore
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.BookshelfTab
import eu.decentnewsroom.bookshelf.ui.account.AccountViewModel
import eu.decentnewsroom.bookshelf.ui.activeReadingState
import eu.decentnewsroom.bookshelf.ui.account.LabelViewModel
import eu.decentnewsroom.bookshelf.ui.books.BookDetailsViewModel
import eu.decentnewsroom.bookshelf.ui.highlights.HighlightViewModel
import eu.decentnewsroom.bookshelf.ui.home.HomeViewModel
import eu.decentnewsroom.bookshelf.ui.library.MyBooksViewModel
import eu.decentnewsroom.bookshelf.ui.reader.ReaderMedia
import eu.decentnewsroom.bookshelf.ui.reader.ReaderOpenTarget
import eu.decentnewsroom.bookshelf.ui.reader.ReaderViewModel
import eu.decentnewsroom.bookshelf.ui.reading.ReadingActionsViewModel
import eu.decentnewsroom.bookshelf.ui.search.SearchViewModel
import kotlinx.coroutines.flow.StateFlow

/** Connects actions that cross feature boundaries. No Activity, coroutine scope or copy of feature state. */
internal class BookshelfHost(
    val shell: ShellViewModel,
    val account: AccountViewModel,
    val labels: LabelViewModel,
    val reading: ReadingActionsViewModel,
    val search: SearchViewModel,
    val home: HomeViewModel,
    val details: BookDetailsViewModel,
    val highlights: HighlightViewModel,
    val reader: ReaderViewModel,
    val myBooks: MyBooksViewModel,
    val settingsFactory: ViewModelProvider.Factory,
    val preferences: ReaderSettingsStore,
    val onboarding: OnboardingTipStore,
    val media: ReaderMedia,
    val epubRepository: EpubRepository,
    val epubCache: EpubDerivativeCache,
    val epubReadingStore: EpubReadingStore,
    val online: StateFlow<Boolean>,
    val readingOwner: StateFlow<String?>,
    private val resolveReading: suspend (String) -> BookSummary?,
) {
    private val destination get() = shell.uiState.value.destination

    fun setForeground(active: Boolean) {
        reading.setForeground(active)
        labels.setForeground(active)
    }

    private fun navigate(next: Destination) {
        search.cancelSearchWork()
        reader.closeBook()
        details.closeSheets()
        highlights.dismissHighlightComposer()
        account.clearError()
        if (next.browseDestination != Destination.Community) home.closeCommunityShelf()
        shell.navigate(next)
    }

    fun selectTab(tab: BookshelfTab) = navigate(Destination.Tab(tab))
    fun returnHome() = selectTab(BookshelfTab.Home)
    fun openSearch() = navigate(Destination.Search)

    fun submitSearch() {
        account.clearError()
        shell.clearError()
        search.submitSearch()
    }

    fun openCommunityShelf(shelf: CommunityShelf) {
        navigate(Destination.Community)
        home.openCommunityShelf(shelf)
    }

    fun back() {
        val next = destination.afterBack()
        navigate(next)
        if (next == Destination.Community) home.retryCommunityShelf()
    }

    fun openEpub(id: ReaderPublicationId.LocalEpub) = navigate(Destination.Reader(id, destination.browseDestination))

    private fun enterReader(book: BookSummary) =
        navigate(Destination.Reader(ReaderPublicationId.Nostr(book.coordinate), destination.browseDestination))

    fun openBook(book: BookSummary) {
        enterReader(book)
        reader.openBook(book)
    }

    fun openMatchingChapter(result: BookSearchResult) {
        enterReader(result.book)
        reader.openBook(result.book, result.matchedChapterCoordinate?.let(::ReaderOpenTarget))
    }

    fun openDownloadedAudiobook(book: BookSummary) {
        enterReader(book)
        reader.openDownloadedAudiobook(book)
    }

    fun refreshDownloadedBook(book: BookSummary) {
        reader.refreshDownloadedBook(book) { enterReader(book) }
    }

    fun reopenActiveAudiobook() {
        val active = reader.audiobookPlayback.state.value.activeBook ?: return
        if (reader.uiState.value.selectedBook == active) return
        val tab = if (destination.tab == BookshelfTab.Audiobooks) BookshelfTab.Audiobooks else BookshelfTab.Home
        navigate(Destination.Reader(ReaderPublicationId.Nostr(active.summary.coordinate), Destination.Tab(tab)))
        reader.reopenActiveAudiobook()
    }

    fun toggleSaved(book: BookSummary) = account.toggleSaved(book, reader.uiState.value.selectedBook)

    fun saveAndOpenBook(book: BookSummary) {
        val origin = destination
        account.saveAndOpenBook(book) { saved -> if (destination === origin) openBook(saved) }
    }

    fun showBookDetails(book: BookSummary) {
        shell.cancelResolution()
        if (destination is Destination.Resolving || reader.uiState.value.isLoadingBook) shell.navigate(destination.browseDestination)
        reader.cancelReaderWork()
        details.showBookDetails(book)
    }

    fun openReadingCoordinate(coordinate: String) {
        val session = account.uiState.value.signerSession
        shell.resolve(onResolved = { book ->
            if (session == account.uiState.value.signerSession && readingOwner.value == session?.pubkey) {
                if (book.canOpen) openBook(book) else showBookDetails(book)
            }
        }) {
            resolveReading(coordinate) ?: throw LookupFailure("Book details are unavailable. Connect and try again.")
        }
    }

    fun openBookLink(uri: String?, initial: Boolean = false) {
        if (!shell.acceptLink(initial)) return
        // Capture visible editions before clearing the previous reader, search or details.
        val shelves = home.uiState.value
        val reviews = details.uiState.value
        val session = reader.uiState.value
        val history = activeReadingState(reading.state.value, readingOwner.value, account.uiState.value.signerSession?.pubkey)
        val known = account.uiState.value.savedBooks + shelves.curatedShelves.flatMap { it.books } +
            shelves.communityShelves.flatMap { it.books } + shelves.communityDetailBooks +
            search.uiState.value.searchResults.map { it.book } + history.tracked.mapNotNull { it.book } +
            history.finished.mapNotNull { it.book } + reviews.recommendationPage?.result?.books.orEmpty() +
            listOfNotNull(session.selectedBook?.summary, reviews.bookDetails?.book, session.loadingBook,
                reader.audiobookPlayback.state.value.activeBook?.summary)
        returnHome()
        shell.resolveLink(uri, known) { book ->
            if (book.canOpen) {
                enterReader(book)
                reader.openBook(book, reportFailure = true)
            } else showBookDetails(book)
        }
    }
}
