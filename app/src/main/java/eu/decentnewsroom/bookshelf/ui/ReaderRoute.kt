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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.epub.EpubDerivativeCache
import eu.decentnewsroom.bookshelf.data.epub.EpubReadingStore
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.data.onboarding.OnboardingTipStore
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.narration.NarrationChapterSources
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobookScreen
import eu.decentnewsroom.bookshelf.ui.books.BookOpeningScreen
import eu.decentnewsroom.bookshelf.ui.reader.LocalEpubReader
import eu.decentnewsroom.bookshelf.ui.reader.ReaderMedia
import eu.decentnewsroom.bookshelf.ui.reader.ReaderScreen
import eu.decentnewsroom.bookshelf.ui.reader.ReaderUiState
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.Destination
import eu.decentnewsroom.bookshelf.ui.theme.readerColors

/** Reader-only adapters. None of the navigation or signing actions need access to local EPUB files. */
internal class ReaderResources(
    val preferences: ReaderSettingsStore,
    val narrationSources: NarrationChapterSources,
    val onboarding: OnboardingTipStore,
    val media: ReaderMedia,
    val epubRepository: EpubRepository,
    val epubCache: EpubDerivativeCache,
    val epubReadingStore: EpubReadingStore,
)

@Composable
internal fun ReaderRoute(
    host: BookshelfHost,
    destination: Destination.Reader,
    resources: ReaderResources,
    startAudioDownload: (BookDetail) -> Unit,
) {
    val preferences by resources.preferences.readerPreferences.collectAsStateWithLifecycle()
    val publication = destination.publication
    if (publication is ReaderPublicationId.LocalEpub) {
        key(publication) {
            val highlights by host.highlights.uiState.collectAsStateWithLifecycle()
            LocalEpubReader(
                bookId = publication,
                narration = host.reader.audiobookPlayback.narration,
                narrationSources = resources.narrationSources,
                repository = resources.epubRepository,
                cache = resources.epubCache,
                store = resources.epubReadingStore,
                preferences = preferences,
                selectedTab = destination.tab,
                onBack = host::back,
                onTabSelected = host::selectTab,
                onFontSize = resources.preferences::setFontSizeSp,
                onLineHeight = resources.preferences::setLineHeightMultiplier,
                onTheme = resources.preferences::setTheme,
                onAlignment = resources.preferences::setParagraphAlignment,
                onFont = resources.preferences::setFontFamily,
                highlightDelivery = highlights.highlightDelivery,
                highlightComposer = highlights.highlightComposer,
                epubRevision = highlights.epubRevision,
                onMessage = host.shell::message,
                onShowHighlightComposer = host.highlights::showHighlightComposer,
                onDeleteHighlight = host.highlights::deletePrivateHighlight,
                onUpdateHighlightComment = host.highlights::updateHighlightComment,
                onSubmitHighlight = host.highlights::submitHighlight,
                onDismissHighlightComposer = host.highlights::dismissHighlightComposer,
            )
        }
        return
    }

    val current by host.reader.uiState.collectAsStateWithLifecycle()
    val reader = when (val state = current) {
        is ReaderUiState.Closed -> return
        is ReaderUiState.Opening -> return BookOpeningScreen(state.loadingBook)
        is ReaderUiState.Reading -> state
    }
    val sessionId = reader.readerOpenRequestId
    val selectedBook = reader.selectedBook
    val coordinate = selectedBook.summary.coordinate
    val isSaved by host.account.uiState.collectSelected { coordinate in it.savedCoordinates }
    val online by host.shell.online.collectAsStateWithLifecycle()
    key(sessionId) {
        if (selectedBook.summary.isAudiobook) {
            val download by host.reader.audiobookDownloadState.collectSelected { it[coordinate] }
            AudiobookScreen(
                detail = selectedBook,
                colors = preferences.theme.readerColors,
                isSaved = isSaved,
                initialChapterIndex = reader.readerInitialChapterIndex,
                playback = host.reader.audiobookPlayback,
                download = download,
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
        } else {
            val signedIn by host.account.uiState.collectSelected { it.signerSession != null }
            val highlights by host.highlights.uiState.collectAsStateWithLifecycle()
            val reviews by host.details.uiState.collectAsStateWithLifecycle()
            val bookHighlights = remember(highlights.highlights, coordinate) {
                highlights.highlights.filter { it.epubSource == null && it.bookCoordinate == coordinate }
            }
            val progress by resources.preferences.progress.collectSelected { it[coordinate] }
            val seenTips by resources.onboarding.seenTips.collectAsStateWithLifecycle()
            ReaderScreen(
                media = resources.media,
                narration = host.reader.audiobookPlayback.narration,
                narrationSources = resources.narrationSources,
                detail = selectedBook,
                isSaved = isSaved,
                preferences = preferences,
                progress = progress
                    ?: ReadingProgress.initial(coordinate, selectedBook.chapters.size),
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
                onFontSizeChanged = resources.preferences::setFontSizeSp,
                onLineHeightChanged = resources.preferences::setLineHeightMultiplier,
                onThemeChanged = resources.preferences::setTheme,
                onParagraphAlignmentChanged = resources.preferences::setParagraphAlignment,
                highlights = bookHighlights,
                highlightDelivery = highlights.highlightDelivery,
                highlightComposer = highlights.highlightComposer?.takeIf {
                    it.highlight.epubSource == null && it.highlight.bookCoordinate == coordinate
                },
                onSaveHighlight = { chapter, text, start, end ->
                    host.highlights.saveHighlight(selectedBook, chapter, text, start, end)
                },
                onShowHighlightComposer = host.highlights::showHighlightComposer,
                onDeleteHighlight = host.highlights::deletePrivateHighlight,
                onUpdateHighlightComment = host.highlights::updateHighlightComment,
                onSubmitHighlight = host.highlights::submitHighlight,
                onDismissHighlightComposer = host.highlights::dismissHighlightComposer,
                seenTips = seenTips,
                onTipSeen = resources.onboarding::markSeen,
                initialChapterIndex = reader.readerInitialChapterIndex,
                onInitialPositioned = { book, index, offset ->
                    host.reader.readerInitiallyPositioned(sessionId, book, index, offset)
                },
                readingState = host.activeReading(),
                isSignedIn = signedIn,
                inlineReviewComposer = reviews.ratingComposer?.takeIf { reviews.inlineRatingComposer && it.book.coordinate == coordinate },
                inlineReviewStatus = reviews.latestReviewDelivery?.takeIf { reviews.inlineReviewCoordinate == coordinate },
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
    }
    reader.pendingBookUpdate?.let { offer ->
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
