@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package eu.decentnewsroom.bookshelf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import eu.decentnewsroom.bookshelf.data.highlights.HighlightAnchors
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.rendering.isReaderTextBoundary
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.ui.reader.readerTextStyle
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors

/**
 * SelectionState publicly exposes selected text, not the drag offsets. Only a unique text match
 * is saved, ensuring a highlight always has an exact durable UTF-16 anchor.
 */
internal fun uniquelySelectedRange(displayedText: String, selectedText: String): IntRange? {
    if (selectedText.isEmpty()) return null
    val start = displayedText.indexOf(selectedText)
    if (start < 0 || displayedText.indexOf(selectedText, start + 1) >= 0) return null
    val end = start + selectedText.length
    if (!displayedText.isReaderTextBoundary(start) || !displayedText.isReaderTextBoundary(end)) return null
    return start until end
}

@Composable
internal fun HighlightableChapterText(
    chapter: BookChapter,
    text: AnnotatedString,
    highlights: List<ReaderHighlight>,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    onSaveHighlight: (chapter: BookChapter, displayedText: String, start: Int, end: Int) -> Unit,
    highlightRanges: List<IntRange>? = null,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
) {
    val displayedText = text.text
    val ranges = highlightRanges ?: rememberChapterHighlightRanges(chapter, highlights, displayedText)
    SelectableReaderText(text, ranges, preferences, colors, inlineContent, onSaveSelection = { first, end ->
        onSaveHighlight(chapter, displayedText, first, end)
    })
}

