package eu.decentnewsroom.bookshelf.ui.search

import eu.decentnewsroom.bookshelf.data.mercury.BookSearchOutcome
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchQuery
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchResult
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchStatus
import eu.decentnewsroom.bookshelf.data.mercury.MatchProvenance
import eu.decentnewsroom.bookshelf.data.mercury.PublicationSearch
import eu.decentnewsroom.bookshelf.data.mercury.SearchScope
import eu.decentnewsroom.bookshelf.testBook
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CancellationException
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

class SearchViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val online = MutableStateFlow(true)
    private val submitted = mutableListOf<BookSearchQuery>()
    private val responses = mutableListOf<Continuation<BookSearchOutcome>>()
    private val cacheReads = mutableListOf<BookSearchQuery>()
    private var cacheResult: suspend () -> BookSearchOutcome? = { outcome("cached") }
    private val search = SearchViewModel(object : PublicationSearch {
        // Deliberately allow an old request to return after cancellation.
        override suspend fun searchOutcome(query: BookSearchQuery): BookSearchOutcome {
            submitted += query
            return suspendCoroutine { responses += it }
        }

        override suspend fun cachedSearchOutcome(query: BookSearchQuery): BookSearchOutcome? {
            cacheReads += query
            return cacheResult()
        }
    }, online, scope)

    @After fun close() = scope.cancel()

    @Test fun lateSubmissionAndClosedSearchCannotReplaceResults() {
        submit("first")
        submit("second")
        responses[1].resume(outcome("current"))
        responses[0].resume(outcome("old"))
        assertEquals("current", search.uiState.value.searchResults.single().book.title)
        submit("third")
        search.cancelSearchWork()
        responses[2].resume(outcome("dismissed"))
        assertEquals("current", search.uiState.value.searchResults.single().book.title)
        assertFalse(search.uiState.value.isSearching)
    }

    @Test fun togglesOnlyAffectNextSubmission() {
        submit("moon")
        search.setPreferAudiobooks(true)
        search.setSearchBookContents(true)
        assertEquals(SearchScope.METADATA, submitted.single().scope)
        responses[0].resume(outcome("moon", "audio"))
        assertEquals("moon", search.uiState.value.searchResults.first().book.title)
        search.submitSearch()
        assertEquals("moon librivox", submitted.last().text)
        assertEquals(SearchScope.CHAPTER_CONTENT, submitted.last().scope)
        responses[1].resume(outcome("moon", "audio"))
        assertEquals("audio", search.uiState.value.searchResults.first().book.title)
    }

    @Test fun offlineTransitionCancelsRemoteWorkAndSubsequentSubmitUsesOnlyCache() {
        submit("remote")
        online.value = false
        assertFalse(search.uiState.value.isSearching)
        submit("offline")
        responses.single().resume(outcome("stale"))
        assertEquals("remote", submitted.single().text)
        assertEquals("offline", cacheReads.single().text)
        assertEquals("cached", search.uiState.value.searchResults.single().book.title)
        assertTrue(search.uiState.value.submission is SearchSubmission.Offline)
        assertTrue(search.uiState.value.searchMessage.orEmpty().startsWith("Offline"))

        online.value = true
        assertNull(search.uiState.value.searchMessage)
        assertEquals("cached", search.uiState.value.searchResults.single().book.title)
        assertEquals(1, submitted.size)
        search.submitSearch()
        assertTrue(search.uiState.value.submission is SearchSubmission.Loading)
        assertEquals("offline", submitted.last().text)
        responses.last().resume(outcome("fresh"))
        assertEquals("fresh", search.uiState.value.searchResults.single().book.title)
        assertTrue(search.uiState.value.submission is SearchSubmission.Returned)
    }

    @Test fun reconnectDuringCacheLookupKeepsTheHitWithoutAnOfflineNoticeOrRemoteRequest() {
        lateinit var cached: Continuation<BookSearchOutcome?>
        cacheResult = { suspendCoroutine { cached = it } }
        online.value = false
        submit("moon")
        online.value = true
        cached.resume(outcome("cached"))
        assertEquals("cached", search.uiState.value.searchResults.single().book.title)
        assertFalse(search.uiState.value.isSearching)
        assertNull(search.uiState.value.searchMessage)
        assertTrue(submitted.isEmpty())
    }

    @Test fun cacheMissIsOfflineAndReconnectionDoesNotEraseValidation() {
        online.value = false
        cacheResult = { null }
        submit("missing")
        assertTrue(search.uiState.value.submission is SearchSubmission.Offline)
        assertTrue(search.uiState.value.searchResults.isEmpty())
        submit("x")
        online.value = true
        assertTrue(search.uiState.value.submission is SearchSubmission.Invalid)
        assertEquals(1, cacheReads.size)
        assertTrue(submitted.isEmpty())
    }

    @Test fun partialResponseFailureAndCancellationKeepTheLastMatchesWithoutStuckLoading() {
        submit("moon")
        responses.last().resume(outcome("partial").copy(status = BookSearchStatus.PARTIAL))
        assertTrue(search.uiState.value.submission is SearchSubmission.Returned)
        assertTrue(search.uiState.value.searchMessage.orEmpty().contains("Some search results"))
        search.submitSearch()
        assertNull(search.uiState.value.searchMessage)
        responses.last().resumeWithException(IllegalStateException("unavailable"))
        assertTrue(search.uiState.value.submission is SearchSubmission.Failed)
        assertEquals("partial", search.uiState.value.searchResults.single().book.title)
        search.submitSearch()
        responses.last().resumeWithException(CancellationException("interrupted"))
        assertTrue(search.uiState.value.submission is SearchSubmission.Idle)
        assertEquals("partial", search.uiState.value.searchResults.single().book.title)
        assertNull(search.uiState.value.searchMessage)
    }

    @Test fun invalidInputClearsResultsWithoutAnotherRequest() {
        submit("moon")
        responses.single().resume(outcome("moon"))
        search.setSearchBookContents(true)
        submit("hey")
        assertTrue(search.uiState.value.searchResults.isEmpty())
        assertFalse(search.uiState.value.isSearching)
        assertEquals(1, submitted.size)
    }

    private fun submit(query: String) {
        search.updateQuery(query)
        search.submitSearch()
    }

    private fun outcome(vararg titles: String) = BookSearchOutcome(
        titles.map { title ->
            BookSearchResult(
                testBook(id = title, identifier = title).copy(
                    title = title, type = if (title == "audio") "audiobook" else "book",
                ),
                setOf(MatchProvenance.METADATA),
            )
        },
        BookSearchStatus.COMPLETE,
    )
}
