package eu.decentnewsroom.bookshelf.ui.reader

import android.graphics.Bitmap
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
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import coil3.ImageLoader
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.reader.ParagraphAlignment
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.rendering.ChapterBlockKind
import eu.decentnewsroom.bookshelf.data.rendering.ChapterImageSource
import eu.decentnewsroom.bookshelf.data.rendering.ChapterTextDirection
import eu.decentnewsroom.bookshelf.data.rendering.LegacyChapterAnnotations
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterBlock
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterPart
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterText
import eu.decentnewsroom.bookshelf.data.rendering.ReaderInlineStyle
import eu.decentnewsroom.bookshelf.data.rendering.ReaderStyledText
import eu.decentnewsroom.bookshelf.data.rendering.parseLegacyChapterContent
import eu.decentnewsroom.bookshelf.data.rendering.parseLegacyChapterMedia
import eu.decentnewsroom.bookshelf.data.rendering.withReaderParagraphSpacing
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.ui.HighlightableChapterText
import eu.decentnewsroom.bookshelf.ui.SelectableReaderText
import eu.decentnewsroom.bookshelf.ui.narration.NARRATION_UI_ENABLED
import eu.decentnewsroom.bookshelf.ui.rememberChapterHighlightRanges
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import kotlin.math.roundToInt

@Composable
internal fun ChapterSection(
    chapter: BookChapter,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    onLinkClick: (String) -> Unit,
    highlights: List<ReaderHighlight>,
    onSaveHighlight: (BookChapter, String, Int, Int) -> Unit,
    audioPlayback: ReaderAudioPlayback,
    remoteImages: ImageLoader,
    modifier: Modifier = Modifier,
    narrationRange: IntRange? = null,
    narrationSample: String? = null,
    onListenFromHere: ((Int) -> Unit)? = null,
    onTextLayout: ((Int, TextLayoutResult, Int) -> Unit)? = null,
) {
    val placement = remember(chapter.occurrenceKey, chapter.id) { ReaderBlockPlacement(trackAncestors = true) }
    Column(
        // Capture the lazy item's origin before the inter-chapter top padding.
        modifier = Modifier.onPlaced { placement.coordinates = it }.then(modifier).fillMaxWidth(),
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
                chapter, renderedHtml, preferences, colors, highlights, onSaveHighlight, onLinkClick, audioPlayback, remoteImages,
                narrationRange, narrationSample, onListenFromHere, onTextLayout, placement,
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
    remoteImages: ImageLoader,
    narrationRange: IntRange?,
    narrationSample: String?,
    onListenFromHere: ((Int) -> Unit)?,
    onTextLayout: ((Int, TextLayoutResult, Int) -> Unit)?,
    placement: ReaderBlockPlacement,
) {
    val latestLinkClick = rememberUpdatedState(onLinkClick)
    val annotations = remember(colors.accent) {
        ComposeChapterAnnotations { fragment ->
            AnnotatedString.fromHtml(
                htmlString = fragment.withReaderParagraphSpacing(),
                linkStyles = TextLinkStyles(style = SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline)),
                linkInteractionListener = { link ->
                    val url = (link as? LinkAnnotation.Url)?.url
                    if (url != null) latestLinkClick.value(url)
                },
            )
        }
    }
    val content = remember(html, annotations) { parseLegacyChapterContent(html, annotations) }
    val displayedText = remember(content) { content.joinToString("") { it.anchorText } }
    val legacyText: (() -> String)? = remember(content, html, annotations) {
        if (content.any { it is ReaderChapterPart.Block || it is ReaderChapterPart.Verbatim || it is ReaderChapterPart.Table }) {
            { parseLegacyChapterMedia(html, annotations).joinToString("") { it.anchorText } }
        } else {
            null
        }
    }
    val ranges = rememberChapterHighlightRanges(chapter, highlights, displayedText, legacyText)
    ChapterPartRenderer(
        ranges = ranges,
        remoteImages = remoteImages,
        onLinkClick = onLinkClick,
        onSaveSelection = { first, end -> onSaveHighlight(chapter, displayedText, first, end) },
        narrationRange = narrationRange?.takeIf {
            it.last < displayedText.length && displayedText.matchesNarration(it.first, narrationSample)
        },
        onListenFromHere = onListenFromHere,
        onTextLayout = onTextLayout,
        placement = placement,
        audio = { source, path ->
            InlineChapterAudio(ReaderAudioId(chapter.occurrenceKey, path, source), audioPlayback, colors)
        },
    )
        .Parts(content, 0, "", preferences, colors)
}

