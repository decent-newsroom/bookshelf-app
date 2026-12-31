package eu.decentnewsroom.bookshelf.ui.books

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.connectivity.ValidatedInternetConnectivity
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationRepository
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationResult
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationStatus
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfileSource
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.ratings.BookRating
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingAggregator
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingEventParser
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingsRepository
import eu.decentnewsroom.bookshelf.data.ratings.ReviewDeliveryState
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutbox
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxEntry
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.BookDetailsState
import eu.decentnewsroom.bookshelf.ui.BookRecommendationsState
import eu.decentnewsroom.bookshelf.ui.PendingRatingSignRequest
import eu.decentnewsroom.bookshelf.ui.RatingComposerState
import eu.decentnewsroom.bookshelf.ui.RatingDetailsState
import eu.decentnewsroom.bookshelf.ui.RatingDistributionUi
import eu.decentnewsroom.bookshelf.ui.RatingReviewUi
import eu.decentnewsroom.bookshelf.ui.RatingSummaryUi
import eu.decentnewsroom.bookshelf.ui.ratings.ratingComposerForBook
import eu.decentnewsroom.bookshelf.ui.retainingVisibleBooks
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class DetailsUiState(
    val inlineRatingComposer: Boolean = false,
    val inlineReviewCoordinate: String? = null,
    val recommendationPage: BookRecommendationsState? = null,
    val bookActions: BookSummary? = null,
    val bookDetails: BookDetailsState? = null,
    val ratingsPage: RatingDetailsState? = null,
    val ratingComposer: RatingComposerState? = null,
    val signerSession: NostrSignerSession? = null,
    val pendingRatingSignRequest: PendingRatingSignRequest? = null,
    val latestReviewDelivery: String? = null,
) {
    fun updateDetails(editionId: String, change: (BookDetailsState) -> BookDetailsState): DetailsUiState {
        val current = bookDetails?.takeIf { it.book.id == editionId } ?: return this
        return copy(bookDetails = change(current))
    }

    /** The user may already be editing a different review when the signed event reaches disk. */
    fun finishSignature(requestId: String, failure: String? = null): DetailsUiState {
        val request = pendingRatingSignRequest?.takeIf { it.id == requestId } ?: return this
        val composer = ratingComposer
        val submitted = composer?.isPublishing == true && composer.book.coordinate == request.draft.publicationCoordinate
        return copy(
            pendingRatingSignRequest = null,
            ratingComposer = when {
                !submitted -> composer
                failure == null -> null
                else -> composer.copy(isPublishing = false, error = failure)
            },
        )
    }
}

private const val MAX_CONCURRENT_REVIEWER_PROFILE_REFRESHES = 4

