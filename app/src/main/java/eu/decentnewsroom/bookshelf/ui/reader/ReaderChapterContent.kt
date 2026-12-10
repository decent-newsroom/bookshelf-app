package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.reader.ParagraphAlignment
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.ui.HighlightableChapterText
import eu.decentnewsroom.bookshelf.ui.rememberChapterHighlightRanges
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors

@Composable
internal fun ChapterSection(
    chapter: BookChapter,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    onLinkClick: (String) -> Unit,
    highlights: List<ReaderHighlight>,
    onSaveHighlight: (BookChapter, String, Int, Int) -> Unit,
    audioPlayback: ReaderAudioPlayback,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = chapter.title,
            style = MaterialTheme.typography.headlineSmall,
            color = colors.text,
            fontFamily = readerTextStyle(preferences).fontFamily,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        )
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.accent),
        )
        chapter.summary?.let {
            Text(text = it, style = MaterialTheme.typography.bodyMedium, color = colors.muted)
        }
        val renderedHtml = chapter.renderedHtml
        if (renderedHtml != null) {
            HtmlChapterContent(
                chapter, renderedHtml, preferences, colors, highlights, onSaveHighlight, onLinkClick, audioPlayback,
            )
        } else {
            HighlightableChapterText(
                chapter = chapter,
                text = AnnotatedString(chapter.content ?: "This chapter is not available on this device."),
                highlights = highlights,
                preferences = preferences,
                colors = colors,
                onSaveHighlight = onSaveHighlight,
            )
        }
    }
}

@Composable
private fun HtmlChapterContent(
    chapter: BookChapter,
    html: String,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    highlights: List<ReaderHighlight>,
    onSaveHighlight: (BookChapter, String, Int, Int) -> Unit,
    onLinkClick: (String) -> Unit,
    audioPlayback: ReaderAudioPlayback,
) {
    val latestLinkClick = rememberUpdatedState(onLinkClick)
    val annotate: (String) -> AnnotatedString = remember(colors.accent) {
        { fragment ->
            AnnotatedString.fromHtml(
                htmlString = fragment.withReaderParagraphSpacing(),
                linkStyles = TextLinkStyles(style = SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline)),
                linkInteractionListener = { link ->
                    val url = (link as? androidx.compose.ui.text.LinkAnnotation.Url)?.url
                    if (url != null) latestLinkClick.value(url)
                },
            )
        }
    }
    val content = remember(html, annotate) { parseChapterContent(html, annotate) }
    val displayedText = remember(content) { content.joinToString("") { it.anchorText } }
    val legacyText: (() -> String)? = remember(content, html, annotate) {
        if (content.any { it is ReaderChapterPart.Block || it is ReaderChapterPart.Verbatim || it is ReaderChapterPart.Table }) {
            { parseChapterMedia(html, annotate).joinToString("") { it.anchorText } }
        } else {
            null
        }
    }
    val ranges = rememberChapterHighlightRanges(chapter, highlights, displayedText, legacyText)
    ChapterPartRenderer(chapter, displayedText, ranges, highlights, audioPlayback, onSaveHighlight)
        .Parts(content, 0, "", preferences, colors)
}