@Composable
internal fun ReaderDocumentBlock(
    document: ReaderChapterDocument,
    block: ReaderChapterBlock,
    preferences: ReaderPreferences,
    colors: ReaderColors,
    onLinkClick: (String) -> Unit,
    loadLocalImage: suspend (ChapterImageSource.Local) -> Bitmap?,
    onSaveSelection: ((String, Int, Int) -> Unit)? = null,
    highlightRanges: List<IntRange> = emptyList(),
    onTextLayout: ((Int, TextLayoutResult, Int) -> Unit)? = null,
    narrationRange: IntRange? = null,
    onListenFromHere: ((Int) -> Unit)? = null,
) {
    val latestLinkClick = rememberUpdatedState(onLinkClick)
    val linkClick = remember { { target: String -> latestLinkClick.value(target) } }
    val save: ((Int, Int) -> Unit)? = onSaveSelection?.let { callback ->
        { start, end -> callback(document.displayedText, start, end) }
    }
    val placement = remember(block.key) { ReaderBlockPlacement() }
    Box(Modifier.onPlaced { placement.coordinates = it }) {
        ChapterPartRenderer(
            ranges = highlightRanges,
            onLinkClick = linkClick,
            loadLocalImage = loadLocalImage,
            onSaveSelection = save,
            narrationRange = narrationRange.takeUnless { block.inTable },
            onListenFromHere = onListenFromHere.takeUnless { block.inTable },
            onTextLayout = onTextLayout,
            placement = placement,
        ).Parts(listOf(block.part), block.start, block.key, preferences, colors)
    }
}

private class ReaderBlockPlacement(val trackAncestors: Boolean = false, var coordinates: LayoutCoordinates? = null)

private class ReaderTextPlacement(
    var coordinates: LayoutCoordinates? = null,
    var layout: TextLayoutResult? = null,
) {
    fun report(origin: LayoutCoordinates?, offset: Int, onLayout: ((Int, TextLayoutResult, Int) -> Unit)?) {
        val parent = origin ?: return
        val child = coordinates ?: return
        val result = layout ?: return
        if (!parent.isAttached || !child.isAttached) return
        val top = parent.localPositionOf(child, Offset.Zero).y
        if (top.isFinite()) onLayout?.invoke(offset, result, top.roundToInt())
    }
}

