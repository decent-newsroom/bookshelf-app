package eu.decentnewsroom.bookshelf.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.decentnewsroom.bookshelf.data.epub.*
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.reader.ParagraphAlignment
import eu.decentnewsroom.bookshelf.data.reader.ReaderFont
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reader.ReaderTheme
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterBlock
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterPart
import eu.decentnewsroom.bookshelf.narration.*
import eu.decentnewsroom.bookshelf.ui.BookHighlightsSheet
import eu.decentnewsroom.bookshelf.ui.BookshelfTab
import eu.decentnewsroom.bookshelf.ui.ChapterLinkPolicy
import eu.decentnewsroom.bookshelf.ui.HighlightComposerSheet
import eu.decentnewsroom.bookshelf.ui.HighlightComposerState
import eu.decentnewsroom.bookshelf.ui.books.BookCoverContent
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.narration.ListenSheet
import eu.decentnewsroom.bookshelf.ui.narration.NARRATION_UI_ENABLED
import eu.decentnewsroom.bookshelf.ui.theme.readerColors
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

private data class EpubRow(val occurrence: EpubSpineOccurrence, val block: ReaderChapterBlock?, val first: Boolean) {
    val key = if (first) occurrence.key else "${occurrence.key}:${block?.key}"
}

private data class EpubVisiblePosition(val row: EpubRow, val offsetPx: Int, val atEnd: Boolean)

private const val EPUB_HEADER_KEY = "epub-reader-header"

internal fun epubBlockEndsParagraph(part: ReaderChapterPart): Boolean = when (part) {
    is ReaderChapterPart.Text -> part.anchorText.endsWith('\n')
    is ReaderChapterPart.Block -> part.parts.lastOrNull()?.let(::epubBlockEndsParagraph) ?: true
    else -> true
}

private data class EpubTextLayout(val offset: Int, val result: TextLayoutResult, val topPx: Int) {
    val end get() = offset + result.layoutInput.text.length
    val bottomPx get() = topPx + result.size.height

    fun lineTop(position: Int): Int {
        val line = result.getLineForOffset((position - offset).coerceIn(0, end - offset))
        return (topPx + result.getLineTop(line).toInt()).coerceAtLeast(0)
    }
}

