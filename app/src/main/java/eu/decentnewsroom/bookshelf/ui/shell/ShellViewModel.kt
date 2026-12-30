package eu.decentnewsroom.bookshelf.ui.shell

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.discovery.NostrBookLinkParser
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchQuery
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchStatus
import eu.decentnewsroom.bookshelf.data.mercury.PublicationSearch
import eu.decentnewsroom.bookshelf.data.mercury.SearchScope
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.BookshelfTab
import eu.decentnewsroom.bookshelf.ui.NoticeMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class LookupFailure(val reason: String) : Exception(reason)

internal data class ShellState(
    val destination: Destination = Destination.Tab(BookshelfTab.Home),
    val error: String? = null,
    val notice: NoticeMessage? = null,
)

/** Owns only navigation, transient feedback and cancellable lookups preceding a reader session. */
internal class ShellViewModel(
    private val saved: SavedStateHandle,
    private val search: PublicationSearch,
    private val online: StateFlow<Boolean>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val downloadedSummary: suspend (String) -> BookSummary?,
) : ViewModel(scope) {
    private val state = MutableStateFlow(
        saved.get<String>(EPUB_KEY)?.let {
            ShellState(Destination.Reader(ReaderPublicationId.LocalEpub(it), Destination.Tab(BookshelfTab.MyBooks)))
        } ?: ShellState(),
    )
    val uiState = state.asStateFlow()
    private var resolution: Job? = null
    private var initialLinkHandled = false

    init {
        viewModelScope.launch {
            online.drop(1).collect { available ->
                if (!available && state.value.destination is Destination.Resolving) {
                    navigate(Destination.Tab(BookshelfTab.Home))
                    message("Offline. Connect to the internet and open the book link again.")
                }
            }
        }
    }

    fun navigate(destination: Destination) {
        cancelResolution()
        val publication = (destination as? Destination.Reader)?.publication
        saved[EPUB_KEY] = (publication as? ReaderPublicationId.LocalEpub)?.sha256
        state.update { it.copy(destination = destination, error = null) }
    }

    fun cancelResolution() {
        resolution?.cancel()
        resolution = null
    }

    fun openFailed(reason: String) {
        val current = state.value.destination
        if (current !is Destination.Reader) return
        state.update { it.copy(destination = current.origin, error = reason) }
        if (current.origin == Destination.Community || current.origin == Destination.Tab(BookshelfTab.Home)) {
            message(reason)
        }
    }

    fun removeCommunity() {
        state.update { it.copy(destination = it.destination.withoutCommunity()) }
    }

    fun clearError() = state.update { it.copy(error = null) }

    fun message(text: String) = state.update { it.copy(notice = NoticeMessage(text)) }

    fun dismiss(notice: NoticeMessage) {
        state.update { if (it.notice === notice) it.copy(notice = null) else it }
    }

    /** Rotation reuses this instance. Every warm intent remains a new request. */
    fun acceptLink(initial: Boolean): Boolean {
        if (initial && initialLinkHandled) return false
        initialLinkHandled = true
        return true
    }

    fun resolveLink(uri: String?, summaries: List<BookSummary>, onResolved: (BookSummary) -> Unit) {
        val parsed = NostrBookLinkParser.parse(uri)
        when (parsed) {
            NostrBookLinkParser.Result.Invalid -> return message("This book link is invalid.")
            NostrBookLinkParser.Result.Unsupported -> return message("Bookshelf opens nostr:naddr links to books (kind 30040).")
            is NostrBookLinkParser.Result.Accepted -> Unit
        }
        val coordinate = parsed.target.coordinate
        val known = matchingSummary(summaries, coordinate)
        val query = BookSearchQuery(
            coordinate = coordinate,
            naddrRelayHints = parsed.target.relayHints,
            scope = SearchScope.METADATA,
        )
        navigate(Destination.Resolving(known))
        resolve(onResolved = { book ->
            navigate(Destination.Tab(BookshelfTab.Home))
            onResolved(book)
        }) {
            val connected = online.value
            val result = if (connected) search.searchOutcome(query) else search.cachedSearchOutcome(query)
            currentCoroutineContext().ensureActive()
            val book = result?.results?.firstOrNull { it.book.coordinate == coordinate }?.book
                ?: if (connected) null else known ?: downloadedSummary(coordinate)
            book ?: throw LookupFailure(when {
                !connected -> "Offline. This book is not available here. Connect and open the link again."
                result?.status != BookSearchStatus.COMPLETE -> LINK_FAILURE
                else -> "This book could not be found on the available sources."
            })
        }
    }

    fun resolve(onResolved: (BookSummary) -> Unit, lookup: suspend () -> BookSummary) {
        cancelResolution()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val book = try {
                lookup()
            } catch (failure: Exception) {
                // Propagate cancellation of this lookup. A child timeout still needs to release the route.
                currentCoroutineContext().ensureActive()
                resolution = null
                state.update { it.copy(destination = it.destination.browseDestination) }
                message((failure as? LookupFailure)?.reason ?: LINK_FAILURE)
                return@launch
            }
            currentCoroutineContext().ensureActive()
            resolution = null
            onResolved(book)
        }
        resolution = job
        job.start()
    }

    private companion object {
        const val EPUB_KEY = "localEpub"
        const val LINK_FAILURE = "Could not resolve this book right now. Try the link again."
    }
}