private data class ChapterPartRenderer(
    private val ranges: List<IntRange>,
    private val onLinkClick: (String) -> Unit,
    private val onSaveSelection: ((Int, Int) -> Unit)?,
    private val remoteImages: ImageLoader? = null,
    private val loadLocalImage: (suspend (ChapterImageSource.Local) -> Bitmap?)? = null,
    private val onTextLayout: ((Int, TextLayoutResult, Int) -> Unit)? = null,
    private val placement: ReaderBlockPlacement? = null,
    private val narrationRange: IntRange? = null,
    private val onListenFromHere: ((Int) -> Unit)? = null,
    private val audio: (@Composable (String, String) -> Unit)? = null,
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
            parts.indexOfLast { it !is ReaderChapterPart.Text || it.anchorText.isNotBlank() }
        } else -1
        var start = offset
        parts.forEachIndexed { index, part ->
            val partPath = "$path/$index"
            when (part) {
                is ReaderChapterPart.Text -> {
                    // Keep the original text length for chapter-wide highlight offsets.
                    val visible = if (index == lastVisiblePart) remember(part) {
                        val end = part.text.text.indexOfLast { !it.isWhitespace() } + 1
                        part.slice(0, end).copy(syntheticBreak = false)
                    } else part
                    TextPart(visible, start, preferences, colors)
                }
                is ReaderChapterPart.Figure -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChapterFigureImage(part.image, colors, loadLocalImage, remoteImages)
                    part.caption?.let { caption ->
                        TextPart(
                            ReaderChapterPart.Text(caption, part.captionImages), start + part.captionStart,
                            preferences, colors.copy(text = colors.muted),
                        )
                    }
                }
                is ReaderChapterPart.Audio -> audio?.invoke(part.source, partPath)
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
                Parts(
                    part.parts, offset, path, preferences, colors,
                    trimTrailingWhitespace = part.parts.any { it is ReaderChapterPart.Text && it.text is ComposeChapterText },
                )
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
            ChapterBlockKind.ListItem -> Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                part.label?.let { Text(it, color = colors.text, style = readerTextStyle(preferences)) }
                Column(Modifier.weight(1f)) {
                    Parts(part.parts, offset + part.projectedPrefix.length, path, preferences, colors)
                }
            }
        }
    }

    @Composable
    private fun Verbatim(part: ReaderChapterPart.Verbatim, offset: Int, preferences: ReaderPreferences, colors: ReaderColors) {
        val background = if (part.isVerse) Color.Transparent else colors.accent.copy(alpha = 0.08f)
        Column(
            Modifier.fillMaxWidth().background(background, RoundedCornerShape(8.dp))
                .horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            TextPart(
                ReaderChapterPart.Text(part.text, part.inlineImages, direction = part.direction), offset,
                preferences.copy(paragraphAlignment = ParagraphAlignment.Left), colors,
                monospace = !part.isVerse,
            )
        }
    }

    @Composable
    private fun Table(part: ReaderChapterPart.Table, offset: Int, path: String, preferences: ReaderPreferences, colors: ReaderColors) {
        // Tables retain selection and saved highlights but are outside the speech projection.
        val silent = copy(narrationRange = null, onListenFromHere = null)
        val cellOffsets = remember(part) {
            var start = part.captionText.length
            part.rows.flatten().map { cell -> start.also { start += cell.anchorText.length + 1 } }
        }
        val tablePreferences = preferences.copy(paragraphAlignment = ParagraphAlignment.Left)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            silent.Parts(part.caption, offset, "$path/caption", tablePreferences, colors.copy(text = colors.muted))
            if (part.sequential) {
                part.rows.flatten().forEachIndexed { index, cell ->
                    silent.Parts(cell.parts, offset + cellOffsets[index], "$path/$index", tablePreferences, colors)
                }
            } else {
                ChapterTableLayout(part.rows, colors) { index, cell ->
                    silent.Parts(cell.parts, offset + cellOffsets[index], "$path/$index", tablePreferences, colors)
                }
            }
        }
    }

    @Composable
    private fun TextPart(
        part: ReaderChapterPart.Text,
        offset: Int,
        preferences: ReaderPreferences,
        colors: ReaderColors,
        monospace: Boolean = false,
    ) {
        val visible = remember(part) {
            if (part.syntheticBreak) part.slice(0, part.anchorText.length - 1) else part
        }
        val text = remember(visible, colors.accent, onLinkClick, monospace) {
            visible.toAnnotatedString(colors.accent, onLinkClick, monospace)
        }
        if (text.isEmpty() || (visible.text is ComposeChapterText && text.isBlank())) return
        val localRanges = remember(ranges, offset, text.length) {
            ranges.mapNotNull { localTextRange(it, offset, text.length) }
        }
        val active = if (monospace) null else narrationRange?.let { localTextRange(it, offset, text.length) }
        val inlineContent = remember(visible.inlineImages, colors.muted, loadLocalImage, remoteImages) {
            visible.inlineImages.map { (offset, image) ->
                inlineImageId(offset) to chapterInlineImage(image, colors.muted, loadLocalImage, remoteImages)
            }.toMap()
        }
        val direction = when (visible.direction) {
            ChapterTextDirection.LeftToRight -> TextDirection.Ltr
            ChapterTextDirection.RightToLeft -> TextDirection.Rtl
            ChapterTextDirection.Auto -> TextDirection.Content
            null -> TextDirection.Unspecified
        }
        val level = visible.headingLevel
        val style = readerChapterTextStyle(preferences, direction).let { base ->
            if (level == null) base else base.copy(
                fontSize = (preferences.fontSizeSp * if (level == 1) 1.4f else 1.2f).sp,
                lineHeight = (preferences.fontSizeSp * preferences.lineHeightMultiplier * 1.2f).sp,
                fontWeight = FontWeight.Bold,
            )
        }
        val textPlacement = if (onTextLayout == null) null else remember(offset) { ReaderTextPlacement() }
        val positionModifier = if (textPlacement == null) Modifier else {
            val report = { coordinates: LayoutCoordinates ->
                textPlacement.coordinates = coordinates
                textPlacement.report(placement?.coordinates, offset, onTextLayout)
            }
            // A previously unloaded image can shift a nested quote without moving the text within it.
            if (placement?.trackAncestors == true) Modifier.onGloballyPositioned(report) else Modifier.onPlaced(report)
        }
        val modifier = positionModifier.then(if (level == null) Modifier else Modifier.semantics { heading() })
        Box(modifier) {
            SelectableReaderText(
                text, localRanges, preferences, colors, inlineContent, style,
                onTextLayout = textPlacement?.let { textPosition ->
                    { result ->
                        textPosition.layout = result
                        textPosition.report(placement?.coordinates, offset, onTextLayout)
                    }
                },
                onSaveSelection = onSaveSelection?.let { callback ->
                    { start, end -> callback(offset + start, offset + end) }
                },
                narrationRange = active,
                onListenFromHere = if (!NARRATION_UI_ENABLED || monospace) null else onListenFromHere?.let { callback ->
                    { start -> callback(offset + start) }
                },
            )
        }
    }
}

