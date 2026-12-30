package eu.decentnewsroom.bookshelf.ui.shell

import androidx.lifecycle.SavedStateHandle
import eu.decentnewsroom.bookshelf.data.discovery.BookShareLinkEncoder
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchOutcome
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchQuery
import eu.decentnewsroom.bookshelf.data.mercury.PublicationSearch
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.BookshelfTab
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val online = MutableStateFlow(true)
    private val saved = SavedStateHandle()
    private val home = Destination.Tab(BookshelfTab.Home)
    private val library = Destination.Tab(BookshelfTab.MyBooks)
    private val audio = Destination.Tab(BookshelfTab.Audiobooks)
    private val pubkey = "a".repeat(64)
    private val book = BookSummary(
        id = "b", coordinate = "30040:$pubkey:item", pubkey = pubkey, identifier = "item",
        title = "Book", summary = null, authors = emptyList(), coverImageUrl = null, sourceUrl = null,
        language = null, releaseDate = null, version = null, type = "book", topics = emptyList(),
        relay = null, createdAt = 1, chapterCount = 0, chapterRefs = emptyList(),
    )
    private val id = ReaderPublicationId.Nostr(book.coordinate)
    private var remoteCalls = 0
    private var cacheCalls = 0
    private val search = object : PublicationSearch {
        override suspend fun searchOutcome(query: BookSearchQuery): BookSearchOutcome {
            remoteCalls++
            error("unexpected network lookup")
        }

        override suspend fun cachedSearchOutcome(query: BookSearchQuery): BookSearchOutcome? {
            cacheCalls++
            return null
        }
    }

    private fun createShell() = ShellViewModel(saved, search, online, scope) { null }
    private val shell = createShell()

    @After fun close() = scope.cancel()

    @Test fun readerBackRestoresOnlyTheIntendedOrigin() {
        assertEquals(home, Destination.Reader(id, Destination.Search).afterBack())
        assertEquals(home, Destination.Reader(id, library).afterBack())
        assertEquals(audio, Destination.Reader(id, audio).afterBack())
        val shelf = Destination.Reader(id, Destination.Community)
        assertEquals(Destination.Community, shelf.afterBack())
        assertEquals(home, shelf.withoutCommunity().afterBack())
        assertEquals(home, Destination.Resolving(null).afterBack())
    }

    @Test fun failedSearchOpenReturnsToItsResultsAndNextNavigationClearsTheError() {
        shell.navigate(Destination.Reader(id, Destination.Search))
        shell.openFailed("Unavailable")
        assertEquals(Destination.Search, shell.uiState.value.destination)
        assertEquals("Unavailable", shell.uiState.value.error)
        shell.navigate(home)
        assertNull(shell.uiState.value.error)
    }

    @Test fun onlyLocalEpubIdentitySurvivesProcessRecreationUntilBack() {
        val epub = Destination.Reader(ReaderPublicationId.LocalEpub("b".repeat(64)), library)
        shell.navigate(epub)
        val restored = createShell()
        assertEquals(epub, restored.uiState.value.destination)
        assertEquals(library, epub.afterBack())
        restored.navigate(epub.afterBack())
        assertEquals(home, createShell().uiState.value.destination)
    }

    @Test fun retainedShellConsumesAnInitialLinkOnceAndAcceptsWarmIntents() {
        assertTrue(shell.acceptLink(initial = true))
        assertFalse(shell.acceptLink(initial = true))
        assertTrue(shell.acceptLink(initial = false))
        assertFalse(shell.acceptLink(initial = true))
        assertTrue(createShell().acceptLink(initial = true))
    }

    @Test fun canceledResolverCannotOpenOverAnotherDestination() {
        lateinit var continuation: Continuation<BookSummary>
        shell.navigate(Destination.Resolving(null))
        shell.resolve(onResolved = { shell.navigate(Destination.Reader(id, home)) }) {
            suspendCoroutine { continuation = it }
        }
        shell.navigate(shell.uiState.value.destination.afterBack())
        continuation.resume(book)
        assertEquals(home, shell.uiState.value.destination)
    }

    @Test fun offlineLinkSelectsNewestHeldEditionWithoutLoadingTheBook() {
        online.value = false
        val latest = book.copy(id = "a", createdAt = 2)
        val held = listOf(book, latest.copy(id = "z"), latest, latest.copy(coordinate = "other", createdAt = 3))
        var resolved: BookSummary? = null
        shell.resolveLink(requireNotNull(BookShareLinkEncoder.encode(book)), held) { resolved = it }
        assertEquals(latest, resolved)
        assertFalse(requireNotNull(resolved).canOpen)
        assertEquals(home, shell.uiState.value.destination)
        assertEquals(1, cacheCalls)
        assertEquals(0, remoteCalls)
    }

    @Test fun equalNoticeTextStillRequiresTheNewAcknowledgment() {
        shell.message("Retry")
        val first = requireNotNull(shell.uiState.value.notice)
        shell.message("Retry")
        shell.dismiss(first)
        assertEquals("Retry", shell.uiState.value.notice?.text)
    }
}
