package eu.decentnewsroom.bookshelf.ui

import eu.decentnewsroom.bookshelf.data.nostr.NostrProfile
import eu.decentnewsroom.bookshelf.domain.BookSummary

data class BookDetailsState(
    val book: BookSummary,
    val publisher: NostrProfile? = null,
    val isLoadingPublisher: Boolean = true,
    val ratings: RatingSummaryUi = RatingSummaryUi(),
)

data class RatingSummaryUi(
    val averageStars: Double? = null,
    val normalizedAverage: Double? = null,
    val ratingCount: Int = 0,
    val isLoading: Boolean = true,
    val isStale: Boolean = false,
    val error: String? = null,
)

data class RatingReviewUi(
    val eventId: String,
    val reviewerPubkey: String,
    val stars: Double,
    val normalizedRating: Double = stars / 5.0,
    val createdAtMillis: Long,
    val opinion: String,
    val reviewerName: String? = null,
    val dTag: String? = null,
    val canEdit: Boolean = false,
)

data class RatingDistributionUi(
    val stars: Int,
    val count: Int,
)

data class RatingDetailsState(
    val book: BookSummary,
    val summary: RatingSummaryUi,
    val distribution: List<RatingDistributionUi> = emptyList(),
    val reviews: List<RatingReviewUi> = emptyList(),
    val isLoadingReviews: Boolean = true,
    val canLoadMoreReviews: Boolean = false,
)

data class RatingComposerState(
    val book: BookSummary,
    val selectedStars: Int? = null,
    val originalDisplayStars: Double? = null,
    val originalNormalizedRating: Double? = null,
    val hasChangedStars: Boolean = false,
    val opinion: String = "",
    val editingEventId: String? = null,
    val editingDTag: String? = null,
    val previousCreatedAt: Long? = null,
    val requiresSignIn: Boolean = false,
    val isLoadingReview: Boolean = false,
    val isPublishing: Boolean = false,
    val error: String? = null,
)
