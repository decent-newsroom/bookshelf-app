package eu.decentnewsroom.bookshelf.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.BookActionsSheet
import eu.decentnewsroom.bookshelf.ui.books.BookDetailsSheet
import eu.decentnewsroom.bookshelf.ui.library.PersonalLabelsSheet
import eu.decentnewsroom.bookshelf.ui.ratings.RatingComposerSheet
import eu.decentnewsroom.bookshelf.ui.ratings.RatingsSheet
import eu.decentnewsroom.bookshelf.ui.shell.BookShareActions
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun BookSheets(
    host: BookshelfHost,
    preferences: ReaderSettingsStore,
    bookShareActions: BookShareActions,
    editLabels: ((BookSummary) -> Unit)?,
) {
    val reviews by host.details.uiState.collectAsStateWithLifecycle()
    val hasCovers = reviews.bookActions != null || reviews.bookDetails != null
    if (!hasCovers && reviews.ratingsPage == null && (reviews.ratingComposer == null || reviews.inlineRatingComposer)) return
    val account by host.account.uiState.collectAsStateWithLifecycle()
    if (hasCovers) {
        val online by host.shell.online.collectAsStateWithLifecycle()
        val progress by preferences.progress.collectAsStateWithLifecycle()
        val activeReading = host.activeReading()
        WithBookPresentations(progress, activeReading) {
            reviews.bookActions?.let { book ->
                BookActionsSheet(
                    book = book,
                    isSaved = book.coordinate in account.savedCoordinates,
                    isTracked = activeReading.tracked.any { it.bookCoordinate == book.coordinate },
                    localRelayConfigured = account.localRelayUrl != null,
                    isBroadcasting = account.isBroadcastingBook,
                    onDismiss = host.details::dismissBookActions,
                    onStopTracking = {
                        host.details.dismissBookActions()
                        host.reader.stopReading(book.coordinate)
                    },
                    onToggleSaved = {
                        host.details.dismissBookActions()
                        host.toggleSaved(book)
                    },
                    onDetails = { host.showBookDetails(book) },
                    onRateReview = { host.details.showRatingComposer(book) },
                    onShare = {
                        host.details.dismissBookActions()
                        bookShareActions.share(book)
                    },
                    onCopyLink = {
                        host.details.dismissBookActions()
                        bookShareActions.copyLink(book)
                    },
                    onBroadcast = {
                        host.details.dismissBookActions()
                        host.account.broadcastBookToLocalRelay(book)
                    },
                    isOnline = online,
                    onRefresh = { host.refreshDownloadedBook(book) },
                    onEditLabels = editLabels?.let { edit ->
                        {
                            host.details.dismissBookActions()
                            edit(book)
                        }
                    },
                    onMarkAsRead = {
                        host.details.dismissBookActions()
                        host.reader.markBookAsRead(book)
                    },
                )
            }
            reviews.bookDetails?.let { details ->
                BookDetailsSheet(
                    details = details,
                    onDismiss = host.details::dismissBookDetails,
                    onShowRatings = { host.details.showRatings(details.book) },
                    onRead = { host.openBook(details.book) },
                    recommendations = reviews.recommendationPage?.takeIf { it.seed.id == details.book.id },
                    isOnline = online,
                    savedCoordinates = account.savedCoordinates,
                    onRetryRecommendations = host.details::retryRecommendations,
                    onOpenRecommendation = { book ->
                        if (!book.canOpen) host.showBookDetails(book) else host.openBook(book)
                    },
                    onRecommendationActions = host.details::showBookActions,
                )
            }
        }
    }
    reviews.ratingsPage?.let { page ->
        RatingsSheet(
            page = page,
            activePubkey = account.signerSession?.pubkey,
            onDismiss = host.details::dismissRatings,
            onAddReview = host.details::showRatingComposer,
        )
    }
    reviews.ratingComposer?.takeUnless { reviews.inlineRatingComposer }?.let { composer ->
        RatingComposerSheet(
            composer = composer,
            onDismiss = host.details::dismissRatingComposer,
            onStarsChanged = host.details::updateRatingStars,
            onOpinionChanged = host.details::updateRatingOpinion,
            onSubmit = host.details::submitRatingReview,
        )
    }
}

@Composable
internal fun EditLabels(
    host: BookshelfHost,
    book: BookSummary,
    owner: String,
    personalLabels: Map<String, Set<String>>,
    error: String?,
    onDismiss: () -> Unit,
) {
    var labelError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    PersonalLabelsSheet(
        book = book,
        allLabels = personalLabels.values.flatten().toSet(),
        selected = personalLabels[book.coordinate].orEmpty(),
        error = labelError ?: error,
        onDismiss = onDismiss,
        onSave = { labels ->
            scope.launch {
                try {
                    host.labels.saveLabels(book, labels, owner)
                    onDismiss()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    labelError = failure.message ?: "Could not save personal labels."
                }
            }
        },
    )
}