internal class BookDetailsViewModel(
    private val nostrProfiles: NostrProfileSource,
    private val recommendations: BookRecommendationRepository,
    private val bookRatings: BookRatingsRepository,
    private val reviewOutbox: ReviewOutbox,
    private val reviewOutboxDispatcher: ReviewOutboxDispatcher,
    private val relaySync: BookshelfRelaySync,
    private val connectivity: ValidatedInternetConnectivity,
    private val onMessage: (String) -> Unit,
) : ViewModel() {
    private val _uiState = MutableStateFlow(DetailsUiState(signerSession = relaySync.activeSession.value))
    val uiState: StateFlow<DetailsUiState> = _uiState.asStateFlow()

    private var recommendationJob: Job? = null
    private var recommendationGeneration = 0L
    private var bookDetailsJob: Job? = null
    private var ratingsJob: Job? = null
    private var ratingComposerJob: Job? = null
    private var latestSavedReviewId: String? = null

    init {
        viewModelScope.launch {
            relaySync.activeSession.collect { session ->
                if (_uiState.value.signerSession != session && _uiState.value.inlineRatingComposer) {
                    dismissRatingComposer()
                }
                if (_uiState.value.signerSession != session) {
                    ratingComposerJob?.cancel()
                    latestSavedReviewId = null
                }
                _uiState.update {
                    it.copy(
                        signerSession = session,
                        latestReviewDelivery = if (it.signerSession == session) it.latestReviewDelivery else null,
                        pendingRatingSignRequest = it.pendingRatingSignRequest?.takeIf { request -> request.session == session },
                        ratingComposer = it.ratingComposer?.let { composer ->
                            when {
                                composer.isLoadingReview && it.signerSession != session -> null
                                composer.editingEventId != null && it.signerSession != session -> null
                                composer.isPublishing && it.signerSession != session ->
                                    composer.copy(isPublishing = false, requiresSignIn = session == null, error = "Account changed. Publish again with the selected account.")
                                else -> composer.copy(requiresSignIn = session == null)
                            }
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            connectivity.online.collect { online ->
                if (!online) {
                    cancelRecommendationWork()
                    _uiState.update { state ->
                        state.copy(
                            recommendationPage = state.recommendationPage?.copy(
                                isLoading = false,
                                result = state.recommendationPage.result.copy(status = BookRecommendationStatus.OFFLINE),
                            ),
                        )
                    }
                }
                // Reload from disk after cancellation, or refresh stale/offline results on reconnect.
                _uiState.value.bookDetails?.book?.let(::showRecommendations)
            }
        }
        viewModelScope.launch {
            connectivity.online.collect { online ->
                if (online) {
                    try {
                        reviewOutboxDispatcher.syncPending()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The independent outbox retains failed deliveries for retry.
                    }
                }
            }
        }
        viewModelScope.launch {
            reviewOutbox.changes.collect {
                val eventId = latestSavedReviewId ?: return@collect
                val entry = try {
                    reviewOutbox.entry(eventId) ?: return@collect
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    return@collect
                }
                if (latestSavedReviewId == eventId && _uiState.value.latestReviewDelivery != null) {
                    _uiState.update { it.copy(latestReviewDelivery = entry.deliveryLabel()) }
                }
            }
        }
    }

    fun closeSheets() {
        dismissBookActions()
        dismissBookDetails()
        dismissRatings()
        dismissRatingComposer()
        _uiState.update { it.copy(inlineReviewCoordinate = null, latestReviewDelivery = null) }
    }

    fun showBookActions(book: BookSummary) {
        _uiState.update { it.copy(bookActions = book) }
    }

    fun dismissBookActions() {
        _uiState.update { it.copy(bookActions = null) }
    }

    fun showBookDetails(book: BookSummary) {
        dismissRecommendations()
        dismissBookActions()
        bookDetailsJob?.cancel()
        _uiState.update { it.copy(bookDetails = BookDetailsState(book)) }
        showRecommendations(book)
        bookDetailsJob = viewModelScope.launch {
            launch {
                val cached = try {
                    nostrProfiles.cachedProfile(book.pubkey)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    null
                }
                currentCoroutineContext().ensureActive()
                _uiState.update { state -> state.updateDetails(book.id) { it.copy(publisher = cached) } }
                val publisher = if (!connectivity.isOnline) cached else try {
                    nostrProfiles.refreshProfile(book.pubkey)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    null
                } ?: cached
                currentCoroutineContext().ensureActive()
                _uiState.update { state -> state.updateDetails(book.id) { it.copy(publisher = publisher, isLoadingPublisher = false) } }
            }
            launch {
                val cached = try {
                    bookRatings.cachedRatingsFor(book)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    emptyList()
                }
                currentCoroutineContext().ensureActive()
                _uiState.update { state -> state.updateDetails(book.id) { it.copy(ratings = ratingSummaryFor(book, cached)) } }
                val refreshed = try {
                    bookRatings.ratingsFor(book)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    cached
                }
                if (refreshed.map(BookRating::eventId).toSet() != cached.map(BookRating::eventId).toSet()) {
                    currentCoroutineContext().ensureActive()
                    _uiState.update { state -> state.updateDetails(book.id) { it.copy(ratings = ratingSummaryFor(book, refreshed)) } }
                }
            }
        }
    }

    private fun ratingSummaryFor(book: BookSummary, ratings: List<BookRating>): RatingSummaryUi {
        val aggregate = BookRatingAggregator.aggregateForBook(book.coordinate, ratings)
        return aggregate?.let {
            RatingSummaryUi(it.averageStars, it.averageNormalizedRating, it.ratingCount, isLoading = false)
        } ?: RatingSummaryUi(isLoading = false)
    }

    fun dismissBookDetails() {
        bookDetailsJob?.cancel()
        dismissRecommendations()
        _uiState.update { it.copy(bookDetails = null) }
    }

    private fun cancelRecommendationWork() {
        recommendationGeneration++
        recommendationJob?.cancel()
    }

    fun dismissRecommendations() {
        cancelRecommendationWork()
        _uiState.update { it.copy(recommendationPage = null) }
    }

    fun showRecommendations(seed: BookSummary) {
        val previous = _uiState.value.recommendationPage?.takeIf { it.seed.id == seed.id }
        cancelRecommendationWork()
        val generation = recommendationGeneration
        _uiState.update { it.copy(recommendationPage = BookRecommendationsState(seed, previous?.result ?: BookRecommendationResult(), isLoading = true)) }
        recommendationJob = viewModelScope.launch {
            val cached = try {
                recommendations.cachedRecommendations(seed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (generation == recommendationGeneration && cached != null) _uiState.update { state ->
                state.copy(recommendationPage = state.recommendationPage?.takeIf { it.seed.id == seed.id }
                    ?.copy(result = cached))
            }
            val result = try {
                recommendations.recommendations(seed)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                BookRecommendationResult(status = BookRecommendationStatus.UNAVAILABLE)
            }
            currentCoroutineContext().ensureActive()
            if (generation == recommendationGeneration) _uiState.update { state ->
                state.copy(recommendationPage = state.recommendationPage?.takeIf { it.seed.id == seed.id }?.let { page ->
                    page.copy(isLoading = false, result = result.retainingVisibleBooks(page.result))
                })
            }
        }
    }

    fun retryRecommendations() {
        _uiState.value.recommendationPage?.seed?.let(::showRecommendations)
    }

    /** Opens the full, per-book community-rating view from the metadata sheet. */
    fun showRatings(book: BookSummary) {
        dismissRecommendations()
        bookDetailsJob?.cancel()
        ratingsJob?.cancel()
        _uiState.update { it.copy(bookDetails = null, ratingsPage = RatingDetailsState(book, RatingSummaryUi())) }
        ratingsJob = viewModelScope.launch {
            val cached = try {
                bookRatings.cachedRatingsFor(book)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            showRatingSnapshot(book, cached)

            val cachedReviewerPubkeys = cached.map(BookRating::reviewerPubkey).toSet()
            launch { refreshReviewerProfiles(book, cachedReviewerPubkeys.toList()) }

            val refreshed = try {
                bookRatings.ratingsFor(book)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                cached
            }
            currentCoroutineContext().ensureActive()
            if (refreshed.map(BookRating::eventId).toSet() != cached.map(BookRating::eventId).toSet()) {
                showRatingSnapshot(book, refreshed)
                launch {
                    refreshReviewerProfiles(
                        book,
                        refreshed.map(BookRating::reviewerPubkey).distinct().filterNot { it in cachedReviewerPubkeys },
                    )
                }
            }
        }
    }

    private fun showRatingSnapshot(book: BookSummary, ratings: List<BookRating>) {
        val aggregate = BookRatingAggregator.aggregateForBook(book.coordinate, ratings)
        val summary = aggregate?.let {
            RatingSummaryUi(it.averageStars, it.averageNormalizedRating, it.ratingCount, isLoading = false)
        } ?: RatingSummaryUi(isLoading = false)
        val distribution = aggregate?.ratings.orEmpty().groupBy { it.displayStars.roundToInt().coerceIn(1, 5) }
            .map { (stars, values) -> RatingDistributionUi(stars, values.size) }
        val sortedRatings = ratings.sortedWith(compareByDescending<BookRating> { it.createdAt }.thenByDescending { it.eventId })
        _uiState.update { state ->
            val page = state.ratingsPage?.takeIf { it.book.id == book.id } ?: return@update state
            val knownNames = page.reviews.mapNotNull { review ->
                review.reviewerName?.let { review.reviewerPubkey to it }
            }.toMap()
            state.copy(ratingsPage = page.copy(
                summary = summary,
                distribution = distribution,
                reviews = sortedRatings.map { rating ->
                    RatingReviewUi(
                        eventId = rating.eventId,
                        reviewerPubkey = rating.reviewerPubkey,
                        stars = rating.displayStars,
                        normalizedRating = rating.normalizedRating,
                        createdAtMillis = rating.createdAt * 1_000,
                        opinion = rating.review,
                        reviewerName = knownNames[rating.reviewerPubkey],
                        dTag = rating.dTag,
                        canEdit = rating.dTag?.let { BookRatingEventParser.parseBookTarget(it)?.second == book.coordinate } == true,
                    )
                },
                isLoadingReviews = false,
            ))
        }
    }

    private suspend fun refreshReviewerProfiles(book: BookSummary, reviewerPubkeys: List<String>) {
        coroutineScope {
            reviewerPubkeys.chunked(MAX_CONCURRENT_REVIEWER_PROFILE_REFRESHES).forEach { batch ->
                batch.map { pubkey -> async {
                    val cached = try {
                        nostrProfiles.cachedProfile(pubkey)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        null
                    }
                    cached?.preferredName?.let { name -> updateReviewerName(book, pubkey, name) }
                    val refreshed = if (!connectivity.isOnline) null else try {
                        nostrProfiles.refreshProfile(pubkey)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        null
                    }
                    refreshed?.preferredName?.let { name -> updateReviewerName(book, pubkey, name) }
                } }.awaitAll()
            }
        }
    }

    private suspend fun updateReviewerName(book: BookSummary, pubkey: String, name: String) {
        currentCoroutineContext().ensureActive()
        _uiState.update { state ->
            val page = state.ratingsPage?.takeIf { it.book.id == book.id } ?: return@update state
            if (page.reviews.none { it.reviewerPubkey == pubkey && it.reviewerName != name }) return@update state
            state.copy(ratingsPage = page.copy(reviews = page.reviews.map { review ->
                    if (review.reviewerPubkey == pubkey && review.reviewerName != name) {
                        review.copy(reviewerName = name)
                    } else {
                        review
                    }
                }))
        }
    }

    fun dismissRatings() {
        ratingComposerJob?.cancel()
        ratingsJob?.cancel()
        ratingsJob = null
        _uiState.update { it.copy(ratingsPage = null, ratingComposer = null) }
    }

    fun showRatingComposer() {
        val state = _uiState.value
        val page = state.ratingsPage ?: return
        if (page.isLoadingReviews) return
        val ownReview = page.reviews.firstOrNull { review ->
            review.reviewerPubkey.equals(state.signerSession?.pubkey, ignoreCase = true)
        }?.takeIf(RatingReviewUi::canEdit)
        _uiState.update {
            it.copy(
                ratingComposer = RatingComposerState(
                    book = page.book,
                    selectedStars = ownReview?.stars?.roundToInt()?.coerceIn(0, 5),
                    originalDisplayStars = ownReview?.stars,
                    originalNormalizedRating = ownReview?.normalizedRating,
                    opinion = ownReview?.opinion.orEmpty(),
                    editingEventId = ownReview?.eventId,
                    editingDTag = ownReview?.dTag,
                    previousCreatedAt = ownReview?.createdAtMillis?.div(1_000),
                    requiresSignIn = it.signerSession == null,
                ),
            )
        }
    }

    /** Direct menu entry: local prefill never waits for relay or profile requests. */
    fun showRatingComposer(book: BookSummary) {
        ratingComposerJob?.cancel()
        dismissBookActions()
        dismissBookDetails()
        dismissRatings()
        val session = _uiState.value.signerSession
        _uiState.update { it.copy(inlineRatingComposer = false, ratingComposer = RatingComposerState(
            book = book, requiresSignIn = session == null, isLoadingReview = true,
        )) }
        ratingComposerJob = viewModelScope.launch {
            val cached = try {
                bookRatings.cachedRatingsFor(book)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            _uiState.update { state ->
                if (state.ratingComposer?.book?.id != book.id || state.signerSession != session) state
                else state.copy(ratingComposer = ratingComposerForBook(book, session?.pubkey, cached))
            }
        }
    }

    fun dismissRatingComposer() {
        ratingComposerJob?.cancel()
        _uiState.update { it.copy(ratingComposer = null, inlineRatingComposer = false) }
    }

    fun prepareInlineReview(book: BookSummary) {
        val state = _uiState.value
        if (state.signerSession == null || state.pendingRatingSignRequest != null) return
        if (state.inlineRatingComposer && state.ratingComposer?.book?.coordinate == book.coordinate) return
        showRatingComposer(book)
        _uiState.update { it.copy(inlineRatingComposer = true, latestReviewDelivery = null, inlineReviewCoordinate = book.coordinate) }
    }

    fun updateRatingStars(stars: Int) {
        _uiState.update { state ->
            state.copy(ratingComposer = state.ratingComposer?.copy(selectedStars = stars.coerceIn(1, 5), hasChangedStars = true))
        }
    }

    fun updateRatingOpinion(opinion: String) {
        _uiState.update { state ->
            state.copy(ratingComposer = state.ratingComposer?.copy(opinion = opinion))
        }
    }

    fun submitRatingReview() {
        val state = _uiState.value
        val composer = state.ratingComposer ?: return
        if (composer.isLoadingReview || composer.isPublishing || state.pendingRatingSignRequest != null) return
        val session = state.signerSession
        val stars = composer.selectedStars
        if (session == null || stars == null) {
            _uiState.update { it.copy(ratingComposer = composer.copy(error = if (session == null) "Log in with an Android signer before publishing a review." else "Select a star rating first.")) }
            return
        }
        val nowSeconds = System.currentTimeMillis() / 1_000
        if (composer.previousCreatedAt?.let { it > nowSeconds } == true) {
            _uiState.update { it.copy(ratingComposer = composer.copy(error = "This review is dated ahead of your device clock. Check the clock before editing.")) }
            return
        }
        val normalizedRating = if (composer.editingEventId != null && !composer.hasChangedStars)
            composer.originalNormalizedRating ?: stars / 5.0
        else stars / 5.0
        val submitting = composer.copy(isPublishing = true, error = null)
        _uiState.update { it.copy(ratingComposer = submitting) }
        ratingComposerJob = viewModelScope.launch {
            // Nostr revisions use second-resolution timestamps. Wait for the next real second
            // if the existing event was signed in this one; never invent a future timestamp.
            if (composer.previousCreatedAt == nowSeconds) {
                val untilNextSecond = (nowSeconds + 1) * 1_000 - System.currentTimeMillis()
                if (untilNextSecond > 0) delay(untilNextSecond + 1)
            }
            if (relaySync.activeSession.value != session || _uiState.value.ratingComposer !== submitting) return@launch
            val createdAt = System.currentTimeMillis() / 1_000
            if (composer.previousCreatedAt?.let { createdAt <= it } == true) {
                _uiState.update { it.copy(ratingComposer = it.ratingComposer?.copy(isPublishing = false, error = "Your device clock has not advanced past this review yet. Try again shortly.")) }
                return@launch
            }
            runCatching {
                relaySync.buildRatingDraft(
                    session.pubkey,
                    composer.book.coordinate,
                    normalizedRating,
                    composer.opinion,
                    createdAt = createdAt,
                    entityType = composer.book.type,
                    targetId = composer.editingDTag,
                )
            }.onSuccess { draft ->
                _uiState.update { current ->
                    if (current.signerSession != session || current.ratingComposer !== submitting) current
                    else current.copy(pendingRatingSignRequest = PendingRatingSignRequest(UUID.randomUUID().toString(), session, relaySync.unsignedRatingJson(draft), draft))
                }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                if (_uiState.value.ratingComposer !== submitting) return@launch
                _uiState.update { it.copy(ratingComposer = it.ratingComposer?.copy(isPublishing = false, error = failure.message ?: "Could not prepare rating.")) }
            }
        }
    }

    fun completeRatingSignature(requestId: String?, signedEventJson: String) {
        val request = _uiState.value.pendingRatingSignRequest ?: return
        if (request.id != requestId || relaySync.activeSession.value != request.session) return
        viewModelScope.launch {
            val entry = try {
                val event = relaySync.decodeSignedRating(signedEventJson, request.draft)
                if (relaySync.activeSession.value != request.session ||
                    _uiState.value.pendingRatingSignRequest?.id != request.id
                ) return@launch
                reviewOutboxDispatcher.enqueue(event, request.draft.publicationAuthorPubkey)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failPendingRatingSignature(request.id, failure.message ?: "Could not save review locally.")
                return@launch
            }

            // Delivery outlives the sheet. Only the matching request may change its editor.
            if (_uiState.value.pendingRatingSignRequest?.id == request.id && relaySync.activeSession.value == request.session) {
                latestSavedReviewId = entry.event.id
                _uiState.update { it.finishSignature(request.id).copy(latestReviewDelivery = entry.deliveryLabel()) }
                onMessage(entry.deliveryLabel())
                _uiState.value.ratingsPage?.book?.takeIf { it.coordinate == request.draft.publicationCoordinate }?.let(::showRatings)
            }
            val status = try {
                reviewOutboxDispatcher.deliverSaved(entry).deliveryLabel()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "Review saved locally; delivery needs retry."
            }
            if (latestSavedReviewId == entry.event.id && relaySync.activeSession.value == request.session) {
                _uiState.update { it.copy(latestReviewDelivery = status) }
                if (status != entry.deliveryLabel()) onMessage(status)
            }
        }
    }

    fun failPendingRatingSignature(requestId: String, message: String) {
        _uiState.update { it.finishSignature(requestId, message) }
    }
}

private fun ReviewOutboxEntry.deliveryLabel(): String = when {
    completedByUserAtMillis != null -> "Review marked as delivered."
    isComplete -> "Review delivered to configured relays."
    citrine == ReviewDeliveryState.ACCEPTED -> "Review saved locally and published to Citrine; remote relay sync is pending."
    lastFailure != null -> "Review saved locally; delivery needs retry."
    else -> "Review saved locally; syncing when a connection is available."
}