@Composable
internal fun LocalEpubReader(
    bookId: ReaderPublicationId.LocalEpub,
    narration: NarrationControls,
    narrationSources: NarrationChapterSources,
    repository: EpubRepository,
    cache: EpubDerivativeCache,
    store: EpubReadingStore,
    preferences: ReaderPreferences,
    selectedTab: BookshelfTab,
    onBack: () -> Unit,
    onTabSelected: (BookshelfTab) -> Unit,
    onFontSize: (Float) -> Unit,
    onLineHeight: (Float) -> Unit,
    onTheme: (ReaderTheme) -> Unit,
    onAlignment: (ParagraphAlignment) -> Unit,
    onFont: (ReaderFont) -> Unit,
    highlightDelivery: Map<String, String>,
    highlightComposer: HighlightComposerState?,
    epubRevision: Long,
    onMessage: (String) -> Unit,
    onShowHighlightComposer: (ReaderHighlight) -> Unit,
    onDeleteHighlight: (ReaderHighlight) -> Unit,
    onUpdateHighlightComment: (String) -> Unit,
    onSubmitHighlight: () -> Unit,
    onDismissHighlightComposer: () -> Unit,
    initialReference: EpubReference? = null,
) {
    var opened by remember(bookId, initialReference) { mutableStateOf<EpubReaderSession?>(null) }
    var failure by remember(bookId) { mutableStateOf<String?>(null) }
    var attempt by remember(bookId) { mutableIntStateOf(0) }
    LaunchedEffect(bookId, initialReference, attempt) {
        try {
            opened = EpubReaderSession.open(bookId, repository, cache, store, initialReference, epubRevision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error.message ?: "This EPUB could not be opened."
        }
    }
    val session = opened
    if (session != null) {
        EpubReaderContent(
            session, narration, narrationSources, preferences, selectedTab, onBack, onTabSelected,
            onFontSize, onLineHeight, onTheme, onAlignment, onFont,
            highlightDelivery, epubRevision, onMessage, onShowHighlightComposer, onDeleteHighlight,
        )
        highlightComposer?.let { composer ->
            val source = composer.highlight.epubSource
            if (source != null && source.bookId == session.book.id && source.generation == session.generation) {
                HighlightComposerSheet(composer, onDismissHighlightComposer, onUpdateHighlightComment, onSubmitHighlight)
            }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BackCloseButton(onClick = onBack)
            if (failure == null) {
                CircularProgressIndicator()
                Text("Opening EPUB…")
            } else {
                Text(checkNotNull(failure))
                SecondaryButton(onClick = { failure = null; attempt++ }) { Text("Retry") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
private fun EpubReaderContent(
    opened: EpubReaderSession,
    narration: NarrationControls,
    narrationSources: NarrationChapterSources,
    preferences: ReaderPreferences,
    selectedTab: BookshelfTab,
    onBack: () -> Unit,
    onTabSelected: (BookshelfTab) -> Unit,
    onFontSize: (Float) -> Unit,
    onLineHeight: (Float) -> Unit,
    onTheme: (ReaderTheme) -> Unit,
    onAlignment: (ParagraphAlignment) -> Unit,
    onFont: (ReaderFont) -> Unit,
    highlightDelivery: Map<String, String>,
    epubRevision: Long,
    onMessage: (String) -> Unit,
    onShowHighlightComposer: (ReaderHighlight) -> Unit,
    onDeleteHighlight: (ReaderHighlight) -> Unit,
) {
    val source = opened.source
    val bookId = opened.book.id
    val index = source.packageIndex
    val publication = ReaderPublicationId.LocalEpub(bookId)
    val sync = rememberReaderNarration(publication, narration)
    val target = sync.target
    val narratedOccurrence = remember(index, target?.occurrence) {
        target?.occurrence?.let(index::narratedOccurrence)
    }
    val window = opened.window
    val spine = window.spine
    val spineIndexes = window.spineIndexes
    val sections = window.sections
    val outline = remember(index) {
        index.contents.map { entry ->
            ReaderOutlineEntry(entry.key, entry.parentKey, entry.depth, entry.title, entry.target == null)
        }
    }
    val outlineByKey = remember(outline) { outline.associateBy { it.occurrenceKey } }
    val contentsTargets = remember(index) { index.contents.associate { it.key to it.target } }
    val contentsByOccurrence = opened.contentsByOccurrence
    var jump by remember(opened) { mutableStateOf(opened.initialJump()) }
    var positioned by remember(opened) { mutableStateOf(false) }
    var auxiliary by remember(opened) { mutableStateOf<EpubSpineOccurrence?>(null) }
    val highlights = opened.highlights
    var notice by remember(opened) { mutableStateOf<String?>(null) }
    LaunchedEffect(opened, epubRevision) {
        if (epubRevision == opened.initialHighlightRevision) return@LaunchedEffect
        try {
            opened.refreshHighlights()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            notice = failure.message ?: "Could not reload highlights."
        }
    }
    var menus by rememberSaveable(bookId) { mutableStateOf(false) }
    var showSettings by rememberSaveable(bookId) { mutableStateOf(false) }
    var showContents by rememberSaveable(bookId) { mutableStateOf(false) }
    var showHighlights by rememberSaveable(bookId) { mutableStateOf(false) }
    var showListen by rememberSaveable(bookId) { mutableStateOf(false) }
    var listenOccurrence by rememberSaveable(bookId) { mutableStateOf<String?>(null) }
    var listenOffset by rememberSaveable(bookId) { mutableStateOf<Int?>(null) }
    var expanded by rememberSaveable(bookId) { mutableStateOf(emptyList<String>()) }
    var externalUrl by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val colors = preferences.theme.readerColors
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val typographySignature = "${density.density}:${density.fontScale}:${preferences.fontFamily}:${preferences.fontSizeSp}:${preferences.lineHeightMultiplier}:${preferences.paragraphAlignment}"
    val latestTypography by rememberUpdatedState(typographySignature)
    val layoutWidth by remember(listState) { derivedStateOf { listState.layoutInfo.viewportSize.width } }
    val layoutSignature = "epub-paragraph-blocks-3:$layoutWidth:$typographySignature"
    var laidOutSignature by remember(opened) { mutableStateOf<String?>(null) }
    val rows by remember(opened) {
        derivedStateOf {
            val stream = auxiliary?.let(::listOf) ?: spine
            buildList {
                for (occurrence in stream) {
                    val blocks = (sections[occurrence.key] as? EpubSection.Ready)?.document?.blocks.orEmpty()
                    if (blocks.isEmpty()) add(EpubRow(occurrence, null, true))
                    else blocks.forEachIndexed { i, block -> add(EpubRow(occurrence, block, i == 0)) }
                }
            }
        }
    }
    val rowByKey = remember(rows) { rows.associateBy { it.key } }
    val visible = remember(listState, rowByKey) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == listState.firstVisibleItemIndex }
                ?: return@derivedStateOf null
            val row = (item.key as? String)?.let(rowByKey::get)
            if (row == null || item.size <= 0 || layout.viewportSize.height <= 0) null
            else EpubVisiblePosition(row, listState.firstVisibleItemScrollOffset, !listState.canScrollForward)
        }
    }
    val textLayouts = remember(opened, layoutSignature) { mutableStateMapOf<String, SnapshotStateMap<Int, EpubTextLayout>>() }
    val latestTextLayouts by rememberUpdatedState(textLayouts)
    val activeOccurrence by remember(visible) {
        derivedStateOf {
            when {
                !positioned -> jump.target.occurrence
                // The header has no text row. Keep its Listen target loaded even after scrolling back from a link.
                auxiliary == null && listState.firstVisibleItemIndex == 0 -> spine.first()
                else -> visible.value?.row?.occurrence ?: jump.target.occurrence
            }
        }
    }

    LaunchedEffect(jump, retry) {
        if (positioned) return@LaunchedEffect
        var occurrence = jump.target.occurrence
        auxiliary = occurrence.takeUnless { it.linear }
        var state = window.load(occurrence)
        if (retry == 0 && opened.initialTarget == null && jump.position == null && state is EpubSection.Unavailable) {
            for (candidate in spine.drop(1)) {
                val next = window.load(candidate)
                if (next is EpubSection.Ready) {
                    occurrence = candidate
                    state = next
                    break
                }
            }
        }
        val document = (state as? EpubSection.Ready)?.document
        val fragment = jump.target.fragment
        val destination = fragment?.let { document?.anchors?.get(it) }
        if (fragment != null && destination == null) notice = "That location is missing. Showing the start of the section."
        val savedAnchor = jump.anchor
        val offset = destination?.textOffset ?: if (document != null && savedAnchor != null) {
            withContext(Dispatchers.Default) { savedAnchor.resolve(document) }
        } else 0
        val targetBlock = document?.let {
            epubBlockForPosition(it, offset, destination?.blockKey, savedAnchor?.blockKey)
        }
        val rowIndex = rows.indexOfFirst { it.occurrence.key == occurrence.key && it.block?.key == targetBlock?.key }
        if (rowIndex >= 0) {
            val row = rows[rowIndex]
            val listIndex = rowIndex + if (auxiliary == null) 1 else 0
            val showHeader = retry == 0 && opened.initialTarget == null && jump.position == null && occurrence == spine.first()
            val width = snapshotFlow { listState.layoutInfo.viewportSize.width }.first { it > 0 }
            val signature = "epub-paragraph-blocks-3:$width:$latestTypography"
            val sameLayout = jump.position?.layout == signature && targetBlock?.key == jump.anchor?.blockKey &&
                jump.position?.normalizationVersion == EPUB_NORMALIZATION_VERSION && offset == jump.anchor?.textOffset
            val scrollOffset = if (sameLayout) jump.position?.scrollOffsetPx?.coerceAtLeast(0) ?: 0 else 0
            listState.scrollToItem(if (showHeader) 0 else listIndex, scrollOffset)
            val targetKey = if (showHeader) EPUB_HEADER_KEY else row.key
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == targetKey } }.first { it }
            laidOutSignature = signature
            if (!sameLayout && targetBlock != null && offset > targetBlock.start) {
                val textLayout = withTimeoutOrNull(300) {
                    snapshotFlow {
                        latestTextLayouts[row.key]?.values
                            ?.filter { offset in it.offset..it.end }
                            ?.maxByOrNull { it.offset }
                    }.first { it != null }
                }
                textLayout?.let { listState.scrollToItem(listIndex, it.lineTop(offset)) }
            }
        }
        positioned = true
    }

    LaunchedEffect(layoutSignature) {
        if (sync.target != null) return@LaunchedEffect
        val checkpoint = opened.lastPosition
        if (positioned && auxiliary == null && laidOutSignature != layoutSignature && checkpoint != null) {
            val occurrence = spineIndexes[checkpoint.anchor.occurrenceKey]?.let(spine::get)
            if (occurrence != null) {
                positioned = false
                jump = EpubJump(EpubTarget(occurrence), checkpoint)
                retry++
            }
        }
    }

    fun anchorAt(location: EpubVisiblePosition, document: ReaderChapterDocument): EpubTextAnchor? {
        val block = location.row.block ?: return null
        val layouts = textLayouts[location.row.key]?.values.orEmpty()
        val textLayout = layouts.asSequence()
            .filter { location.offsetPx in it.topPx until it.bottomPx }
            .minByOrNull { it.offset }
            ?: layouts.asSequence().filter { it.topPx <= location.offsetPx }.maxByOrNull { it.topPx }
        val textOffset = textLayout?.let { text ->
            val line = text.result.getLineForVerticalPosition((location.offsetPx - text.topPx).toFloat())
            text.offset + text.result.getLineStart(line)
        } ?: block.start
        return EpubTextAnchor.capture(location.row.occurrence.key, document, block.key, textOffset, document.fragmentAt(textOffset))
    }

    fun positionAt(anchor: EpubTextAnchor, document: ReaderChapterDocument, top: Int, reachedEnd: Boolean): EpubPosition {
        val ordinal = spineIndexes.getValue(anchor.occurrenceKey)
        val fraction = anchor.textOffset.toFloat() / document.displayedText.length.coerceAtLeast(1)
        val ratio = if (reachedEnd) 1f else ((ordinal + fraction) / spine.size).coerceIn(0f, 0.99f)
        return EpubPosition(anchor, layoutSignature, top, ratio, updatedAtMillis = 0,
            normalizationVersion = EPUB_NORMALIZATION_VERSION, verifiedOrdinals = window.verifiedOrdinals)
    }

    LaunchedEffect(opened, positioned, visible, layoutSignature, laidOutSignature) {
        if (!positioned || auxiliary != null || laidOutSignature != layoutSignature) return@LaunchedEffect
        snapshotFlow {
            if (!positioned || sync.suppressProgress) return@snapshotFlow null
            val location = visible.value ?: return@snapshotFlow null
            val occurrence = location.row.occurrence
            if (occurrence.key !in spineIndexes) return@snapshotFlow null
            val document = (sections[occurrence.key] as? EpubSection.Ready)?.document ?: return@snapshotFlow null
            val anchor = anchorAt(location, document) ?: return@snapshotFlow null
            val lastItem = (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key as? String)?.let(rowByKey::get)
            val reachedEnd = location.atEnd && lastItem?.occurrence == spine.last() &&
                lastItem.block != null && lastItem.block.key == (sections[spine.last().key] as? EpubSection.Ready)?.document?.blocks?.lastOrNull()?.key &&
                window.verifiedOrdinals.size == spine.size
            positionAt(anchor, document, location.offsetPx, reachedEnd)
        }.onEach { position ->
            if (positioned && !sync.suppressProgress && position != null) opened.record(position)
        }.debounce(500.milliseconds).collect { observation ->
            if (observation != null) opened.flush()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(opened, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) opened.flush()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            opened.flush()
        }
    }

    fun navigate(target: EpubTarget, returnTo: EpubJump? = null, anchor: EpubTextAnchor? = null) {
        sync.browse()
        menus = false
        notice = null
        positioned = false
        jump = opened.navigate(target, returnTo, anchor)
        retry++
    }

    fun returnFromNote() {
        sync.browse()
        menus = false
        notice = null
        positioned = false
        jump = opened.returnFromNote()
        retry++
    }

    BackHandler(opened.canReturn || auxiliary != null || menus) {
        if (menus) menus = false else returnFromNote()
    }

    fun currentPassage(occurrence: EpubSpineOccurrence): EpubJump {
        val document = (sections[occurrence.key] as? EpubSection.Ready)?.document
        val anchor = visible.value?.takeIf { it.row.occurrence == occurrence }
            ?.let { location -> document?.let { anchorAt(location, it) } }
        val prior = opened.lastPosition?.takeIf { it.anchor.occurrenceKey == occurrence.key && it.anchor == anchor }
        return EpubJump(EpubTarget(occurrence), prior, anchor)
    }

    // Keep a distant listening target loaded while the viewport still shows the old section.
    // Expanding a neighboring section can change every subsequent lazy row index.
    val focus = if (target == null) activeOccurrence else narratedOccurrence
    LaunchedEffect(focus, target?.occurrence, positioned, retry) {
        if (!positioned) return@LaunchedEffect
        if (focus == null) {
            sync.unavailable()
            return@LaunchedEffect
        }
        if (target != null) {
            sync.moving()
            val note = focus.takeUnless { it.linear }
            if (note != auxiliary) {
                val returnTo = if (note != null) currentPassage(activeOccurrence) else null
                jump = opened.navigate(EpubTarget(focus), returnTo, null)
                auxiliary = note
            }
        }
        window.focus(focus)
    }

    val narratedSection = narratedOccurrence?.let { sections[it.key] }
    val readingHere = sync.readingHere
    LaunchedEffect(target, readingHere, positioned, layoutSignature, rows, narratedSection) {
        if (!positioned || target == null || narratedOccurrence == null || narratedSection == null ||
            auxiliary != narratedOccurrence.takeUnless { it.linear }) return@LaunchedEffect
        val document = (narratedSection as? EpubSection.Ready)?.document
        val rowIndex = rows.indexOfFirst { it.occurrence == narratedOccurrence && it.block?.key == target.blockId }
        val row = rows.getOrNull(rowIndex)
        val block = row?.block
        if (document == null || row == null || block == null || !target.matches(publication, narratedOccurrence.key) ||
            target.revision != bookId || target.start < block.start || target.end > block.start + block.part.anchorText.length) {
            sync.unavailable()
            return@LaunchedEffect
        }
        sync.moving()
        val listIndex = rowIndex + if (auxiliary == null) 1 else 0
        val top = listState.revealNarration(listIndex, row.key, readingHere) {
            latestTextLayouts[row.key]?.values?.firstOrNull { target.start in it.offset until it.end }
                ?.lineTop(target.start)
        }
        if (sync.target != target || sync.readingHere != readingHere) return@LaunchedEffect
        if (top == null) {
            sync.unavailable()
            return@LaunchedEffect
        }
        laidOutSignature = layoutSignature
        if (readingHere) {
            // A clamped last screen can start in a different section. Save the spoken line
            // itself. Auxiliary notes must retain the user's return position in the spine.
            if (narratedOccurrence.linear) {
                val anchor = EpubTextAnchor.capture(
                    narratedOccurrence.key, document, block.key, target.start, document.fragmentAt(target.start),
                )
                opened.record(positionAt(anchor, document, top, reachedEnd = false))
                opened.flush()
            }
            sync.completeRead(target)
        }
    }

    fun followLink(occurrence: EpubSpineOccurrence, href: String) {
        val target = source.resolveLink(occurrence, href)
        if (target == null) {
            val external = ChapterLinkPolicy.parse(href)
            if (external == null) notice = "This link is unavailable in the EPUB." else externalUrl = external.url
            return
        }
        val returnTo = if (!target.occurrence.linear && target.occurrence != occurrence) currentPassage(occurrence) else null
        navigate(target, returnTo)
    }

    val activeKey = if (showContents) visible.value?.let { location ->
        val occurrence = location.row.occurrence
        val nodes = contentsByOccurrence[occurrence.key].orEmpty()
        val document = (sections[occurrence.key] as? EpubSection.Ready)?.document
        val offset = document?.let { anchorAt(location, it)?.textOffset } ?: 0
        activeEpubContentsKey(nodes, document, offset)
    } else null
    val activeKeys = readerActiveOutlineKeys(outlineByKey, activeKey)
    LaunchedEffect(showContents) {
        if (showContents) expanded = (expanded + activeKeys).distinct()
    }
    if (showContents) ModalBottomSheet(onDismissRequest = { showContents = false }) {
        ReaderOutlineContentsSheet(
            outline, activeKeys, expanded.toSet(), true, colors,
            onDismiss = { showContents = false },
            onToggleDivision = { key -> expanded = if (key in expanded) expanded - key else expanded + key },
            sectionCount = spine.size, localGroupsOnly = true,
        ) { key ->
            contentsTargets[key]?.let {
                showContents = false
                val returnTo = if (it.occurrence.linear) null else currentPassage(activeOccurrence)
                navigate(it, returnTo)
            }
        }
    }
    if (showSettings) ModalBottomSheet(onDismissRequest = { showSettings = false }) {
        ReaderSettingsSheet(preferences, onFontSize, onLineHeight, onTheme, onAlignment, onDismiss = { showSettings = false }, onFontChanged = onFont)
    }
    if (showHighlights) BookHighlightsSheet(
        highlights = opened.readerHighlights,
        delivery = highlightDelivery,
        onDismiss = { showHighlights = false },
        onOpen = { selected ->
            showHighlights = false
            val highlight = opened.highlights.firstOrNull { it.id == selected.id }
            val occurrence = highlight?.let { saved ->
                index.spine.firstOrNull { it.key == saved.anchor.occurrenceKey }
                    ?: saved.resourcePath?.let { index.target(EpubReference(it, null))?.occurrence }
                        ?.takeIf { it.key == saved.anchor.occurrenceKey }
            }
            if (highlight == null || occurrence == null) {
                notice = "This passage is no longer available."
            } else {
                navigate(
                    EpubTarget(occurrence),
                    returnTo = if (occurrence.linear) null else currentPassage(activeOccurrence),
                    anchor = highlight.anchor,
                )
            }
        },
        onPublish = { highlight ->
            showHighlights = false
            onShowHighlightComposer(highlight)
        },
        onDelete = onDeleteHighlight,
    )
    externalUrl?.let(ChapterLinkPolicy::parse)?.let { link ->
        AlertDialog(
            onDismissRequest = { externalUrl = null },
            title = { Text("Open external link?") },
            text = { Text(link.host, fontWeight = FontWeight.SemiBold) },
            confirmButton = { TextButton(onClick = { externalUrl = null; runCatching { uriHandler.openUri(link.url) } }) { Text("Open") } },
            dismissButton = { TextButton(onClick = { externalUrl = null }) { Text("Cancel") } },
        )
    }

    val loadedDocuments = remember(rows) {
        sections.mapNotNull { (key, state) ->
            (state as? EpubSection.Ready)?.document?.let { key to it }
        }.toMap()
    }
    val highlightRanges by produceState(emptyMap<String, List<IntRange>>(), highlights, loadedDocuments) {
        value = withContext(Dispatchers.Default) {
            highlights.groupBy { it.anchor.occurrenceKey }.mapNotNull { (key, records) ->
                val document = loadedDocuments[key] ?: return@mapNotNull null
                key to records.mapNotNull { record -> record.range(document) }
            }.toMap()
        }
    }

    val progressControls: @Composable () -> Unit = {
        val progress = opened.lastPosition?.fraction?.coerceIn(0f, 1f) ?: 0f
        Text("${(progress * 100).toInt()}% read", color = colors.text)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.track)
        if (auxiliary != null || opened.canReturn) SecondaryButton(onClick = ::returnFromNote) { Text("Return to passage") }
    }
    fun listenFrom(occurrence: EpubSpineOccurrence = activeOccurrence, offset: Int? = null) {
        listenOccurrence = occurrence.key
        listenOffset = offset ?: visible.value?.takeIf { it.row.occurrence == occurrence }?.let { location ->
            (sections[occurrence.key] as? EpubSection.Ready)?.document?.let { anchorAt(location, it)?.textOffset }
        }
        showListen = true
    }

    if (NARRATION_UI_ENABLED && showListen) {
        val chapterSource = remember(opened) { narrationSources.epub(opened.book, opened.source) }
        val occurrences = remember(opened, listenOccurrence) {
            val selected = listenOccurrence?.let(index::narratedOccurrence)
            val visibleRows = listState.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                (item.key as? String)?.let(rowByKey::get)?.occurrence
            }
            (listOfNotNull(selected, activeOccurrence) + visibleRows).distinctBy { it.key }
        }
        ListenSheet(
            controls = narration,
            chapters = occurrences.map { occurrence ->
                val section = sections[occurrence.key] as? EpubSection.Ready
                if (section == null) null else NarrationChapter(
                    publication = publication,
                    bookTitle = opened.book.title,
                    chapterTitle = contentsByOccurrence[occurrence.key]?.firstOrNull()?.title
                        ?: spineIndexes[occurrence.key]?.let { index -> "Section ${index + 1}" } ?: "Note",
                    occurrence = occurrence.key,
                    revision = bookId,
                    language = opened.book.language.ifBlank { null },
                    document = section.document,
                    source = chapterSource.takeIf { occurrence.linear },
                    startOffset = listenOffset.takeIf { occurrence.key == listenOccurrence },
                )
            },
            onDismiss = { showListen = false },
            beforeStart = { menus = false },
        )
    }
    Box(Modifier.fillMaxSize()) {
        ReaderSurface(
            identity = publication,
            narration = narration,
            sync = sync,
            colors = colors,
            listState = listState,
            showNavigationMenus = menus,
            onShowNavigationMenus = { menus = it },
            selectedTab = selectedTab,
            onTabSelected = onTabSelected,
            scrollEnabled = positioned,
            itemSpacing = 0.dp,
            menu = { modifier ->
                ReaderControlsMenu(true, opened.book.title, colors, onBack, null, null,
                    { showContents = true }, { showSettings = true }, { showHighlights = true },
                    { listenFrom() }, progressControls, modifier)
            },
        ) {
            if (auxiliary == null) item(key = EPUB_HEADER_KEY) {
                val book = opened.book
                val sectionCount = if (spine.size == 1) "1 section" else "${spine.size} sections"
                Box(Modifier.padding(bottom = 24.dp)) {
                    ReaderHeader(
                    title = book.title,
                    author = book.author,
                    details = listOfNotNull(book.publisher.takeIf(String::isNotBlank), sectionCount).joinToString(" · "),
                    summary = book.description.takeIf(String::isNotBlank)?.take(4_000),
                    colors = colors,
                    onBack = onBack,
                    onShowContents = { showContents = true },
                    onShowSettings = { showSettings = true },
                    onShowHighlights = { showHighlights = true },
                    onListen = { listenFrom() },
                    progressControls = progressControls,
                    cover = { modifier ->
                        BookCoverContent(book.title, book.coverPath?.let(::File), modifier, colors.track, colors.accent)
                    },
                    )
                }
            }
            items(rows, key = { it.key }, contentType = { it.block?.part?.javaClass }) { row ->
                val occurrence = row.occurrence
                when (val state = sections[occurrence.key]) {
                    is EpubSection.Ready -> row.block?.let { block ->
                        DisposableEffect(row.key, textLayouts) {
                            onDispose { textLayouts.remove(row.key) }
                        }
                        Box(Modifier.padding(bottom = if (epubBlockEndsParagraph(block.part)) 8.dp else 0.dp)) {
                            ReaderDocumentBlock(
                                state.document, block, preferences, colors,
                                onLinkClick = { followLink(occurrence, it) },
                                loadLocalImage = source::loadImage,
                                onSaveSelection = { _, start, end ->
                                    scope.launch {
                                        try {
                                            val saved = opened.saveHighlight(occurrence, state.document, block.key, start, end)
                                            onMessage(if (saved) "Highlight saved privately." else "This passage is already highlighted.")
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (failure: Exception) {
                                            notice = failure.message ?: "Could not save the highlight."
                                        }
                                    }
                                },
                                highlightRanges = highlightRanges[occurrence.key].orEmpty(),
                                onTextLayout = { offset, layout, topPx ->
                                    val records = textLayouts.getOrPut(row.key) { mutableStateMapOf() }
                                    records[offset] = EpubTextLayout(offset, layout, topPx)
                                },
                                narrationRange = sync.active?.takeIf {
                                    it.matches(publication, occurrence.key) && it.revision == bookId && it.blockId == block.key
                                }?.let { it.start until it.end },
                                onListenFromHere = { offset -> listenFrom(occurrence, offset) },
                            )
                        }
                    }
                    is EpubSection.Unavailable -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(state.explanation, color = colors.text)
                        SecondaryButton(onClick = {
                            window.retry(occurrence)
                            navigate(EpubTarget(occurrence, null))
                        }) { Text("Retry section") }
                    }
                    null -> Text("Loading section…", color = colors.muted, modifier = Modifier.heightIn(min = 112.dp))
                }
            }
        }
        if (!positioned) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        notice?.let { message ->
            Snackbar(
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                action = { TextButton(onClick = { notice = null }) { Text("Dismiss") } },
            ) { Text(message) }
        }
    }
}
