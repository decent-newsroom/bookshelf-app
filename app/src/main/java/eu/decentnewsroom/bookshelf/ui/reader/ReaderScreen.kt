package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.onboarding.OnboardingTip
import eu.decentnewsroom.bookshelf.data.reader.*
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.ui.reading.*
import eu.decentnewsroom.bookshelf.domain.*
import eu.decentnewsroom.bookshelf.ui.*
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.books.LocalBookReadingPresentations
import eu.decentnewsroom.bookshelf.ui.onboarding.OnboardingTooltip
import eu.decentnewsroom.bookshelf.ui.theme.readerColors
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, FlowPreview::class)
@Composable
internal fun ReaderScreen(
    detail: BookDetail, isSaved: Boolean, preferences: ReaderPreferences, progress: ReadingProgress,
    selectedTab: BookshelfTab, onBack: () -> Unit, onTabSelected: (BookshelfTab) -> Unit,
    onToggleSaved: () -> Unit,
    onBookActions: () -> Unit,
    onFontSizeChanged: (Float) -> Unit, onLineHeightChanged: (Float) -> Unit, onThemeChanged: (ReaderTheme) -> Unit, onParagraphAlignmentChanged: (ParagraphAlignment) -> Unit,
    highlights: List<ReaderHighlight>, highlightDelivery: Map<String, String>, highlightComposer: HighlightComposerState?,
    onSaveHighlight: (BookChapter, String, Int, Int) -> Unit, onShowHighlightComposer: (ReaderHighlight) -> Unit,
    onDeleteHighlight: (ReaderHighlight) -> Unit, onUpdateHighlightComment: (String) -> Unit, onSubmitHighlight: () -> Unit, onDismissHighlightComposer: () -> Unit,
    seenTips: Set<OnboardingTip>, onTipSeen: (OnboardingTip) -> Unit,
    initialChapterIndex: Int? = null,
    onInitialPositioned: (BookDetail, Int, Int) -> Unit,
    readingState: ReadingState = ReadingState(),
    isSignedIn: Boolean = false,
    inlineReviewComposer: RatingComposerState? = null,
    inlineReviewStatus: String? = null,
    onTrackReading: (Int) -> Unit = {},
    onResetTracking: () -> Unit = {},
    onStopTracking: () -> Unit = {},
    onFinishBook: () -> Unit = {},
    onSyncReading: () -> Unit = {},
    onPrepareInlineReview: () -> Unit = {},
    onReviewStarsChanged: (Int) -> Unit = {},
    onReviewOpinionChanged: (String) -> Unit = {},
    onSubmitInlineReview: () -> Unit = {},
    onDiscardInlineReview: () -> Unit = {},
    onReaderObservation: (BookDetail, ReaderObservation, Boolean) -> Unit = { _, _, _ -> },
    onLoadChapterBatch: (Int) -> Unit = {},
    isLoadingChapterBatch: Boolean = false,
    canLoadChapterBatch: Boolean = true,
    onDownloadRemainingChapters: () -> Unit = {},
    isDownloadingRemainingChapters: Boolean = false,
    onRetryOutline: () -> Unit = {},
) {
    val tracked = readingState.tracked.firstOrNull { it.bookCoordinate == detail.summary.coordinate }
    val finished = readingState.finished.firstOrNull { it.bookCoordinate == detail.summary.coordinate }
    val presentation = LocalBookReadingPresentations.current[detail.summary.coordinate]
        ?: resolveBookReadingPresentation(progress, tracked, finished, detail.summary)
    val latestProgress by rememberUpdatedState(progress)
    val latestMarkedFinished by rememberUpdatedState(presentation.isMarkedFinished)
    val streamKnown = detail.summary.sectionStreamKnown && detail.summary.chapterCount > 0
    val showFinishCards = readerHasCompleteContent(detail.summary.sectionStreamKnown && detail.summary.chapterRefs.size == detail.summary.chapterCount, detail.summary.chapterCount, detail.chapters.size, detail.chapters.all { it.available }, detail.truncated)
    val latestReaderObservation by rememberUpdatedState(onReaderObservation)
    val latestPrepareReview by rememberUpdatedState(onPrepareInlineReview)
    val latestInlineReviewComposer by rememberUpdatedState(inlineReviewComposer)
    val navigation = remember(detail) { ReaderNavigation(detail) }
    val audioPlayback = rememberReaderAudioPlayback(detail.summary.coordinate)
    val startPosition = readerStartPosition(progress, initialChapterIndex)
    val savedEntryIndex = if (initialChapterIndex == null) navigation.listItemForEntry(progress.readerEntryKey) else null
    val initialEntryOffset = if (savedEntryIndex != null) progress.readerEntryScrollOffsetPx.coerceAtLeast(0) else startPosition.scrollOffsetPx
    val currentPublicationFingerprint = remember(detail.summary) { readingPublicationFingerprint(detail.summary) }
    val initialListItemIndex = navigation.initialListItem(progress, initialChapterIndex)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialListItemIndex,
        initialFirstVisibleItemScrollOffset = initialEntryOffset,
    )
    val resumePositionTracker = remember(detail.summary.coordinate, currentPublicationFingerprint, detail.chapters.size) {
        ReaderResumePositionTracker(detail.chapters.size, startPosition.chapterIndex to startPosition.scrollOffsetPx, navigation)
    }
    val completeContent = readerHasCompleteContent(
        detail.summary.sectionStreamKnown && detail.summary.chapterRefs.size == detail.summary.chapterCount,
        detail.summary.chapterCount,
        detail.chapters.size,
        detail.chapters.all { it.available },
        detail.truncated,
    )
    val savedEndpoint = initialChapterIndex == null && progress.reachedEnd && progress.completeContent &&
        progress.fullChapterCount == detail.summary.chapterCount && completeContent &&
        progress.publicationFingerprint == currentPublicationFingerprint
    var latestObservation by remember(detail.summary.coordinate, currentPublicationFingerprint) { mutableStateOf<ReaderObservation?>(null) }
    var explicitNavigationGeneration by remember(detail.summary.coordinate) { mutableStateOf(0) }
    var consumedNavigationGeneration by remember(detail.summary.coordinate, currentPublicationFingerprint) { mutableStateOf(0) }
    var initialPositionApplied by rememberSaveable(detail.summary.coordinate, initialChapterIndex) {
        mutableStateOf(initialChapterIndex == null)
    }
    LaunchedEffect(listState, initialChapterIndex) {
        if (!initialPositionApplied) {
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
            val position = resumePositionTracker.positionOnExit(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                ?: (startPosition.chapterIndex to startPosition.scrollOffsetPx)
            onInitialPositioned(
                detail,
                position.first,
                position.second,
            )
            initialPositionApplied = true
        }
    }
    val coroutineScope = rememberCoroutineScope(); val colors = preferences.theme.readerColors
    var showSettings by rememberSaveable { mutableStateOf(false) }; var showContents by rememberSaveable(detail.summary.coordinate) { mutableStateOf(false) }
    var showHighlights by rememberSaveable(detail.summary.coordinate) { mutableStateOf(false) }; var showNavigationMenus by rememberSaveable(detail.summary.coordinate) { mutableStateOf(false) }
    LaunchedEffect(showNavigationMenus, listState) {
        if (showNavigationMenus) listState.stopScroll(MutatePriority.PreventUserInput)
    }
    var showReaderMenusTip by rememberSaveable(detail.summary.coordinate) {
        mutableStateOf(OnboardingTip.ReaderMenus !in seenTips)
    }
    var pendingChapterLinkUrl by rememberSaveable(detail.summary.coordinate) { mutableStateOf<String?>(null) }
    val currentEntryKey = navigation.entryAt(listState.firstVisibleItemIndex)?.occurrenceKey ?: latestObservation?.readerEntryKey
    val activeContentsKeys = navigation.activeKeys(currentEntryKey)
    var expandedContentsKeys by remember(detail.summary.coordinate) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(showContents) {
        if (showContents) {
            expandedContentsKeys = expandedReaderContentsForActive(
                navigation.entries, expandedContentsKeys.toSet(), activeContentsKeys,
            ).toList()
        }
    }
    val uriHandler = LocalUriHandler.current
    var lastEntryKey by remember(detail.summary.coordinate, currentPublicationFingerprint) { mutableStateOf(progress.readerEntryKey) }
    var lastEntryOffset by remember(detail.summary.coordinate, currentPublicationFingerprint) { mutableIntStateOf(progress.readerEntryScrollOffsetPx) }
    LaunchedEffect(detail.summary.coordinate, currentPublicationFingerprint, detail.chapters.size, listState, initialPositionApplied) {
        if (initialPositionApplied) {
            var previous: ReaderObservation? = ReaderObservation(
                chapterIndex = startPosition.chapterIndex,
                scrollOffsetPx = startPosition.scrollOffsetPx,
                reachedEnd = savedEndpoint,
                readingActivity = false,
                readerEntryKey = if (initialChapterIndex == null) progress.readerEntryKey else null,
                readerEntryScrollOffsetPx = initialEntryOffset,
            )
            consumedNavigationGeneration = explicitNavigationGeneration
            var publishedPosition: ReaderObservation? = null
            snapshotFlow {
                val layout = listState.layoutInfo
                ReaderLayoutSnapshot(
                    listItemIndex = listState.firstVisibleItemIndex,
                    scrollOffsetPx = listState.firstVisibleItemScrollOffset,
                    canScrollForward = listState.canScrollForward,
                    hasVisibleItems = layout.visibleItemsInfo.isNotEmpty(),
                    viewportSizePx = layout.viewportEndOffset - layout.viewportStartOffset,
                    isScrollInProgress = listState.isScrollInProgress,
                    explicitNavigationGeneration = explicitNavigationGeneration,
                )
            }.distinctUntilChanged()
                .onEach { snapshot ->
                    if (snapshot.hasVisibleItems && snapshot.viewportSizePx > 0) {
                        val resume = resumePositionTracker.observe(snapshot.listItemIndex, snapshot.scrollOffsetPx)
                            ?: resumePositionTracker.positionOnExit(snapshot.listItemIndex, snapshot.scrollOffsetPx)
                            ?: (startPosition.chapterIndex to startPosition.scrollOffsetPx)
                        val reachedEnd = readerIsAtVerifiedEnd(
                            completeContent = completeContent,
                            canScrollForward = snapshot.canScrollForward,
                            hasVisibleItems = snapshot.hasVisibleItems,
                            viewportSizePx = snapshot.viewportSizePx,
                        )
                        val chapterIndex = resume.first
                        navigation.entryAt(snapshot.listItemIndex)?.let {
                            lastEntryKey = it.occurrenceKey
                            lastEntryOffset = snapshot.scrollOffsetPx.coerceAtLeast(0)
                        }
                        val prior = previous
                        val explicitNavigation = snapshot.explicitNavigationGeneration != consumedNavigationGeneration
                        val observation = ReaderObservation(
                            chapterIndex = chapterIndex,
                            scrollOffsetPx = resume.second,
                            reachedEnd = reachedEnd,
                            readingActivity = (prior?.let {
                                readerObservationHasActivity(
                                    previous = it,
                                    chapterIndex = chapterIndex,
                                    scrollOffsetPx = resume.second,
                                    reachedEnd = reachedEnd,
                                    isScrollInProgress = snapshot.isScrollInProgress,
                                    explicitNavigation = explicitNavigation,
                                )
                            } ?: false) || ((prior?.readerEntryKey != lastEntryKey || prior?.readerEntryScrollOffsetPx != lastEntryOffset) && (explicitNavigation || snapshot.isScrollInProgress)),
                            trackingChapterIndex = navigation.trackingChapterAt(snapshot.listItemIndex, reachedEnd).takeIf { streamKnown },
                            readerEntryKey = lastEntryKey,
                            readerEntryScrollOffsetPx = lastEntryOffset,
                        )
                        previous = observation
                        // Keep navigation intent until the positioned location changes;
                        // snapshotFlow can see the intent before scrollToItem has applied it.
                        if (!explicitNavigation || prior?.chapterIndex != chapterIndex || prior.scrollOffsetPx != resume.second || prior.readerEntryKey != lastEntryKey) {
                            consumedNavigationGeneration = snapshot.explicitNavigationGeneration
                        }
                        latestObservation = observation
                        val activityNeedsPublication = observation.readingActivity &&
                            (latestProgress.readingCycleStartedAtMillis == 0L || latestMarkedFinished)
                        if (readerShouldPublishPosition(publishedPosition, observation, activityNeedsPublication)) {
                            publishedPosition = observation
                            latestReaderObservation(detail, observation, false)
                        }
                    }
                }
                .debounce(500.milliseconds)
                .collect { snapshot ->
                    if (snapshot.hasVisibleItems && snapshot.viewportSizePx > 0) {
                        latestObservation?.let { latestReaderObservation(detail, it, true) }
                        consumedNavigationGeneration = snapshot.explicitNavigationGeneration
                    }
                }
        }
    }
    LaunchedEffect(detail.summary.coordinate, isSignedIn, showFinishCards, listState) {
        if (isSignedIn && showFinishCards && inlineReviewComposer == null) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == "reader-review" } }.first { it }
            if (latestInlineReviewComposer == null) latestPrepareReview()
        }
    }
    DisposableEffect(detail.summary.coordinate, currentPublicationFingerprint, detail.chapters.size, listState) {
        onDispose {
            if (initialPositionApplied && listState.layoutInfo.totalItemsCount > 0) {
                resumePositionTracker.positionOnExit(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                    ?.let { (chapterIndex, offset) ->
                        val layout = listState.layoutInfo
                        val reachedEnd = readerIsAtVerifiedEnd(
                            completeContent = completeContent,
                            canScrollForward = listState.canScrollForward,
                            hasVisibleItems = layout.visibleItemsInfo.isNotEmpty(),
                            viewportSizePx = layout.viewportEndOffset - layout.viewportStartOffset,
                        )
                        val prior = latestObservation
                        latestReaderObservation(
                            detail,
                            ReaderObservation(
                                chapterIndex = chapterIndex,
                                scrollOffsetPx = offset,
                                reachedEnd = reachedEnd,
                                readingActivity = readerObservationHasActivity(
                                    previous = prior ?: ReaderObservation(startPosition.chapterIndex, startPosition.scrollOffsetPx, savedEndpoint, false),
                                    chapterIndex = chapterIndex,
                                    scrollOffsetPx = offset,
                                    reachedEnd = reachedEnd,
                                    isScrollInProgress = listState.isScrollInProgress,
                                    explicitNavigation = explicitNavigationGeneration != consumedNavigationGeneration,
                                ),
                                trackingChapterIndex = navigation.trackingChapterAt(listState.firstVisibleItemIndex, reachedEnd).takeIf { streamKnown },
                                readerEntryKey = navigation.entryAt(listState.firstVisibleItemIndex)?.occurrenceKey ?: lastEntryKey,
                                readerEntryScrollOffsetPx = if (navigation.entryAt(listState.firstVisibleItemIndex) != null) listState.firstVisibleItemScrollOffset else lastEntryOffset,
                            ),
                            true,
                        )
                    }
            }
        }
    }
    // Consume this one-time impression when it is presented, not only after the
    // timeout. Leaving the reader early must not make the same tip recur.
    LaunchedEffect(showReaderMenusTip) {
        if (showReaderMenusTip) onTipSeen(OnboardingTip.ReaderMenus)
    }
    val trackCurrentPosition: () -> Unit = {
        latestObservation?.trackingChapterIndex?.takeIf { streamKnown }?.let(onTrackReading)
    }
    val progressControls: @Composable () -> Unit = {
        navigation.entryAt(listState.firstVisibleItemIndex)?.takeIf { it.isDivision }?.let {
            Text("${it.title} · last chapter position retained below", color = colors.muted, style = MaterialTheme.typography.bodySmall)
        }
        ReaderProgressControls(
            progress = progress,
            presentation = presentation,
            book = detail.summary,
            tracked = tracked,
            streamKnown = streamKnown,
            canTrackCurrentPosition = latestObservation?.trackingChapterIndex != null,
            readingState = readingState,
            isSignedIn = isSignedIn,
            colors = colors,
            onTrack = trackCurrentPosition,
            onReset = onResetTracking,
            onStop = onStopTracking,
            onSync = onSyncReading,
        )
    }
    if (showSettings) ModalBottomSheet(onDismissRequest = { showSettings = false }) {
        ReaderSettingsSheet(preferences, onFontSizeChanged, onLineHeightChanged, onThemeChanged, onParagraphAlignmentChanged, onDismiss = { showSettings = false })
    }
    if (showHighlights) BookHighlightsSheet(
        highlights,
        highlightDelivery,
        { showHighlights = false },
        { highlight ->
            showHighlights = false
            val chapterIndex = detail.chapters.indexOfFirst {
                it.reference.coordinate == highlight.chapterCoordinate
            }
            if (chapterIndex >= 0) {
                explicitNavigationGeneration += 1
                coroutineScope.launch {
                    listState.scrollToItem(navigation.listItemForChapter(chapterIndex))
                }
            }
        },
        { highlight -> showHighlights = false; onShowHighlightComposer(highlight) },
        onDeleteHighlight,
    )
    highlightComposer?.let { composer -> HighlightComposerSheet(composer, onDismissHighlightComposer, onUpdateHighlightComment, onSubmitHighlight) }
    if (showContents) ModalBottomSheet(onDismissRequest = { showContents = false }) {
        ReaderOutlineContentsSheet(navigation.entries, activeContentsKeys, expandedContentsKeys.toSet(), detail.summary.sectionStreamKnown, colors, onDismiss = { showContents = false }, onToggleDivision = { key ->
            expandedContentsKeys = if (key in expandedContentsKeys) expandedContentsKeys - key else expandedContentsKeys + key
        }) { entryKey ->
            showContents = false
            showNavigationMenus = false
            explicitNavigationGeneration += 1
            navigation.entries.firstOrNull { it.occurrenceKey == entryKey }?.chapterIndex?.let { index ->
                if (detail.chapters.getOrNull(index)?.isDeferred == true && canLoadChapterBatch && !isLoadingChapterBatch && !isDownloadingRemainingChapters) {
                    onLoadChapterBatch(index)
                }
            }
            coroutineScope.launch {
                navigation.listItemForEntry(entryKey)?.let { listState.scrollToItem(it) }
            }
        }
    }
    pendingChapterLinkUrl?.let { url -> ChapterLinkPolicy.parse(url)?.let { link -> AlertDialog(onDismissRequest = { pendingChapterLinkUrl = null }, title = { Text("Open external link?") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("This chapter links outside Bookshelf."); Text(link.host, fontWeight = FontWeight.SemiBold) } }, confirmButton = { SecondaryButton({ pendingChapterLinkUrl = null; runCatching { uriHandler.openUri(link.url) } }) { Text("Open") } }, dismissButton = { SecondaryButton({ pendingChapterLinkUrl = null }) { Text("Cancel") } }) } ?: run { pendingChapterLinkUrl = null } }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        var bottomNavigationHeightPx by remember { mutableIntStateOf(0) }
        val bottomNavigationHeight = with(LocalDensity.current) { bottomNavigationHeightPx.toDp() }
        val menuMaxHeight = minOf(maxHeight * 0.75f, (maxHeight - bottomNavigationHeight).coerceAtLeast(0.dp))
        OnboardingTooltip(showReaderMenusTip, "Tap anywhere while reading to show menus for navigation and reader settings.", { showReaderMenusTip = false }) {
            val readerInput = if (showNavigationMenus) {
                Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {}
            } else {
                Modifier.pointerInput(detail.summary.coordinate) {
                    detectTapGestures { showNavigationMenus = true }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().then(readerInput),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
                userScrollEnabled = !showNavigationMenus,
            ) {
                item(key = "reader-header") {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        ReaderHeader(
                            detail = detail,
                            isSaved = isSaved,
                            colors = colors,
                            onBack = onBack,
                            onToggleSaved = onToggleSaved,
                            onBookActions = onBookActions,
                            onShowContents = { showContents = true },
                            onShowSettings = { showSettings = true },
                            onShowHighlights = { showHighlights = true },
                            showBookListTip = !showReaderMenusTip && OnboardingTip.ReaderMenus in seenTips && OnboardingTip.BookListMembership !in seenTips,
                            onBookListTipDismissed = { onTipSeen(OnboardingTip.BookListMembership) },
                            progressControls = progressControls,
                        )
                        if (!detail.summary.sectionStreamKnown) {
                            Text("Some parts could not be resolved. The complete chapter count and reading progress are unavailable.", color = colors.muted)
                            if (!canLoadChapterBatch) Text("Connect to the internet to retry loading the contents.", color = colors.muted)
                            SecondaryButton(
                                onClick = onRetryOutline,
                                enabled = canLoadChapterBatch && !isLoadingChapterBatch && !isDownloadingRemainingChapters,
                            ) { Text(if (isLoadingChapterBatch) "Loading contents…" else "Retry loading contents") }
                        }
                        if (detail.truncated) Text("This reader loaded only part of the publication. Some sections may be unavailable.", color = colors.muted)
                        val failedSections = detail.chapters.count { !it.available && !it.isDeferred }
                        if (failedSections > 0) Text("$failedSections sections are unavailable. Their positions remain in the reading order.", color = colors.muted)
                        if (detail.chapters.any { it.isDeferred }) Text("Additional sections load as you select them.", color = colors.muted)
                        if (isSaved && detail.chapters.any { it.isDeferred }) {
                            if (!canLoadChapterBatch) Text("Connect to the internet to download the remaining sections for offline reading.", color = colors.muted)
                            SecondaryButton(
                                onClick = onDownloadRemainingChapters,
                                enabled = canLoadChapterBatch && !isLoadingChapterBatch && !isDownloadingRemainingChapters,
                            ) { Text(if (isDownloadingRemainingChapters) "Downloading sections…" else "Download remaining sections") }
                        }
                    }
                }
                items(navigation.entries, key = { it.occurrenceKey }) { entry ->
                    val chapter = entry.chapterIndex?.let { detail.chapters.getOrNull(it) }
                    if (entry.isDivision) ReaderDivision(entry, preferences, colors)
                    else if (chapter == null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.titleLarge, color = colors.text)
                        Text(entry.diagnostic ?: "This section was not loaded on this device.", color = colors.muted)
                    }
                    else if (chapter.available) ChapterSection(
                        chapter, preferences, colors,
                        { url -> ChapterLinkPolicy.parse(url)?.let { pendingChapterLinkUrl = it.url } },
                        highlights, onSaveHighlight, audioPlayback,
                        Modifier.padding(top = if (entry.chapterIndex == 0) 0.dp else 24.dp),
                    )
                    else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(chapter.title, style = MaterialTheme.typography.titleLarge, color = colors.text)
                        Text(
                            when {
                                !canLoadChapterBatch -> "Connect to the internet to load this section."
                                chapter.isDeferred -> "This section has not been loaded yet."
                                else -> "This section is unavailable. Try loading it again."
                            },
                            color = colors.muted,
                        )
                        entry.chapterIndex.let { chapterIndex ->
                            SecondaryButton(
                                onClick = { onLoadChapterBatch(chapterIndex) },
                                enabled = canLoadChapterBatch && !isLoadingChapterBatch && !isDownloadingRemainingChapters,
                            ) { Text(if (isLoadingChapterBatch || isDownloadingRemainingChapters) "Loading sections…" else if (chapter.isDeferred) "Load section" else "Retry section") }
                        }
                    }
                }
                if (showFinishCards) {
                    item(key = "reader-finish") { FinishBookCard(finished, readingState.preferences.finishedDeviceOnly,
                        tracked != null || (finished != null && !presentation.isMarkedFinished), onFinishBook) }
                    if (isSignedIn) item(key = "reader-review") {
                        InlineReviewCard(inlineReviewComposer?.takeIf { it.book.coordinate == detail.summary.coordinate }, inlineReviewStatus, onPrepareInlineReview, onReviewStarsChanged, onReviewOpinionChanged, onSubmitInlineReview, onDiscardInlineReview)
                    }
                }
            }
        }
        if (showNavigationMenus) {
            Box(
                Modifier.matchParentSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Button,
                        onClick = { showNavigationMenus = false },
                    )
                    // A swipe on the dimmed page must cancel the dismiss tap.
                    .draggable(rememberDraggableState {}, Orientation.Vertical)
                    .semantics { contentDescription = "Dismiss reader menu" },
            )
            ReaderControlsMenu(
                isSaved = isSaved,
                colors = colors,
                onBack = onBack,
                onToggleSaved = onToggleSaved,
                onBookActions = onBookActions,
                onShowContents = { showContents = true },
                onShowSettings = { showSettings = true },
                onShowHighlights = { showHighlights = true },
                progressControls = progressControls,
                modifier = Modifier.align(Alignment.TopCenter).heightIn(max = menuMaxHeight),
            )
            ReaderBottomNavigationMenu(
                selectedTab, colors, onTabSelected,
                Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomNavigationHeightPx = it.height },
            )
        }
    }
}
