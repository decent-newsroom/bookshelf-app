package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.onboarding.OnboardingTip
import eu.decentnewsroom.bookshelf.data.reader.*
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.ui.reading.*
import eu.decentnewsroom.bookshelf.domain.*
import eu.decentnewsroom.bookshelf.narration.*
import eu.decentnewsroom.bookshelf.ui.*
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.narration.ListenSheet
import eu.decentnewsroom.bookshelf.ui.narration.NARRATION_UI_ENABLED
import eu.decentnewsroom.bookshelf.ui.theme.readerColors
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
internal fun ReaderScreen(
    media: ReaderMedia,
    narration: NarrationControls,
    narrationSources: NarrationChapterSources,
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
    val tracked = remember(readingState.tracked, detail.summary.coordinate) {
        readingState.tracked.firstOrNull { it.bookCoordinate == detail.summary.coordinate }
    }
    val finished = remember(readingState.finished, detail.summary.coordinate) {
        readingState.finished.firstOrNull { it.bookCoordinate == detail.summary.coordinate }
    }
    val currentPublicationFingerprint = remember(detail.summary) { readingPublicationFingerprint(detail.summary) }
    val presentation = remember(progress, tracked, finished, detail.summary) {
        resolveBookReadingPresentation(progress, tracked, finished, detail.summary, currentPublicationFingerprint)
    }
    val latestProgress by rememberUpdatedState(progress)
    val latestMarkedFinished by rememberUpdatedState(presentation.isMarkedFinished)
    val streamKnown = detail.summary.sectionStreamKnown && detail.summary.chapterCount > 0
    val latestDetail by rememberUpdatedState(detail)
    val latestReaderObservation by rememberUpdatedState(onReaderObservation)
    val latestPrepareReview by rememberUpdatedState(onPrepareInlineReview)
    val latestInlineReviewComposer by rememberUpdatedState(inlineReviewComposer)
    val navigation = remember(detail) { ReaderNavigation(detail) }
    val audioPlayback = rememberReaderAudioPlayback(detail.summary.coordinate, media)
    // The system notification can resume narration while an inline clip is playing.
    LaunchedEffect(audioPlayback, narration) {
        narration.state.collect {
            if (it.playWhenReady && audioPlayback.state?.wantsPlayback == true) audioPlayback.pause()
        }
    }
    val startPosition = readerStartPosition(progress, initialChapterIndex)
    val savedEntryIndex = if (initialChapterIndex == null) navigation.listItemForEntry(progress.readerEntryKey) else null
    val initialEntryOffset = if (savedEntryIndex != null) progress.readerEntryScrollOffsetPx.coerceAtLeast(0) else startPosition.scrollOffsetPx
    val initialListItemIndex = navigation.initialListItem(progress, initialChapterIndex)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialListItemIndex,
        initialFirstVisibleItemScrollOffset = initialEntryOffset,
    )
    val publication = ReaderPublicationId.Nostr(detail.summary.coordinate)
    val sync = rememberReaderNarration(publication, narration, progress.readerEntryKey.takeIf { initialChapterIndex == null })
    val layoutWidth by remember(listState) { derivedStateOf { listState.layoutInfo.viewportSize.width } }
    val chapterLayouts = remember(publication, preferences, LocalDensity.current, layoutWidth) {
        mutableStateMapOf<String, ReaderTextLayouts>()
    }
    val resumePositionTracker = remember(detail.summary.coordinate, currentPublicationFingerprint, detail.chapters.size) {
        ReaderResumePositionTracker(detail.chapters.size, startPosition.chapterIndex to startPosition.scrollOffsetPx, navigation)
    }
    val completeContent = remember(detail) {
        readerHasCompleteContent(
            detail.summary.sectionStreamKnown && detail.summary.chapterRefs.size == detail.summary.chapterCount,
            detail.summary.chapterCount,
            detail.chapters.size,
            detail.chapters.all { it.available },
            detail.truncated,
        )
    }
    val savedEndpoint = initialChapterIndex == null && progress.reachedEnd && progress.completeContent &&
        progress.fullChapterCount == detail.summary.chapterCount && completeContent &&
        progress.publicationFingerprint == currentPublicationFingerprint
    val initialObservation = remember(resumePositionTracker) {
        ReaderObservation(
            chapterIndex = startPosition.chapterIndex,
            scrollOffsetPx = startPosition.scrollOffsetPx,
            reachedEnd = savedEndpoint,
            readingActivity = false,
            readerEntryKey = if (initialChapterIndex == null) progress.readerEntryKey else null,
            readerEntryScrollOffsetPx = initialEntryOffset,
        )
    }
    var latestObservation by remember(resumePositionTracker) { mutableStateOf<ReaderObservation?>(null) }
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
    fun currentLayout(): ReaderLayoutSnapshot {
        val layout = listState.layoutInfo
        return ReaderLayoutSnapshot(
            listItemIndex = listState.firstVisibleItemIndex,
            scrollOffsetPx = listState.firstVisibleItemScrollOffset,
            canScrollForward = listState.canScrollForward,
            hasVisibleItems = layout.visibleItemsInfo.isNotEmpty(),
            viewportSizePx = layout.viewportEndOffset - layout.viewportStartOffset,
            isScrollInProgress = listState.isScrollInProgress,
            explicitNavigationGeneration = explicitNavigationGeneration,
        )
    }
    fun observe(snapshot: ReaderLayoutSnapshot) = resumePositionTracker.observation(
        layout = snapshot,
        previous = latestObservation,
        initial = initialObservation,
        completeContent = completeContent,
        streamKnown = streamKnown,
        explicitNavigation = snapshot.explicitNavigationGeneration != consumedNavigationGeneration,
    )

    // A batch can change completeness without changing the chapter count or edition.
    LaunchedEffect(resumePositionTracker, listState, initialPositionApplied, completeContent, streamKnown) {
        if (!initialPositionApplied) return@LaunchedEffect
        var publishedPosition: ReaderObservation? = null
        snapshotFlow { if (sync.suppressProgress) null else currentLayout() }
            .distinctUntilChanged()
            .onEach { snapshot ->
                if (sync.suppressProgress || snapshot == null || !snapshot.hasVisibleItems || snapshot.viewportSizePx <= 0) return@onEach
                val prior = latestObservation ?: initialObservation
                val observation = observe(snapshot) ?: return@onEach
                // Navigation intent may be visible before scrollToItem changes the layout.
                if (prior.chapterIndex != observation.chapterIndex || prior.scrollOffsetPx != observation.scrollOffsetPx ||
                    prior.readerEntryKey != observation.readerEntryKey
                ) consumedNavigationGeneration = snapshot.explicitNavigationGeneration
                latestObservation = observation
                val activityNeedsPublication = observation.readingActivity &&
                    (latestProgress.readingCycleStartedAtMillis == 0L || latestMarkedFinished)
                if (readerShouldPublishPosition(publishedPosition, observation, activityNeedsPublication)) {
                    publishedPosition = observation
                    latestReaderObservation(latestDetail, observation, false)
                }
            }
            .debounce(500.milliseconds)
            .collect { snapshot ->
                if (!sync.suppressProgress && snapshot != null && snapshot.hasVisibleItems && snapshot.viewportSizePx > 0) {
                    latestObservation?.let { latestReaderObservation(latestDetail, it, true) }
                    consumedNavigationGeneration = snapshot.explicitNavigationGeneration
                }
            }
    }
    LaunchedEffect(detail.summary.coordinate, isSignedIn, completeContent, listState) {
        if (isSignedIn && completeContent && inlineReviewComposer == null) {
            snapshotFlow {
                !sync.suppressProgress && listState.layoutInfo.visibleItemsInfo.any { it.key == "reader-review" }
            }.first { it }
            if (latestInlineReviewComposer == null) latestPrepareReview()
        }
    }
    val flushPosition by rememberUpdatedState<() -> Unit> {
        if (initialPositionApplied && !sync.suppressProgress) {
            observe(currentLayout())?.let { latestReaderObservation(detail, it, true) }
        }
    }
    val narrationRange = rememberNostrNarrationRange(
        sync, detail, navigation, listState, chapterLayouts, initialPositionApplied,
        canLoadChapterBatch, isLoadingChapterBatch || isDownloadingRemainingChapters, onLoadChapterBatch,
    ) { anchor, observation ->
        latestObservation = observation
        latestReaderObservation(latestDetail, observation, true)
        narration.bookmarks.saveReading(anchor)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, listState) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) flushPosition()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            flushPosition()
        }
    }
    // Consume this one-time impression when it is presented, not only after the
    // timeout. Leaving the reader early must not make the same tip recur.
    LaunchedEffect(showReaderMenusTip) {
        if (showReaderMenusTip) onTipSeen(OnboardingTip.ReaderMenus)
    }
    val trackCurrentPosition: () -> Unit = {
        latestObservation?.trackingChapterIndex?.takeIf { streamKnown && !sync.suppressProgress }?.let(onTrackReading)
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
            canTrackCurrentPosition = !sync.suppressProgress && latestObservation?.trackingChapterIndex != null,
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
                sync.browse()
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
            sync.browse()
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
    var showListen by rememberSaveable(detail.summary.coordinate) { mutableStateOf(false) }
    var listenOccurrence by rememberSaveable(detail.summary.coordinate) { mutableStateOf<String?>(null) }
    var listenOffset by rememberSaveable(detail.summary.coordinate) { mutableStateOf<Int?>(null) }
    if (NARRATION_UI_ENABLED && showListen) {
        val choices = remember(detail, listenOccurrence, listenOffset) {
            val source = narrationSources.nostr(detail)
            val current = navigation.listItemForEntry(listenOccurrence)?.let(navigation::chapterAt)
                ?: navigation.listenChapterAt(listState.firstVisibleItemIndex)
            val visible = listState.layoutInfo.visibleItemsInfo.mapNotNull { navigation.chapterAt(it.index) }
            (listOf(current) + visible).distinct().map { index ->
                val chapter = index?.let(detail.chapters::getOrNull)
                if (chapter?.available != true || chapter.id == null || chapter.renderedHtml.isNullOrBlank()) null
                else NarrationChapter(
                    publication = publication,
                    bookTitle = detail.summary.title,
                    chapterTitle = chapter.title,
                    occurrence = chapter.occurrenceKey,
                    revision = chapter.id,
                    language = detail.summary.languages.firstOrNull(),
                    html = chapter.renderedHtml,
                    summary = detail.summary,
                    source = source,
                    startOffset = if (chapter.occurrenceKey == listenOccurrence) listenOffset else {
                        val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == chapter.occurrenceKey }
                        row?.let { chapterLayouts[chapter.occurrenceKey]?.leadingOffset((-it.offset).coerceAtLeast(0)) }
                    },
                )
            }
        }
        ListenSheet(
            controls = narration,
            chapters = choices,
            onDismiss = {
                showListen = false
                listenOccurrence = null
                listenOffset = null
            },
            beforeStart = {
                showNavigationMenus = false
                audioPlayback.pause()
            },
        )
    }
    ReaderSurface(
        identity = publication,
        narration = narration,
        sync = sync,
        colors = colors,
        listState = listState,
        showNavigationMenus = showNavigationMenus,
        onShowNavigationMenus = { showNavigationMenus = it },
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        showMenusTip = showReaderMenusTip,
        onDismissMenusTip = { showReaderMenusTip = false },
        menu = {
            ReaderControlsMenu(
                isSaved = isSaved,
                bookTitle = detail.summary.title,
                colors = colors,
                onBack = onBack,
                onToggleSaved = onToggleSaved,
                onBookActions = onBookActions,
                onShowContents = { showContents = true },
                onShowSettings = { showSettings = true },
                onShowHighlights = { showHighlights = true },
                onListen = { showListen = true },
                progressControls = progressControls,
                modifier = it,
            )
        },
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
                    onListen = { showListen = true },
                    showBookListTip = !showReaderMenusTip && OnboardingTip.ReaderMenus in seenTips && OnboardingTip.BookListMembership !in seenTips,
                    onBookListTipDismissed = { onTipSeen(OnboardingTip.BookListMembership) },
                    progressControls = progressControls,
                )
                if (!detail.summary.sectionStreamKnown) {
                    if (!canLoadChapterBatch) Text("Connect to the internet to retry loading the contents.", color = colors.muted)
                    SecondaryButton(
                        onClick = onRetryOutline,
                        enabled = canLoadChapterBatch && !isLoadingChapterBatch && !isDownloadingRemainingChapters,
                    ) { Text(if (isLoadingChapterBatch) "Loading contents…" else "Retry loading contents") }
                }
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
            else if (chapter.available) {
                val key = entry.occurrenceKey
                val layouts = remember(chapterLayouts, key, chapter.id) { ReaderTextLayouts() }
                DisposableEffect(layouts) {
                    chapterLayouts[key] = layouts
                    onDispose { chapterLayouts.remove(key) }
                }
                ChapterSection(
                    chapter, preferences, colors,
                    { url -> ChapterLinkPolicy.parse(url)?.let { pendingChapterLinkUrl = it.url } },
                    highlights, onSaveHighlight, audioPlayback, media.imageLoader,
                    Modifier.padding(top = if (entry.chapterIndex == 0) 0.dp else 24.dp),
                    narrationRange = narrationRange?.takeIf { it.first == key }?.second,
                    narrationSample = sync.active?.takeIf { it.occurrence == key }?.context,
                    onListenFromHere = { offset ->
                        listenOccurrence = key
                        listenOffset = offset
                        showListen = true
                    },
                    onTextLayout = if (NARRATION_UI_ENABLED) layouts::record else null,
                )
            }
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
        if (completeContent) {
            item(key = "reader-finish") { FinishBookCard(finished, readingState.preferences.finishedDeviceOnly,
                tracked != null || (finished != null && !presentation.isMarkedFinished), onFinishBook) }
            if (isSignedIn) item(key = "reader-review") {
                InlineReviewCard(inlineReviewComposer?.takeIf { it.book.coordinate == detail.summary.coordinate }, inlineReviewStatus, onPrepareInlineReview, onReviewStarsChanged, onReviewOpinionChanged, onSubmitInlineReview, onDiscardInlineReview)
            }
        }
    }
}
