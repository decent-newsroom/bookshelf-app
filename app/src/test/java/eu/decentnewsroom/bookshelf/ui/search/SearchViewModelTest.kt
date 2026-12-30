package eu.decentnewsroom.bookshelf.ui.search

import eu.decentnewsroom.bookshelf.data.mercury.BookSearchOutcome
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchQuery
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchResult
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchStatus
import eu.decentnewsroom.bookshelf.data.mercury.MatchProvenance
import eu.decentnewsroom.bookshelf.data.mercury.PublicationSearch
import eu.decentnewsroom.bookshelf.data.mercury.SearchScope
import eu.decentnewsroom.bookshelf.domain.BookSummary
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
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val online = MutableStateFlow(true)
    private val submitted = mutableListOf<BookSearchQuery>()
    private val responses = mutableListOf<Continuation<BookSearchOutcome>>()
    private val cacheReads = mutableListOf<BookSearchQuery>()
    private val search = SearchViewModel(object : PublicationSearch {
        // Deliberately allow an old request to return after cancellation.
        override suspend fun searchOutcome(query: BookSearchQuery): BookSearchOutcome {
            submitted += query
            return suspendCoroutine { responses += it }
        }

        override suspend fun cachedSearchOutcome(query: BookSearchQuery): BookSearchOutcome {
            cacheReads += query
            return outcome("cached")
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
        assertTrue(search.uiState.value.searchMessage.orEmpty().startsWith("Offline"))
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
                BookSummary(
                    id = title, coordinate = title, pubkey = "author", identifier = title, title = title,
                    summary = null, authors = emptyList(), coverImageUrl = null, sourceUrl = null,
                    language = null, releaseDate = null, version = null,
                    type = if (title == "audio") "audiobook" else "book",
                    topics = emptyList(), relay = null, createdAt = 0, chapterCount = 0, chapterRefs = emptyList(),
                ),
                setOf(MatchProvenance.METADATA),
            )
        },
        BookSearchStatus.COMPLETE,
    )
}
