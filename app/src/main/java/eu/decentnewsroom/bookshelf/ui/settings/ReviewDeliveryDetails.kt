package eu.decentnewsroom.bookshelf.ui.settings

import eu.decentnewsroom.bookshelf.data.ratings.ReviewDeliveryState
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxEntry

/** Identify pending signed events without showing the review text or rating. */
internal fun pendingReviewDetail(entry: ReviewOutboxEntry): String = buildString {
    append("Review ${entry.event.id.take(12)}")
    if (!entry.remoteRoutesResolved) append("\nWaiting to discover remote relays.")
    fun destination(name: String, state: ReviewDeliveryState) {
        when (state) {
            ReviewDeliveryState.PENDING -> append("\n$name — awaiting acknowledgement")
            ReviewDeliveryState.FAILED -> append("\n$name — delivery failed")
            ReviewDeliveryState.NOT_CONFIGURED, ReviewDeliveryState.ACCEPTED -> Unit
        }
    }
    destination("Local relay", entry.citrine)
    entry.remote.forEach { (relay, state) -> destination(relay, state) }
    entry.lastFailure?.let { append("\nLast delivery error: $it") }
}
