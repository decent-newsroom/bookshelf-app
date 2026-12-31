package eu.decentnewsroom.bookshelf.ui.settings

import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutbox
import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutbox
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** Each queue emits its initial revision and subsequent durable writes, including manual completion. */
internal class SettingsPublications(
    highlights: HighlightOutbox,
    private val highlightDispatcher: HighlightOutboxDispatcher,
    reviews: ReviewOutbox,
    private val reviewDispatcher: ReviewOutboxDispatcher,
) {
    private val refresh = MutableStateFlow(0L)
    val highlightDetails = pendingUpdates(highlights.changes, refresh) {
        highlights.pending().map(::pendingHighlightDetail)
    }
    val reviewDetails = pendingUpdates(reviews.changes, refresh) {
        reviews.pending().map(::pendingReviewDetail)
    }

    fun retryFailedReads() = refresh.update { it + 1 }

    suspend fun retry(): String? {
        val highlights = publicationResult { highlightDispatcher.syncPending(force = true) }
        val reviews = publicationResult { reviewDispatcher.syncPending(force = true) }
        val failures = listOfNotNull(highlights.exceptionOrNull(), reviews.exceptionOrNull())
        return failures.takeIf { it.isNotEmpty() }?.joinToString(" ") {
            it.message ?: "Could not retry pending publications."
        }
    }

    suspend fun clearPending(): String {
        val failures = mutableListOf<String>()
        if (publicationResult { highlightDispatcher.clearPending() }.isFailure) failures += "highlights"
        if (publicationResult { reviewDispatcher.clearPending() }.isFailure) failures += "reviews"
        return if (failures.isEmpty()) "Pending publications marked as delivered."
        else "Could not clear pending ${failures.joinToString(" and ")}. Please try again."
    }
}

/** A manual refresh retries a failed read without scanning unchanged healthy queues again. */
internal fun <T> pendingUpdates(
    revisions: StateFlow<Long>,
    refresh: StateFlow<Long>,
    read: suspend () -> T,
): Flow<Result<T>> = flow {
    var lastSuccess: Long? = null
    combine(revisions, refresh) { revision, _ -> revision }.collect { revision ->
        if (revision != lastSuccess) {
            val result = publicationResult(read)
            if (result.isSuccess) lastSuccess = revision
            emit(result)
        }
    }
}

private suspend fun <T> publicationResult(action: suspend () -> T): Result<T> = try {
    Result.success(action())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