private data class ComposeChapterText(val annotated: AnnotatedString) : ReaderChapterText {
    override val text get() = annotated.text
    override fun slice(start: Int, end: Int) = ComposeChapterText(annotated.subSequence(start, end))

    override fun replaceText(replacement: String): ComposeChapterText {
        val annotations = mutableListOf<AnnotatedString.Range<AnnotatedString.Annotation>>()
        annotated.mapAnnotations { annotation ->
            annotations.add(AnnotatedString.Range(annotation.item, annotation.start, annotation.end, annotation.tag))
            annotation
        }
        return ComposeChapterText(AnnotatedString(replacement, annotations))
    }
}

private class ComposeChapterAnnotations(
    private val annotate: (String) -> AnnotatedString,
) : LegacyChapterAnnotations {
    override fun html(fragment: String) = ComposeChapterText(annotate(fragment))
    override fun plain(text: String) = ComposeChapterText(AnnotatedString(text))
    override fun join(parts: List<ReaderChapterText>) = ComposeChapterText(buildAnnotatedString {
        parts.forEach { append((it as ComposeChapterText).annotated) }
    })
}

private fun ReaderChapterPart.Text.toAnnotatedString(
    accent: Color,
    onLinkClick: (String) -> Unit,
    monospace: Boolean,
): AnnotatedString = buildAnnotatedString {
    val content = text
    val styled = content as? ReaderStyledText
    val annotated = (content as? ComposeChapterText)?.annotated ?: AnnotatedString(content.text)
    var first = 0
    inlineImages.keys.sorted().forEach { offset ->
        append(annotated.subSequence(first, offset))
        appendInlineContent(inlineImageId(offset), "\uFFFC")
        first = offset + 1
    }
    append(annotated.subSequence(first, annotated.length))
    if (monospace) addStyle(SpanStyle(fontFamily = FontFamily.Monospace), 0, length)
    styled?.spans?.forEach { (start, end, style) ->
        if (style is ReaderInlineStyle.Link) {
            val link = LinkAnnotation.Clickable(
                tag = style.target,
                styles = TextLinkStyles(style = SpanStyle(color = accent, textDecoration = TextDecoration.Underline)),
                linkInteractionListener = { onLinkClick(style.target) },
            )
            addLink(link, start, end)
        } else {
            addStyle(style.composeStyle(), start, end)
        }
    }
}

private fun ReaderInlineStyle.composeStyle(): SpanStyle = when (this) {
    ReaderInlineStyle.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
    ReaderInlineStyle.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
    ReaderInlineStyle.Underline -> SpanStyle(textDecoration = TextDecoration.Underline)
    ReaderInlineStyle.Strike -> SpanStyle(textDecoration = TextDecoration.LineThrough)
    ReaderInlineStyle.Super -> SpanStyle(baselineShift = BaselineShift.Superscript)
    ReaderInlineStyle.Sub -> SpanStyle(baselineShift = BaselineShift.Subscript)
    ReaderInlineStyle.Code -> SpanStyle(fontFamily = FontFamily.Monospace)
    is ReaderInlineStyle.Language -> SpanStyle(localeList = LocaleList(Locale(tag)))
    is ReaderInlineStyle.Link -> SpanStyle()
}

private fun inlineImageId(offset: Int) = "chapter-image-$offset"
