@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package eu.decentnewsroom.bookshelf.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.data.discovery.CuratedShelf
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.mercury.TrustedCoverImagePolicy
import eu.decentnewsroom.bookshelf.data.nostr.AndroidExternalSigner
import eu.decentnewsroom.bookshelf.data.nostr.AndroidSignerResult
import eu.decentnewsroom.bookshelf.data.onboarding.OnboardingTip
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.reader.ReaderTheme
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobookMiniPlayer
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobookScreen
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobooksScreen
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.theme.BookshelfTheme
import eu.decentnewsroom.bookshelf.ui.books.BookActionsSheet
import eu.decentnewsroom.bookshelf.ui.books.BookDetailsSheet
import eu.decentnewsroom.bookshelf.ui.books.BookOpeningScreen
import eu.decentnewsroom.bookshelf.ui.home.HomeScreen
import eu.decentnewsroom.bookshelf.ui.books.LocalBookReadingPresentations
import eu.decentnewsroom.bookshelf.ui.components.BookshelfBottomBar
import eu.decentnewsroom.bookshelf.ui.library.MyBooksScreen
import eu.decentnewsroom.bookshelf.ui.ratings.RatingComposerSheet
import eu.decentnewsroom.bookshelf.ui.ratings.RatingsSheet
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.ui.reader.LocalEpubReader
import eu.decentnewsroom.bookshelf.ui.reader.ReaderScreen
import eu.decentnewsroom.bookshelf.ui.search.SearchScreen
import eu.decentnewsroom.bookshelf.ui.shell.rememberExternalSignerActions
import eu.decentnewsroom.bookshelf.ui.shell.rememberBookShareActions
import eu.decentnewsroom.bookshelf.ui.settings.AccountSettingsActions
import eu.decentnewsroom.bookshelf.ui.settings.AccountSettingsState
import eu.decentnewsroom.bookshelf.ui.settings.SettingsActions
import eu.decentnewsroom.bookshelf.ui.settings.SettingsScreen
import eu.decentnewsroom.bookshelf.ui.settings.SettingsViewModel
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialDestination
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import eu.decentnewsroom.bookshelf.ui.theme.readerColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookshelfApp(viewModel: BookshelfViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val audioDownloads by viewModel.audiobookDownloadState.collectAsStateWithLifecycle()
    var epubHash by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val labelOwner = state.signerSession?.pubkey
    val labelStore = eu.decentnewsroom.bookshelf.AppGraph.personalLabels
    val labelState by labelStore.state.collectAsStateWithLifecycle()
    var labelsReady by remember(labelOwner) { mutableStateOf(false) }
    var editingLabels by remember(labelOwner) { mutableStateOf<BookSummary?>(null) }
    var labelError by remember(labelOwner) { mutableStateOf<String?>(null) }
    val labelScope = rememberCoroutineScope()
    LaunchedEffect(labelStore, labelOwner) {
        labelStore.setOwner(labelOwner)
        labelsReady = true
    }
    val labelsBelongToOwner = labelsReady && labelState.owner == (labelOwner?.trim()?.lowercase() ?: "guest")
    val personalLabels = if (labelsBelongToOwner) labelState.labelsByBook.mapValues { it.value.toSet() } else emptyMap()
    var requestedDownloadNotifications by rememberSaveable { mutableStateOf(false) }
    val requestDownloadNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val startAudioDownload: (BookDetail) -> Unit = { book ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requestedDownloadNotifications &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestedDownloadNotifications = true
            requestDownloadNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.downloadAudiobook(book)
    }
    val activeReading = activeReadingState(state.readingState, state.readingStateAccountPubkey, state.signerSession?.pubkey)
    LaunchedEffect(labelOwner, labelsBelongToOwner, state.isOnline, state.readingStateAccountPubkey) {
        if (labelsBelongToOwner && labelOwner != null && state.readingStateAccountPubkey == labelOwner) viewModel.refreshPersonalLabels()
    }
    LaunchedEffect(labelState, labelsBelongToOwner, labelOwner, activeReading.preferences.publishLabels) {
        if (labelsBelongToOwner && activeReading.preferences.publishLabels) viewModel.onPersonalLabelsChanged()
    }
    val presentations = bookReadingPresentations(
        state.readingProgress, activeReading,
        state.savedBooks + state.curatedShelves.flatMap { it.books } + state.communityShelves.flatMap { it.books } + state.communityDetailBooks + state.searchResults.map { it.book } +
            activeReading.tracked.mapNotNull { it.book } + activeReading.finished.mapNotNull { it.book } +
            (state.recommendationPage?.result?.books ?: emptyList()) +
            listOfNotNull(state.loadingBook, state.bookActions, state.bookDetails?.book, state.selectedBook?.summary),
    )
    val snackbarHostState = remember { SnackbarHostState() }
    val bookShareActions = rememberBookShareActions(snackbarHostState)
    val homeListState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) viewModel.setReadingForeground(true)
            if (event == Lifecycle.Event.ON_STOP) viewModel.setReadingForeground(false)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        viewModel.setReadingForeground(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setReadingForeground(false)
        }
    }
    BackHandler(
        enabled = epubHash != null || state.selectedBook != null ||
            state.isLoadingBook ||
            state.isSearchOpen ||
            state.openCommunityShelf != null ||
            state.tab != BookshelfTab.Home,
    ) {
        if (epubHash != null) epubHash = null
        else if (state.selectedBook != null || state.isLoadingBook) viewModel.closeBook()
        else if (state.openCommunityShelf != null) viewModel.closeCommunityShelf()
        else viewModel.returnHome()
    }
    val signerActions = rememberExternalSignerActions(state, viewModel)
    val signerAvailable = signerActions.signerAvailable
    val startExternalSignerLogin = signerActions.startLogin

    LaunchedEffect(state.syncMessage) {
        val message = state.syncMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        viewModel.dismissSyncMessage(message)
    }

    CompositionLocalProvider(LocalBookReadingPresentations provides presentations) {
    BookshelfTheme(theme = state.readerPreferences.theme) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (state.selectedBook == null && epubHash == null) {
                    Column {
                        AudiobookMiniPlayer(viewModel.audiobookPlayback, viewModel::reopenActiveAudiobook)
                        BookshelfBottomBar(
                            selected = state.tab,
                            onSelected = viewModel::selectTab,
                        )
                    }
                }
            },
        ) { padding ->
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                color = MaterialTheme.colorScheme.background,
            ) {
                val selectedBook = state.selectedBook
                val localHash = epubHash
                when {
                    localHash != null -> key(localHash) {
                        LocalEpubReader(
                            bookId = ReaderPublicationId.LocalEpub(localHash),
                            repository = AppGraph.epubRepository,
                            cache = AppGraph.epubCache,
                            store = AppGraph.epubReadingStore,
                            preferences = state.readerPreferences,
                            selectedTab = state.tab,
                            onBack = { epubHash = null },
                            onTabSelected = { tab -> epubHash = null; viewModel.selectTab(tab) },
                            onFontSize = viewModel::setReaderFontSize,
                            onLineHeight = viewModel::setReaderLineHeight,
                            onTheme = viewModel::setReaderTheme,
                            onAlignment = viewModel::setReaderParagraphAlignment,
                            onFont = AppGraph.readerSettings::setFontFamily,
                        )
                    }

                    selectedBook != null && selectedBook.summary.isAudiobook -> key(state.readerOpenRequestId) {
                        val coordinate = selectedBook.summary.coordinate
                        AudiobookScreen(
                            detail = selectedBook,
                            colors = state.readerPreferences.theme.readerColors,
                            isSaved = coordinate in state.savedCoordinates,
                            initialChapterIndex = state.readerInitialChapterIndex,
                            playback = viewModel.audiobookPlayback,
                            download = audioDownloads[coordinate],
                            isDownloaded = viewModel::isAudiobookChapterDownloaded,
                            isOnline = state.isOnline,
                            isRefreshingPlaylist = state.isRefreshingAudiobook,
                            isRetryingChapters = state.isRetryingAudiobookChapters,
                            onBack = viewModel::closeBook,
                            onToggleSaved = { viewModel.toggleSaved(selectedBook.summary) },
                            onBookActions = { viewModel.showBookActions(selectedBook.summary) },
                            onDownload = { startAudioDownload(selectedBook) },
                            onRetryDownload = { viewModel.retryAudiobookDownload(coordinate) },
                            onCancelDownload = { viewModel.cancelAudiobookDownload(coordinate) },
                            onRemoveDownload = { viewModel.removeAudiobookDownload(coordinate) },
                            onRefreshPlaylist = viewModel::refreshAudiobookPlaylist,
                            onRetryChapters = viewModel::retryAudiobookChapters,
                        )
                    }

                    selectedBook != null -> key(state.readerOpenRequestId) {
                        ReaderScreen(
                            detail = selectedBook,
                            isSaved = state.savedCoordinates.contains(selectedBook.summary.coordinate),
                            preferences = state.readerPreferences,
                            progress = state.readingProgress[selectedBook.summary.coordinate]
                                ?: ReadingProgress.initial(
                                    bookCoordinate = selectedBook.summary.coordinate,
                                    chapterCount = selectedBook.chapters.size,
                                ),
                            selectedTab = state.tab,
                            onBack = viewModel::closeBook,
                            onTabSelected = viewModel::selectTab,
                            onToggleSaved = { viewModel.toggleSaved(selectedBook.summary) },
                            onBookActions = { viewModel.showBookActions(selectedBook.summary) },
                            onLoadChapterBatch = viewModel::loadChapterBatch,
                            isLoadingChapterBatch = state.isLoadingChapterBatch,
                            canLoadChapterBatch = state.isOnline,
                            onDownloadRemainingChapters = viewModel::downloadRemainingChapters,
                            isDownloadingRemainingChapters = state.isDownloadingRemainingChapters,
                            onRetryOutline = viewModel::retryBookOutline,
                            onReaderObservation = { book, observation, persist ->
                                viewModel.observeReaderProgress(state.readerOpenRequestId, book, observation, persist)
                            },
                            onFontSizeChanged = viewModel::setReaderFontSize,
                            onLineHeightChanged = viewModel::setReaderLineHeight,
                            onThemeChanged = viewModel::setReaderTheme,
                            onParagraphAlignmentChanged = viewModel::setReaderParagraphAlignment,
                            highlights = state.highlights.filter { it.bookCoordinate == selectedBook.summary.coordinate },
                            highlightDelivery = state.highlightDelivery,
                            highlightComposer = state.highlightComposer,
                            onSaveHighlight = viewModel::saveHighlight,
                            onShowHighlightComposer = viewModel::showHighlightComposer,
                            onDeleteHighlight = viewModel::deletePrivateHighlight,
                            onUpdateHighlightComment = viewModel::updateHighlightComment,
                            onSubmitHighlight = viewModel::submitHighlight,
                            onDismissHighlightComposer = viewModel::dismissHighlightComposer,
                            seenTips = state.seenOnboardingTips,
                            onTipSeen = viewModel::markOnboardingTipSeen,
                            initialChapterIndex = state.readerInitialChapterIndex,
                            onInitialPositioned = viewModel::readerInitiallyPositioned,
                            readingState = activeReading,
                            isSignedIn = state.signerSession != null,
                            inlineReviewComposer = state.ratingComposer?.takeIf { state.inlineRatingComposer && it.book.coordinate == selectedBook.summary.coordinate },
                            inlineReviewStatus = state.latestReviewDelivery?.takeIf { state.inlineReviewCoordinate == selectedBook.summary.coordinate },
                            onTrackReading = viewModel::trackReading,
                            onResetTracking = viewModel::resetReading,
                            onStopTracking = viewModel::stopReading,
                            onFinishBook = viewModel::finishReading,
                            onSyncReading = viewModel::syncReading,
                            onPrepareInlineReview = viewModel::prepareInlineReview,
                            onReviewStarsChanged = viewModel::updateRatingStars,
                            onReviewOpinionChanged = viewModel::updateRatingOpinion,
                            onSubmitInlineReview = viewModel::submitRatingReview,
                            onDiscardInlineReview = viewModel::dismissRatingComposer,
                        )
                    }

                    state.isLoadingBook -> BookOpeningScreen(state.loadingBook)

                    else -> when {
                        state.isSearchOpen -> SearchScreen(
                            state = state,
                            onQueryChanged = viewModel::updateQuery,
                            onSearch = viewModel::submitSearch,
                            onSearchBookContentsChanged = viewModel::setSearchBookContents,
                            onPreferAudiobooksChanged = viewModel::setPreferAudiobooks,
                            onOpenMatch = viewModel::openMatchingChapter,
                            onOpen = viewModel::openBook,
                            onLongPress = viewModel::showBookActions,
                        )

                        state.openCommunityShelf != null -> eu.decentnewsroom.bookshelf.ui.home.CommunityShelfScreen(
                            shelf = checkNotNull(state.openCommunityShelf),
                            books = state.communityDetailBooks,
                            loading = state.communityDetailLoading,
                            online = state.isOnline,
                            savedCoordinates = state.savedCoordinates,
                            onBack = viewModel::closeCommunityShelf,
                            onRetry = viewModel::retryCommunityShelf,
                            onOpen = viewModel::openBook,
                            onLongPress = viewModel::showBookActions,
                            followRelayHints = state.discoverySettings.followRelayHints,
                            hintMessage = state.communityHintMessage,
                            onLoadFromHint = viewModel::loadCommunityBookFromHint,
                        )

                        state.tab == BookshelfTab.Home -> HomeScreen(
                            shelves = if (state.discoverySettings.showDefaultShelves) state.curatedShelves else emptyList(),
                            communityShelves = state.communityShelves,
                            isLoadingCommunity = state.isLoadingCommunityShelves,
                            communityMessage = state.communityShelfMessage,
                            onOpenCommunityShelf = viewModel::openCommunityShelf,
                            isLoading = state.discoverySettings.showDefaultShelves && state.isLoadingShelves,
                            continueReading = mostRecentlyOpenedSavedBook(
                                savedBooks = state.savedBooks,
                                readingProgress = state.readingProgress,
                                finishedCoordinates = activeReading.finished.map { it.bookCoordinate }.toSet(),
                                rereadingCoordinates = presentations.filterValues { it.hasStarted && !it.isMarkedFinished }.keys,
                            ),
                            message = state.shelfMessage.takeIf { state.discoverySettings.showDefaultShelves },
                            profileName = state.nostrProfile?.preferredName,
                            listState = homeListState,
                            onSearch = viewModel::openSearch,
                            onRetry = viewModel::retryShelves,
                            onOpen = viewModel::openBook,
                            onLongPress = viewModel::showBookActions,
                            readingNow = activeReading.tracked,
                            finishedBooks = activeReading.finished,
                            onResolveReading = viewModel::openReadingCoordinate,
                        )

                        state.tab == BookshelfTab.MyBooks -> MyBooksScreen(
                            books = state.savedBooks,
                            savedCoordinates = state.savedCoordinates,
                            onOpen = viewModel::openBook,
                            error = state.error,
                            onLongPress = viewModel::showBookActions,
                            onRemove = viewModel::toggleSaved,
                            presentations = presentations,
                            readingProgress = state.readingProgress,
                            audiobookOpenedAt = state.audiobookOpenedAt,
                            labelsByBook = personalLabels,
                            onEditLabels = { if (labelsBelongToOwner) { labelError = null; editingLabels = it } },
                            epubRepository = AppGraph.epubRepository,
                            epubReadingStore = AppGraph.epubReadingStore,
                            onOpenEpub = { epubHash = it.sha256 },
                            onImportNostrBook = viewModel::saveAndOpenBook,
                            onSyncLabels = if (labelsBelongToOwner && labelOwner != null && state.isOnline) viewModel::refreshPersonalLabels else null,
                        )

                        state.tab == BookshelfTab.Audiobooks -> AudiobooksScreen(
                            downloads = audioDownloads.values,
                            playback = viewModel.audiobookPlayback,
                            savedCoordinates = state.savedCoordinates,
                            error = state.error,
                            onOpen = viewModel::openBook,
                            onOpenDownload = viewModel::openDownloadedAudiobook,
                            onBookActions = viewModel::showBookActions,
                            onCancelDownload = viewModel::cancelAudiobookDownload,
                            onRetryDownload = viewModel::retryAudiobookDownload,
                            onRemoveDownload = viewModel::removeAudiobookDownload,
                        )

                        state.tab == BookshelfTab.Settings -> {
                            val settingsViewModel: SettingsViewModel = viewModel()
                            val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
                            LaunchedEffect(settingsViewModel) { settingsViewModel.refreshStats() }
                            SettingsScreen(
                                state = settingsState,
                                audiobookPlayback = viewModel.audiobookPlayback,
                                actions = SettingsActions(
                                    setShowDefaultShelves = settingsViewModel::setShowDefaultShelves,
                                    setLoadCommunityShelves = settingsViewModel::setLoadCommunityShelves,
                                    setFollowRelayHints = settingsViewModel::setFollowRelayHints,
                                    setFontSize = settingsViewModel::setFontSize,
                                    setLineHeight = settingsViewModel::setLineHeight,
                                    setTheme = settingsViewModel::setTheme,
                                    setFont = settingsViewModel::setFont,
                                    setAlignment = settingsViewModel::setParagraphAlignment,
                                    addSource = settingsViewModel::addChapterSource,
                                    removeSource = settingsViewModel::removeChapterSource,
                                    restoreSources = settingsViewModel::restoreChapterSources,
                                    setLocalRelay = settingsViewModel::setLocalRelay,
                                    removeLocalRelay = settingsViewModel::removeLocalRelay,
                                    clearSelectedCaches = settingsViewModel::clearSelectedCaches,
                                    refreshStorage = settingsViewModel::refreshStats,
                                    setOfflineBookAllowanceMb = settingsViewModel::setOfflineBookAllowanceMb,
                                    clearPending = settingsViewModel::clearPendingPublications,
                                    setReadingPrivacy = settingsViewModel::setReadingPrivacy,
                                    setPublishLabels = settingsViewModel::setPublishLabels,
                                    retryLabelPublication = viewModel::onPersonalLabelsChanged,
                                ),
                                account = AccountSettingsState(
                                    profileName = state.nostrProfile?.preferredName,
                                    pubkey = state.signerSession?.pubkey,
                                    signerPackage = state.signerSession?.packageName,
                                    signerAvailable = signerAvailable,
                                    syncState = state.syncState.settingsLabel(),
                                    isSyncing = state.isSyncingDirectory,
                                    isPublishing = state.isPublishingDirectory,
                                    userReadRelays = settingsState.relayConfiguration.userRead,
                                    userWriteRelays = settingsState.relayConfiguration.userWrite,
                                    pendingAuthRequest = state.pendingNostrAuthSignRequest != null,
                                    pendingHighlightCount = settingsState.pendingHighlightCount,
                                    pendingReviewCount = settingsState.pendingReviewCount,
                                ),
                                accountActions = AccountSettingsActions(
                                    login = startExternalSignerLogin,
                                    signOut = viewModel::signOut,
                                    syncToDirectory = viewModel::syncToRelays,
                                    syncFromDirectory = viewModel::syncFromRelays,
                                    retryNow = settingsViewModel::retryPendingPublications,
                                ),
                                onBackFromSettings = viewModel::returnHome,
                                onTutorialDestination = { destination ->
                                    when (destination) {
                                        TutorialDestination.Home -> viewModel.returnHome()
                                        TutorialDestination.Search -> viewModel.openSearch()
                                        TutorialDestination.MyBooks -> viewModel.selectTab(BookshelfTab.MyBooks)
                                        TutorialDestination.Audiobooks -> viewModel.selectTab(BookshelfTab.Audiobooks)
                                        TutorialDestination.Storage,
                                        TutorialDestination.ReadingProgress,
                                        TutorialDestination.Account -> Unit // Handled inside SettingsScreen.
                                    }
                                },
                                onRetryReading = viewModel::syncReading,
                            )
                        }
                    }
                }
            }
        }
        state.pendingBookUpdate?.takeIf {
            it.session == state.readerOpenRequestId && state.selectedBook === it.original
        }?.let { offer ->
            AlertDialog(
                onDismissRequest = viewModel::dismissBookUpdate,
                title = { Text("Book update available") },
                text = { Text(if (offer.original.summary.isAudiobook)
                    "Changes were found in this audiobook. Update the cached playlist and any downloaded audio? The current download stays available while replacement audio downloads."
                else "Changes were found in this book. Update the downloaded copy? The current copy stays available if the update cannot be completed.") },
                confirmButton = { TextButton(onClick = viewModel::confirmBookUpdate) { Text("Update") } },
                dismissButton = { TextButton(onClick = viewModel::dismissBookUpdate) { Text("Keep current copy") } },
            )
        }
        state.bookActions?.let { book ->
            BookActionsSheet(
                book = book,
                isSaved = book.coordinate in state.savedCoordinates,
                isTracked = activeReading.tracked.any { it.bookCoordinate == book.coordinate },
                localRelayConfigured = state.localRelayUrl != null,
                isBroadcasting = state.isBroadcastingBook,
                onDismiss = viewModel::dismissBookActions,
                onStopTracking = {
                    viewModel.dismissBookActions()
                    viewModel.stopReading(book.coordinate)
                },
                onToggleSaved = {
                    viewModel.dismissBookActions()
                    viewModel.toggleSaved(book)
                },
                onDetails = { viewModel.showBookDetails(book) },
                onRateReview = { viewModel.showRatingComposer(book) },
                onShare = {
                    viewModel.dismissBookActions()
                    bookShareActions.share(book)
                },
                onCopyLink = {
                    viewModel.dismissBookActions()
                    bookShareActions.copyLink(book)
                },
                onBroadcast = { viewModel.broadcastBookToLocalRelay(book) },
                isOnline = state.isOnline,
                onRefresh = { viewModel.refreshDownloadedBook(book) },
                onEditLabels = if (labelsBelongToOwner) ({ viewModel.dismissBookActions(); labelError = null; editingLabels = book }) else null,
                onMarkAsRead = { viewModel.dismissBookActions(); viewModel.markBookAsRead(book) },
            )
        }
        editingLabels?.let { book ->
            eu.decentnewsroom.bookshelf.ui.library.PersonalLabelsSheet(
                book = book,
                allLabels = personalLabels.values.flatten().toSet(),
                selected = personalLabels[book.coordinate].orEmpty(),
                error = labelError ?: labelState.error,
                onDismiss = { editingLabels = null },
                onSave = { labels ->
                    labelScope.launch {
                        runCatching { labelStore.setLabels(book.coordinate, labels, labelOwner?.trim()?.lowercase() ?: "guest") }
                            .onSuccess { editingLabels = null }
                            .onFailure { labelError = it.message ?: "Could not save personal labels." }
                    }
                },
            )
        }
        state.bookDetails?.let { details ->
            BookDetailsSheet(
                details = details,
                onDismiss = viewModel::dismissBookDetails,
                onShowRatings = { viewModel.showRatings(details.book) },
                onRead = { viewModel.openBook(details.book) },
                recommendations = state.recommendationPage?.takeIf { it.seed.id == details.book.id },
                isOnline = state.isOnline,
                savedCoordinates = state.savedCoordinates,
                onRetryRecommendations = viewModel::retryRecommendations,
                onOpenRecommendation = { book ->
                    if (!book.canOpen) viewModel.showBookDetails(book) else viewModel.openBook(book)
                },
                onRecommendationActions = viewModel::showBookActions,
            )
        }
        state.ratingsPage?.let { page ->
            RatingsSheet(
                page = page,
                activePubkey = state.signerSession?.pubkey,
                onDismiss = viewModel::dismissRatings,
                onAddReview = viewModel::showRatingComposer,
            )
        }
        state.ratingComposer?.takeUnless { state.inlineRatingComposer }?.let { composer ->
            RatingComposerSheet(
                composer = composer,
                onDismiss = viewModel::dismissRatingComposer,
                onStarsChanged = viewModel::updateRatingStars,
                onOpinionChanged = viewModel::updateRatingOpinion,
                onSubmit = viewModel::submitRatingReview,
            )
        }
    }
    }
}

private fun Double.formatOneDecimal(): String = ((this * 10.0).roundToInt() / 10.0).toString()

private val ReaderTheme.label: String
    get() =
        when (this) {
            ReaderTheme.Paper -> "Paper"
            ReaderTheme.Sepia -> "Sepia"
            ReaderTheme.Night -> "Night"
        }

private fun eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.settingsLabel(): String = when (this) {
    eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.NotConfigured -> "Not configured"
    eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.SignedOut -> "Signed out"
    is eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.Ready -> "Ready to sync"
    is eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.Syncing -> "Syncing"
    is eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.Failed -> "Sync failed: $message"
}

private fun String.compactHex(): String =
    if (length <= 16) {
        this
    } else {
        "${take(8)}...${takeLast(8)}"
    }

private fun Float.formatOneDecimal(): String = ((this * 10f).roundToInt() / 10f).toString()
