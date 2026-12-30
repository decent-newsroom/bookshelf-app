package eu.decentnewsroom.bookshelf.ui.books

import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.RatingEventDraft
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.BookDetailsState
import eu.decentnewsroom.bookshelf.ui.PendingRatingSignRequest
import eu.decentnewsroom.bookshelf.ui.RatingComposerState
import eu.decentnewsroom.bookshelf.ui.RatingSummaryUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BookDetailsStateTest {
    private val book = BookSummary(
        id = "first", coordinate = "30040:author:book", pubkey = "author", identifier = "book",
        title = "Book", summary = null, authors = emptyList(), coverImageUrl = null, sourceUrl = null,
        language = null, releaseDate = null, version = null, type = "book", topics = emptyList(),
        relay = null, createdAt = 1, chapterCount = 0, chapterRefs = emptyList(),
    )
    private val signer = NostrSignerSession("reviewer", "signer")
    private val pending = PendingRatingSignRequest(
        "request", signer, "payload", RatingEventDraft(signer.pubkey, book.coordinate, 0.8, createdAt = 1),
    )

    @Test fun delayedRatingCannotReplaceAnotherEditionOrReopenDetails() {
        val latest = book.copy(id = "new", createdAt = 2)
        val state = DetailsUiState(bookDetails = BookDetailsState(latest))
        val ratings = RatingSummaryUi(ratingCount = 2, isLoading = false)
        assertSame(state, state.updateDetails(book.id) { it.copy(ratings = ratings) })
        assertEquals(ratings, state.updateDetails(latest.id) { it.copy(ratings = ratings) }.bookDetails?.ratings)
        val dismissed = state.copy(bookDetails = null)
        assertSame(dismissed, dismissed.updateDetails(latest.id) { it.copy(ratings = ratings) })
    }

    @Test fun returningSignatureLeavesNewDraftAlone() {
        val other = RatingComposerState(book.copy(coordinate = "30040:author:other"), opinion = "New draft")
        val state = DetailsUiState(pendingRatingSignRequest = pending, ratingComposer = other)
        assertSame(state, state.finishSignature("old", "Denied"))
        val completed = state.finishSignature(pending.id)
        assertNull(completed.pendingRatingSignRequest)
        assertSame(other, completed.ratingComposer)
    }

    @Test fun rejectedSignatureKeepsTheOriginalDraftEditable() {
        val original = RatingComposerState(book, opinion = "Draft", isPublishing = true)
        val state = DetailsUiState(pendingRatingSignRequest = pending, ratingComposer = original)
        val rejected = state.finishSignature(pending.id, "Denied")
        val composer = requireNotNull(rejected.ratingComposer)
        assertEquals("Draft", composer.opinion)
        assertFalse(composer.isPublishing)
        assertEquals("Denied", composer.error)
        assertNull(rejected.pendingRatingSignRequest)
        assertNull(state.finishSignature(pending.id).ratingComposer)
    }
}