@Composable
internal fun SelectableReaderText(
    text: AnnotatedString,
    ranges: List<IntRange>,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    textStyle: TextStyle = TextStyle(),
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    onSaveSelection: ((Int, Int) -> Unit)? = null,
    narrationRange: IntRange? = null,
    onListenFromHere: ((Int) -> Unit)? = null,
) {
    val selectionState = rememberSelectionState()
    val displayedText = text.text
    val selectedText = selectionState.selectedTexts.singleOrNull()?.text
    val hasActions = onSaveSelection != null || onListenFromHere != null
    val selectedRange = remember(hasActions, displayedText, selectedText) {
        if (hasActions) selectedText?.let { uniquelySelectedRange(displayedText, it) } else null
    }
    val textLayoutResult = remember(displayedText) { mutableStateOf<TextLayoutResult?>(null) }
    val selectionControlGap = with(LocalDensity.current) { 48.dp.roundToPx() }
    val tint = MaterialTheme.colorScheme.tertiary
    // Draw independently of the AnnotatedString. Advancing speech must not reset selection,
    // replace saved highlight backgrounds, reflow a line or change a link's hit area.
    val speech = if (narrationRange == null || narrationRange.isEmpty()) Modifier else {
        Modifier.semantics { stateDescription = "Narrated passage" }.drawWithCache {
            val start = narrationRange.first
            val end = narrationRange.last + 1
            val path = if (displayedText.isReaderTextBoundary(start) && displayedText.isReaderTextBoundary(end)) {
                textLayoutResult.value?.getPathForRange(start, end)
            } else null
            val outline = Stroke(1.dp.toPx())
            onDrawBehind {
                if (path != null) {
                    drawPath(path, tint.copy(alpha = 0.22f))
                    drawPath(path, tint.copy(alpha = 0.65f), style = outline)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            SelectionContainer(state = selectionState) {
                HighlightedChapterText(
                    text = text,
                    ranges = ranges,
                    preferences = preferences,
                    colors = colors,
                    inlineContent = inlineContent,
                    textStyle = textStyle,
                    modifier = speech,
                    onTextLayout = {
                        textLayoutResult.value = it
                        onTextLayout?.invoke(it)
                    },
                )
            }
            if (selectedRange != null) {
                textLayoutResult.value?.let { layout ->
                    val startBounds = layout.getBoundingBox(selectedRange.first)
                    val endBounds = layout.getBoundingBox(selectedRange.last.coerceAtMost(displayedText.lastIndex))
                    Popup(
                        popupPositionProvider = remember(startBounds, endBounds, selectionControlGap) {
                            object : PopupPositionProvider {
                                override fun calculatePosition(
                                    anchorBounds: IntRect,
                                    windowSize: IntSize,
                                    layoutDirection: LayoutDirection,
                                    popupContentSize: IntSize,
                                ): IntOffset {
                                    // Leave room for the selection handles and their drag targets.
                                    val below = anchorBounds.top + endBounds.bottom.toInt() + selectionControlGap
                                    val above = anchorBounds.top + startBounds.top.toInt() -
                                        selectionControlGap - popupContentSize.height
                                    val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
                                    val y = if (below <= maxY) below else above
                                    val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
                                    return IntOffset(
                                        x = (anchorBounds.left + endBounds.left.toInt()).coerceIn(0, maxX),
                                        y = y.coerceIn(0, maxY),
                                    )
                                }
                            }
                        },
                    ) {
                        Surface(shape = MaterialTheme.shapes.small, shadowElevation = 6.dp) {
                            FlowRow(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (onSaveSelection != null) {
                                    Button(onClick = {
                                        onSaveSelection(selectedRange.first, selectedRange.last + 1)
                                        selectionState.clear()
                                    }) { Text("Create highlight") }
                                }
                                if (onListenFromHere != null) {
                                    SecondaryButton(onClick = {
                                        selectionState.clear()
                                        onListenFromHere(selectedRange.first)
                                    }) { Text("Listen from here") }
                                }
                                SecondaryButton(onClick = selectionState::clear) { Text("Cancel") }
                            }
                        }
                    }
                }
            }
        }
        if (hasActions && selectedText != null && selectedRange == null) {
            Text(
                "This text appears more than once. Select a few more words to find the exact passage.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
            )
        }
    }
}

@Composable
internal fun rememberChapterHighlightRanges(
    chapter: BookChapter,
    highlights: List<ReaderHighlight>,
    displayedText: String,
    legacyText: (() -> String)? = null,
): List<IntRange> = remember(highlights, displayedText, chapter.reference.coordinate, legacyText) {
    val previousText by lazy { legacyText?.invoke() }
    highlights
        .asSequence()
        .filter { it.chapterCoordinate == chapter.reference.coordinate }
        .mapNotNull { highlight ->
            HighlightAnchors.resolve(highlight, displayedText)
                ?: legacyText?.let {
                    uniquelySelectedRange(displayedText, highlight.quote)?.takeIf {
                        previousText?.let { old -> HighlightAnchors.resolve(highlight, old) } != null
                    }
                }
        }
        .toList()
}

/** Shared read-only text presentation; selection belongs to the reader wrapper. */
@Composable
internal fun HighlightedChapterText(
    text: AnnotatedString,
    ranges: List<IntRange>,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    textStyle: TextStyle = TextStyle(),
    modifier: Modifier = Modifier,
) {
    val annotatedText = remember(text, ranges, colors.accent) {
        text.withHighlightRanges(ranges, colors.accent.copy(alpha = 0.24f))
    }
    Text(
        text = annotatedText,
        modifier = modifier.fillMaxWidth(),
        inlineContent = inlineContent,
        onTextLayout = onTextLayout,
        style = MaterialTheme.typography.bodyLarge.merge(readerTextStyle(preferences)).merge(textStyle).copy(color = colors.text),
    )
}

private fun AnnotatedString.withHighlightRanges(ranges: List<IntRange>, color: Color): AnnotatedString =
    buildAnnotatedString {
        append(this@withHighlightRanges)
        ranges.forEach { range ->
            if (!range.isEmpty() && range.first >= 0 && range.last < length) {
                addStyle(SpanStyle(background = color), range.first, range.last + 1)
            }
        }
    }

@Composable
internal fun BookHighlightsSheet(
    highlights: List<ReaderHighlight>,
    delivery: Map<String, String>,
    onDismiss: () -> Unit,
    onOpen: (ReaderHighlight) -> Unit,
    onPublish: (ReaderHighlight) -> Unit,
    onDelete: (ReaderHighlight) -> Unit,
) {
    val newestFirst = remember(highlights) { highlights.sortedByDescending(ReaderHighlight::createdAtMillis) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Highlights", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                BackCloseButton(onClick = onDismiss, close = true)
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (newestFirst.isEmpty()) item {
                    Text("No highlights yet. Long-press and drag across a passage, then tap Create highlight.")
                }
                items(newestFirst, key = { it.id }) { highlight ->
                    HighlightCard(
                        highlight = highlight,
                        deliveryStatus = delivery[highlight.id],
                        onOpen = { onOpen(highlight) },
                        onPublish = { onPublish(highlight) },
                        onDelete = { onDelete(highlight) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(top = 14.dp))
                }
            }
        }
    }
}

@Composable
internal fun HighlightCard(
    highlight: ReaderHighlight,
    deliveryStatus: String?,
    onOpen: () -> Unit,
    onPublish: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(highlight.chapterTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        if (highlight.comment.isNotBlank()) Text(highlight.comment, style = MaterialTheme.typography.bodyMedium)
        Text("“${highlight.quote}”", style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Serif)
        Text(
            text = deliveryStatus ?: if (highlight.publishedEventId != null) "Queued for delivery" else "Saved privately",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(onClick = onOpen) { Text("Jump to passage") }
            if (highlight.publishedEventId == null && deliveryStatus == null) {
                if (highlight.chapterEvent != null || highlight.epubSource != null) {
                    SecondaryButton(onClick = onPublish) { Text("Publish") }
                }
                SecondaryButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@Composable
internal fun HighlightComposerSheet(
    composer: HighlightComposerState,
    onDismiss: () -> Unit,
    onCommentChanged: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = { if (!composer.isPublishing) onDismiss() }) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Publish highlight", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (!composer.isPublishing) BackCloseButton(onClick = onDismiss, close = true)
            }
            HighlightComposerForm(composer, onCommentChanged, onSubmit)
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Inline content shared by the publishing sheet and non-interactive examples. */
@Composable
internal fun HighlightComposerForm(
    composer: HighlightComposerState,
    onCommentChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    readOnly: Boolean = false,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("“${composer.highlight.quote}”", fontFamily = FontFamily.Serif, style = MaterialTheme.typography.bodyLarge)
        composer.highlight.epubSource?.let { source ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Public citation", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(source.citation, style = MaterialTheme.typography.bodyMedium)
                source.isbn?.let { Text("ISBN $it", style = MaterialTheme.typography.bodyMedium) }
                source.sourceUrl?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(
                    if (source.language.isEmpty()) "EPUB" else "EPUB · Language ${source.language}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (composer.highlight.context.isNotBlank()) {
                    Text("Public context", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(composer.highlight.context, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "Publishing shares the passage, the details above and your comment on Nostr. " +
                        "The EPUB file and its location stay on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedTextField(
            value = composer.comment,
            onValueChange = onCommentChanged,
            modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
            enabled = !composer.isPublishing,
            readOnly = readOnly,
            label = { Text("Comment (optional)") },
            minLines = 3,
        )
        if (composer.requiresSignIn) Text("Log in with an Android signer in Settings before publishing this highlight.")
        composer.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = onSubmit, enabled = !composer.isPublishing && !composer.requiresSignIn, modifier = Modifier.fillMaxWidth()) {
            if (composer.isPublishing) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Publish highlight")
        }
    }
}
