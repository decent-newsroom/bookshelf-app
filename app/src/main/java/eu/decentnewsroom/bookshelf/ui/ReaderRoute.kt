package eu.decentnewsroom.bookshelf.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobookScreen
import eu.decentnewsroom.bookshelf.ui.books.BookOpeningScreen
import eu.decentnewsroom.bookshelf.ui.reader.LocalEpubReader
import eu.decentnewsroom.bookshelf.ui.reader.ReaderScreen
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.Destination
import eu.decentnewsroom.bookshelf.ui.theme.readerColors

@Composable
internal fun ReaderRoute(
    host: BookshelfHost,
    destination: Destination.Reader,
    preferences: ReaderPreferences,
    activeReading: ReadingState,
    startAudioDownload: (BookDetail) -> Unit,
) {
    val publication = destination.publication
    if (publication is ReaderPublicationId.LocalEpub) {
        key(publication) {
            LocalEpubReader(
                bookId = publication,
                repository = host.epubRepository,
                cache = host.epubCache,
                store = host.epubReadingStore,
                preferences = preferences,
                selectedTab = destination.tab,
                onBack = host::back,
                onTabSelected = host::selectTab,
                onFontSize = host.preferences::setFontSizeSp,
                onLineHeight = host.preferences::setLineHeightMultiplier,
                onTheme = host.preferences::setTheme,
                onAlignment = host.preferences::setParagraphAlignment,
                onFont = host.preferences::setFontFamily,
            )
        }
        return
    }

    val reader by host.reader.uiState.collectAsStateWithLifecycle()
    val sessionId = reader.readerOpenRequestId
    val selectedBook = reader.selectedBook
    val account by host.account.uiState.collectAsStateWithLifecycle()
    val online by host.online.collectAsStateWithLifecycle()
    val audioDownloads by host.reader.audiobookDownloadState.collectAsStateWithLifecycle()
    val highlights by host.highlights.uiState.collectAsStateWithLifecycle()
    val reviews by host.details.uiState.collectAsStateWithLifecycle()
    val progress by host.preferences.progress.collectAsStateWithLifecycle()
    val seenTips by host.onboarding.seenTips.collectAsStateWithLifecycle()
    when {
        selectedBook != null && selectedBook.summary.isAudiobook -> key(sessionId) {
            val coordinate = selectedBook.summary.coordinate
            AudiobookScreen(
                detail = selectedBook,
                colors = preferences.theme.readerColors,
                isSaved = coordinate in account.savedCoordinates,
                initialChapterIndex = reader.readerInitialChapterIndex,
                playback = host.reader.audiobookPlayback,
                download = audioDownloads[coordinate],
                isDownloaded = host.reader::isAudiobookChapterDownloaded,
                isOnline = online,
                isRefreshingPlaylist = reader.isRefreshingAudiobook,
                isRetryingChapters = reader.isRetryingAudiobookChapters,
                onBack = host::back,
                onToggleSaved = { host.toggleSaved(selectedBook.summary) },
                onBookActions = { host.details.showBookActions(selectedBook.summary) },
                onDownload = { startAudioDownload(selectedBook) },
                onRetryDownload = { host.reader.retryAudiobookDownload(coordinate) },
                onCancelDownload = { host.reader.cancelAudiobookDownload(coordinate) },
                onRemoveDownload = { host.reader.removeAudiobookDownload(coordinate) },
                onRefreshPlaylist = host.reader::refreshAudiobookPlaylist,
                onRetryChapters = host.reader::retryAudiobookChapters,
            )
        }

        selectedBook != null -> key(sessionId) {
            ReaderScreen(
                media = host.media,
                detail = selectedBook,
                isSaved = account.savedCoordinates.contains(selectedBook.summary.coordinate),
                preferences = preferences,
                progress = progress[selectedBook.summary.coordinate]
                    ?: ReadingProgress.initial(
                        bookCoordinate = selectedBook.summary.coordinate,
                        chapterCount = selectedBook.chapters.size,
                    ),
                selectedTab = destination.tab,
                onBack = host::back,
                onTabSelected = host::selectTab,
                onToggleSaved = { host.toggleSaved(selectedBook.summary) },
                onBookActions = { host.details.showBookActions(selectedBook.summary) },
                onLoadChapterBatch = host.reader::loadChapterBatch,
                isLoadingChapterBatch = reader.isLoadingChapterBatch,
                canLoadChapterBatch = online,
                onDownloadRemainingChapters = host.reader::downloadRemainingChapters,
                isDownloadingRemainingChapters = reader.isDownloadingRemainingChapters,
                onRetryOutline = host.reader::retryBookOutline,
                onReaderObservation = { book, observation, persist ->
                    host.reader.observeReaderProgress(sessionId, book, observation, persist)
                },
                onFontSizeChanged = host.preferences::setFontSizeSp,
                onLineHeightChanged = host.preferences::setLineHeightMultiplier,
                onThemeChanged = host.preferences::setTheme,
                onParagraphAlignmentChanged = host.preferences::setParagraphAlignment,
                highlights = highlights.highlights.filter { it.bookCoordinate == selectedBook.summary.coordinate },
                highlightDelivery = highlights.highlightDelivery,
                highlightComposer = highlights.highlightComposer,
                onSaveHighlight = { chapter, text, start, end ->
                    host.highlights.saveHighlight(selectedBook, chapter, text, start, end)
                },
                onShowHighlightComposer = host.highlights::showHighlightComposer,
                onDeleteHighlight = host.highlights::deletePrivateHighlight,
                onUpdateHighlightComment = host.highlights::updateHighlightComment,
                onSubmitHighlight = host.highlights::submitHighlight,
                onDismissHighlightComposer = host.highlights::dismissHighlightComposer,
                seenTips = seenTips,
                onTipSeen = host.onboarding::markSeen,
                initialChapterIndex = reader.readerInitialChapterIndex,
                onInitialPositioned = { book, index, offset ->
                    host.reader.readerInitiallyPositioned(sessionId, book, index, offset)
                },
                readingState = activeReading,
                isSignedIn = account.signerSession != null,
                inlineReviewComposer = reviews.ratingComposer?.takeIf { reviews.inlineRatingComposer && it.book.coordinate == selectedBook.summary.coordinate },
                inlineReviewStatus = reviews.latestReviewDelivery?.takeIf { reviews.inlineReviewCoordinate == selectedBook.summary.coordinate },
                onTrackReading = host.reader::trackReading,
                onResetTracking = host.reader::resetReading,
                onStopTracking = host.reader::stopReading,
                onFinishBook = host.reader::finishReading,
                onSyncReading = host.reading::syncReading,
                onPrepareInlineReview = { host.details.prepareInlineReview(selectedBook.summary) },
                onReviewStarsChanged = host.details::updateRatingStars,
                onReviewOpinionChanged = host.details::updateRatingOpinion,
                onSubmitInlineReview = host.details::submitRatingReview,
                onDiscardInlineReview = host.details::dismissRatingComposer,
            )
        }
        else -> BookOpeningScreen(reader.loadingBook)
    }
    reader.pendingBookUpdate?.takeIf {
        it.session == sessionId && reader.selectedBook === it.original
    }?.let { offer ->
        AlertDialog(
            onDismissRequest = host.reader::dismissBookUpdate,
            title = { Text("Book update available") },
            text = { Text(if (offer.original.summary.isAudiobook)
                "Changes were found in this audiobook. Update the cached playlist and any downloaded audio? The current download stays available while replacement audio downloads."
            else "Changes were found in this book. Update the downloaded copy? The current copy stays available if the update cannot be completed.") },
            confirmButton = { TextButton(onClick = host.reader::confirmBookUpdate) { Text("Update") } },
            dismissButton = { TextButton(onClick = host.reader::dismissBookUpdate) { Text("Keep current copy") } },
        )
    }
}

@Composable
internal fun rememberAudioDownload(host: BookshelfHost): (BookDetail) -> Unit {
    val context = LocalContext.current
    var requestedDownloadNotifications by rememberSaveable { mutableStateOf(false) }
    val requestDownloadNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return { book ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requestedDownloadNotifications &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestedDownloadNotifications = true
            requestDownloadNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        host.reader.downloadAudiobook(book)
    }
}
