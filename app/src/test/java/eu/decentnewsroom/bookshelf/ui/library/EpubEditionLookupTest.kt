package eu.decentnewsroom.bookshelf.ui.library

import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubEditionLookupTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val link = "https://www.gutenberg.org/ebooks/97.epub3.images"
    private val match = BookSummary(
        id = "book", coordinate = "book", pubkey = "author", identifier = "pg97-en", title = "Book",
        summary = null, authors = emptyList(), coverImageUrl = null, sourceUrl = null,
        language = null, releaseDate = null, version = null, type = "book", topics = emptyList(),
        relay = null, createdAt = 0, chapterCount = 0, chapterRefs = emptyList(),
    )

    @After fun close() = scope.cancel()

    @Test fun oneEditionRequiresChoiceAndDismissingClearsNames() {
        var downloads = 0
        val lookup = EpubEditionLookup(scope, { listOf(match) }, { "Alice" })
        lookup.submit(link) { downloads++ }
        assertEquals(listOf(match), lookup.uiState.value.editions)
        assertEquals("Alice", lookup.uiState.value.names["author"])
        assertFalse(lookup.uiState.value.searching)
        lookup.cancel()
        assertEquals(EditionLookupState(), lookup.uiState.value)
        assertEquals(0, downloads)
    }

    @Test fun dismissalPreventsLateLookupFromStartingDownload() {
        lateinit var response: Continuation<List<BookSummary>>
        val lookup = EpubEditionLookup(scope, { suspendCoroutine { response = it } }, { null })
        var downloads = 0
        lookup.submit(link) { downloads++ }
        assertTrue(lookup.uiState.value.searching)
        lookup.cancel()
        response.resume(emptyList())
        assertEquals(0, downloads)
        assertEquals(EditionLookupState(), lookup.uiState.value)
    }

    @Test fun nonGutenbergSkipsLookupAndFailedLookupUsesOriginalLink() {
        var requests = 0
        var downloads = 0
        val lookup = EpubEditionLookup(scope, {
            requests++
            error("unavailable")
        }, { null })
        lookup.submit("https://example.org/book.epub") { downloads++ }
        assertEquals(0, requests)
        lookup.submit(link) { downloads++ }
        assertEquals(1, requests)
        assertEquals(2, downloads)
    }
}
