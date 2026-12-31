package eu.decentnewsroom.bookshelf.ui.settings

import eu.decentnewsroom.bookshelf.data.ratings.ReviewDeliveryState
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxEntry
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewDeliveryDetailsTest {
    private val pending = ReviewOutboxEntry(
        event = NostrEvent(id = "a".repeat(64), content = "My opinion"),
        publicationAuthorPubkey = "b".repeat(64),
        queuedAtMillis = 0,
        nextRetryAtMillis = 0,
    )

    @Test
    fun unresolvedDeliveryShowsDiscoveryAndLocalFailureWithoutTheReviewText() {
        val detail = pendingReviewDetail(pending.copy(citrine = ReviewDeliveryState.FAILED))
        assertTrue(detail.contains("Waiting to discover remote relays"))
        assertTrue(detail.contains("Local relay — delivery failed"))
        assertFalse(detail.contains(pending.event.content))
    }

    @Test
    fun showsOnlyOutstandingRelaysAndTheLastFailure() {
        val detail = pendingReviewDetail(pending.copy(
            remoteRoutesResolved = true,
            remote = mapOf(
                "wss://accepted.example" to ReviewDeliveryState.ACCEPTED,
                "wss://pending.example" to ReviewDeliveryState.PENDING,
                "wss://failed.example" to ReviewDeliveryState.FAILED,
            ),
            lastFailure = "Relay rejected event",
        ))
        assertTrue(detail.contains("wss://pending.example — awaiting acknowledgement"))
        assertTrue(detail.contains("wss://failed.example — delivery failed"))
        assertTrue(detail.contains("Relay rejected event"))
        assertFalse(detail.contains("accepted.example"))
        assertFalse(detail.contains("Waiting to discover"))
    }
}