private class ChapterPartRenderer(
    private val chapter: BookChapter,
    private val displayedText: String,
    private val ranges: List<IntRange>,
    private val highlights: List<ReaderHighlight>,
    private val audioPlayback: ReaderAudioPlayback,
    private val onSaveHighlight: (BookChapter, String, Int, Int) -> Unit,
) {
    @Composable
    fun Parts(
        parts: List<ReaderChapterPart>,
        offset: Int,
        path: String,
        preferences: ReaderPreferences,
        colors: ReaderColors,
        trimTrailingWhitespace: Boolean = false,
    ) {
        val lastVisiblePart = if (trimTrailingWhitespace) {
            parts.indexOfLast { it !is ReaderChapterPart.Text || it.text.isNotBlank() }
        } else -1
        var start = offset
        parts.forEachIndexed { index, part ->
            val partPath = "$path/$index"
            when (part) {
                is ReaderChapterPart.Text -> {
                    // Keep the original text length for chapter-wide highlight offsets.
                    val visible = if (index == lastVisiblePart) remember(part) {
                        val end = part.text.text.indexOfLast { !it.isWhitespace() } + 1
                        part.copy(text = part.text.subSequence(0, end))
                    } else part
                    ChapterTextPart(
                        chapter, visible, displayedText, start, ranges, highlights, preferences, colors, onSaveHighlight,
                    )
                }
                is ReaderChapterPart.Figure -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChapterFigureImage(part.image, colors)
                    part.caption?.let { caption ->
                        ChapterTextPart(
                            chapter, ReaderChapterPart.Text(caption), displayedText, start + part.captionStart,
                            ranges, highlights, preferences, colors.copy(text = colors.muted), onSaveHighlight,
                        )
                    }
                }
                is ReaderChapterPart.Audio -> InlineChapterAudio(
                    ReaderAudioId(chapter.occurrenceKey, partPath, part.source), audioPlayback, colors,
                )
                is ReaderChapterPart.Block -> Block(part, start, partPath, preferences, colors)
                is ReaderChapterPart.Verbatim -> Verbatim(part, start, preferences, colors)
                is ReaderChapterPart.Table -> Table(part, start, partPath, preferences, colors)
                ReaderChapterPart.Divider -> HorizontalDivider(
                    Modifier.padding(vertical = 8.dp), color = colors.muted.copy(alpha = 0.6f),
                )
            }
            start += part.anchorText.length
        }
    }

    @Composable
    private fun Block(part: ReaderChapterPart.Block, offset: Int, path: String, preferences: ReaderPreferences, colors: ReaderColors) {
        when (part.kind) {
            ChapterBlockKind.Quote -> Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).drawBehind {
                    val stroke = 2.dp.toPx()
                    val x = if (layoutDirection == LayoutDirection.Ltr) stroke / 2 else size.width - stroke / 2
                    drawLine(colors.accent, Offset(x, 0f), Offset(x, size.height), stroke)
                }.padding(start = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Parts(part.parts, offset, path, preferences, colors, trimTrailingWhitespace = true)
            }
            ChapterBlockKind.Attribution -> Column(Modifier.padding(start = 8.dp)) {
                Parts(part.parts, offset, path, preferences, colors.copy(text = colors.muted))
            }
            ChapterBlockKind.Admonition -> Column(
                modifier = Modifier.fillMaxWidth().background(colors.accent.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(part.label.orEmpty(), color = colors.accent, style = MaterialTheme.typography.labelLarge)
                Parts(part.parts, offset, path, preferences, colors)
            }
            ChapterBlockKind.Callout -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    part.label.orEmpty(), color = colors.accent,
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                )
                Column(Modifier.weight(1f)) { Parts(part.parts, offset, path, preferences, colors) }
            }
            ChapterBlockKind.CalloutList -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Parts(part.parts, offset, path, preferences, colors)
            }
        }
    }

    @Composable
    private fun Verbatim(part: ReaderChapterPart.Verbatim, offset: Int, preferences: ReaderPreferences, colors: ReaderColors) {
        val text = remember(part) {
            if (part.isVerse) part.text else buildAnnotatedString {
                append(part.text)
                addStyle(SpanStyle(fontFamily = FontFamily.Monospace), 0, length)
            }
        }
        val background = if (part.isVerse) Color.Transparent else colors.accent.copy(alpha = 0.08f)
        Column(
            Modifier.fillMaxWidth().background(background, RoundedCornerShape(8.dp))
                .horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            ChapterTextPart(
                chapter, ReaderChapterPart.Text(text), displayedText, offset, ranges, highlights,
                preferences.copy(paragraphAlignment = ParagraphAlignment.Left), colors, onSaveHighlight,
            )
        }
    }

    @Composable
    private fun Table(part: ReaderChapterPart.Table, offset: Int, path: String, preferences: ReaderPreferences, colors: ReaderColors) {
        val cellOffsets = remember(part) {
            var start = part.captionText.length
            part.rows.flatten().map { cell -> start.also { start += cell.anchorText.length + 1 } }
        }
        val tablePreferences = preferences.copy(paragraphAlignment = ParagraphAlignment.Left)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Parts(part.caption, offset, "$path/caption", tablePreferences, colors.copy(text = colors.muted))
            ChapterTableLayout(part.rows, colors) { index, cell ->
                Parts(cell.parts, offset + cellOffsets[index], "$path/$index", tablePreferences, colors)
            }
        }
    }
}

@Composable
private fun ChapterTextPart(
    chapter: BookChapter,
    part: ReaderChapterPart.Text,
    displayedText: String,
    offset: Int,
    ranges: List<IntRange>,
    highlights: List<ReaderHighlight>,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    onSaveHighlight: (BookChapter, String, Int, Int) -> Unit,
) {
    val text = part.text
    if (text.isBlank()) return
    val localRanges = remember(ranges, offset, text.length) {
        ranges.mapNotNull { range ->
            val start = maxOf(range.first, offset)
            val end = minOf(range.last + 1, offset + text.length)
            if (start < end) (start - offset) until (end - offset) else null
        }
    }
    val inlineContent = remember(part.inlineImages, colors.muted) {
        part.inlineImages.mapValues { (_, image) -> chapterInlineImage(image, colors.muted) }
    }
    HighlightableChapterText(
        chapter, text, highlights, preferences, colors,
        onSaveHighlight = { bookChapter, _, first, end ->
            onSaveHighlight(bookChapter, displayedText, offset + first, offset + end)
        },
        highlightRanges = localRanges,
        inlineContent = inlineContent,
    )
}

internal fun String.withReaderParagraphSpacing(): String =
    replace(ParagraphClosingTagRegex) { match -> "${match.value}<br>" }

private val ParagraphClosingTagRegex = Regex("</p\\s*>", RegexOption.IGNORE_CASE)
