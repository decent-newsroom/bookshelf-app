package eu.decentnewsroom.bookshelf.data.rendering

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

internal const val MaxNormalizedBlocks = 16_384
internal const val MaxNativeTableRows = 32
internal const val MaxNativeTableColumns = 12
private const val MaxBlockCharacters = 4_096

/** Reads the semantic tree supplied by the EPUB normalizer. */
internal fun parseNormalizedChapter(
    body: Element,
    imageSource: (String) -> ChapterImageSource = { ChapterImageSource.Unavailable },
    checkActive: () -> Unit = {},
): ReaderChapterDocument = NormalizedChapterParser(imageSource, checkActive).parse(body)

private data class Chunk(
    val key: String,
    val part: ReaderChapterPart,
    val anchors: Map<String, Int> = emptyMap(),
    val inTable: Boolean = false,
) {
    fun shiftedAnchors(offset: Int) = anchors.mapValues { (_, value) -> value + offset }
    fun withElementAnchors(element: Element): Chunk = copy(
        anchors = element.destinations().associateWith { 0 } + anchors,
    )
}

private class NormalizedChapterParser(
    private val imageSource: (String) -> ChapterImageSource,
    private val checkActive: () -> Unit,
) {
    fun parse(body: Element): ReaderChapterDocument {
        val chunks = standaloneImage(body, "body") ?: flow(body, "body", Context().inherit(body))
        require(chunks.size <= MaxNormalizedBlocks) { "This section has too many reading blocks." }
        val anchors = mutableMapOf<String, ReaderChapterAnchor>()
        val nextReadable = arrayOfNulls<Chunk>(chunks.size)
        var upcoming: Chunk? = null
        for (index in chunks.indices.reversed()) {
            val chunk = chunks[index]
            if (!chunk.part.isAnchorOnly()) upcoming = chunk
            nextReadable[index] = upcoming
        }
        var previous: Chunk? = null
        var start = 0
        val blocks = chunks.mapIndexedNotNull { index, chunk ->
            val destination = nextReadable[index] ?: previous
            chunk.anchors.forEach { (id, offset) ->
                destination?.let { anchors.putIfAbsent(id, ReaderChapterAnchor(it.key, start + offset)) }
            }
            if (chunk.part.isAnchorOnly()) null else {
                previous = chunk
                ReaderChapterBlock(chunk.key, start, chunk.part, chunk.inTable).also { start += chunk.part.anchorText.length }
            }
        }
        body.destinations().forEach { id ->
            blocks.firstOrNull()?.let { anchors.putIfAbsent(id, ReaderChapterAnchor(it.key, 0)) }
        }
        return ReaderChapterDocument(blocks, anchors)
    }

    private fun flow(element: Element, path: String, context: Context): List<Chunk> {
        val chunks = mutableListOf<Chunk>()
        var inline = InlineText(checkActive)
        var inlineOrdinal = 0
        fun flush() {
            if (inline.hasContent) {
                chunks.addAll(inline.split("$path/text${inlineOrdinal++}", context, element.headingLevel()))
            }
            inline = InlineText(checkActive)
        }
        element.childNodes().forEachIndexed { index, node ->
            checkActive()
            if (node is Element && node.isReaderBlock()) {
                flush()
                chunks.addAll(block(node, "$path/$index", context))
            } else {
                readInline(node, context, inline)
            }
            require(chunks.size <= MaxNormalizedBlocks) { "This section has too many reading blocks." }
        }
        flush()
        return chunks
    }

    private fun block(element: Element, sourcePath: String, inherited: Context): List<Chunk> {
        val path = element.attr("data-reader-key").takeIf(String::isNotBlank)?.let { "source/$it" } ?: sourcePath
        val context = inherited.inherit(element)
        val tag = element.normalName()
        val result = when {
            tag == "hr" -> listOf(Chunk(path, ReaderChapterPart.Divider))
            tag == "table" -> table(element, path, context).map { it.copy(inTable = true) }
            tag == "ol" || tag == "ul" -> listItems(element, path, context)
            tag == "figure" -> figure(element, path, context) ?: flow(element, path, context)
            tag == "pre" || (element.hasAttr("data-reader-verse") && element.children().none { it.isReaderBlock() }) -> {
                val inline = InlineText(checkActive)
                element.attr("data-reader-indent").toIntOrNull()?.coerceIn(0, 8)?.let { indent ->
                    inline.append(" ".repeat(indent), context.copy(space = Space.Preserve))
                }
                element.childNodes().forEach { readInline(it, context, inline) }
                inline.split(path, context, null, verbatim = true, verse = element.hasAttr("data-reader-verse"))
            }
            tag == "blockquote" -> flow(element, path, context).map { chunk ->
                chunk.copy(part = ReaderChapterPart.Block(ChapterBlockKind.Quote, listOf(chunk.part)))
            }
            tag == "figcaption" || element.hasAttr("data-reader-attribution") -> flow(element, path, context).map { chunk ->
                chunk.copy(part = ReaderChapterPart.Block(ChapterBlockKind.Attribution, listOf(chunk.part)))
            }
            else -> standaloneImage(element, path) ?: flow(element, path, context)
        }
        if (result.isEmpty()) {
            if (element.destinations().isEmpty()) return emptyList()
            return listOf(Chunk(path, ReaderChapterPart.Text(ReaderStyledText(""))).withElementAnchors(element))
        }
        return result.mapIndexed { index, chunk -> if (index == 0) chunk.withElementAnchors(element) else chunk }
    }

    private fun listItems(element: Element, path: String, context: Context): List<Chunk> {
        val ordered = element.normalName() == "ol"
        val items = element.children().filter { it.normalName() == "li" }
        val reversed = element.hasAttr("reversed")
        var number = element.attr("start").toIntOrNull()?.toLong() ?: if (reversed) items.size.toLong() else 1L
        return items.flatMapIndexed { index, item ->
            checkActive()
            number = item.attr("value").toIntOrNull()?.toLong() ?: number
            val label = if (ordered) "$number." else "•"
            number += if (reversed) -1 else 1
            val itemPath = item.attr("data-reader-key").takeIf(String::isNotBlank)?.let { "source/$it" } ?: "$path/item$index"
            val content = flow(item, itemPath, context.inherit(item)).ifEmpty {
                listOf(Chunk(itemPath, ReaderChapterPart.Text(ReaderStyledText("\n"))))
            }
            content.mapIndexed { line, chunk ->
                val first = line == 0
                val prefix = if (first) "$label " else ""
                val part = ReaderChapterPart.Block(
                    ChapterBlockKind.ListItem, listOf(chunk.part), label.takeIf { first }, prefix,
                )
                val anchors = if (first) item.destinations().associateWith { 0 } else emptyMap()
                chunk.copy(part = part, anchors = anchors + chunk.shiftedAnchors(prefix.length))
            }
        }
    }

    private fun standaloneImage(element: Element, path: String): List<Chunk>? {
        if (element.normalName() !in StandaloneImageContainers) return null
        val image = element.children().singleOrNull() ?: return null
        if (image.normalName() != "img" || element.ownText().isNotBlank()) return null
        return listOf(Chunk(path, ReaderChapterPart.Figure(readImage(image), null, trailingText = "\n\n"))
            .withElementAnchors(image))
    }

    private fun figure(element: Element, path: String, context: Context): List<Chunk>? {
        val children = element.children()
        val image = children.firstOrNull() ?: return null
        val caption = children.getOrNull(1)
        if (image.normalName() != "img" || children.size > 2 || element.ownText().isNotBlank()) return null
        if (caption != null && caption.normalName() != "figcaption") return null
        val text = InlineText(checkActive)
        caption?.let {
            caption.destinations().forEach(text::anchor)
            val style = context.inherit(caption)
            caption.childNodes().forEach { node -> readInline(node, style, text) }
        }
        if (text.length > MaxBlockCharacters) return null
        val part = ReaderChapterPart.Figure(
            readImage(image),
            text.build().takeIf { caption != null },
            captionLeadingText = if (caption == null) "" else "\n",
            trailingText = "\n\n",
            captionImages = text.images,
        )
        return listOf(Chunk(path, part, text.destinations.mapValues { (_, offset) -> offset + part.captionStart })
            .withElementAnchors(image))
    }

    private fun table(element: Element, path: String, context: Context): List<Chunk> {
        val caption = element.children().firstOrNull { it.normalName() == "caption" }?.let {
            flow(it, "$path/caption", context.inherit(it)).let { chunks ->
                chunks.mapIndexed { index, chunk -> if (index == 0) chunk.withElementAnchors(it) else chunk }
            }
        }.orEmpty()
        val rowElements = element.children().flatMap { child ->
            when (child.normalName()) {
                "tr" -> listOf(child)
                "thead", "tbody", "tfoot" -> child.children().filter { it.normalName() == "tr" }
                else -> emptyList()
            }
        }
        val rowCells = rowElements.map { row -> row.children().filter { it.normalName() in CellTags } }
        val oversized = element.hasAttr("data-reader-table-sequential") || rowCells.size > MaxNativeTableRows ||
            rowCells.any { cells -> cells.sumOf { it.attr("colspan").toIntOrNull()?.coerceIn(1, 1000) ?: 1 } > MaxNativeTableColumns } ||
            element.wholeText().length > MaxBlockCharacters
        val rows = rowCells.mapIndexed { rowIndex, cells ->
            val row = rowElements[rowIndex]
            cells.mapIndexed { column, cell ->
                checkActive()
                val cellPath = "$path/row$rowIndex/cell$column"
                val cellFlow = flow(cell, cellPath, context.inherit(row).inherit(cell)).ifEmpty {
                    listOf(Chunk(cellPath, ReaderChapterPart.Text(ReaderStyledText(""))))
                }
                val header = cell.normalName() == "th"
                val chunks = cellFlow.mapIndexed { index, chunk ->
                    val content = if (index == cellFlow.lastIndex) chunk.withoutFinalSyntheticBreak() else chunk
                    val styled = if (header) content.copy(part = content.part.withTableHeader()) else content
                    if (index != 0) styled else styled.withElementAnchors(cell).let {
                        if (column == 0) it.withElementAnchors(row) else it
                    }
                }
                val data = ChapterTableCell(
                    parts = chunks.map(Chunk::part),
                    isHeader = header,
                    columns = cell.attr("colspan").toIntOrNull()?.coerceIn(1, MaxNativeTableColumns) ?: 1,
                    rows = cell.attr("rowspan").toIntOrNull()?.coerceIn(0, MaxNativeTableRows) ?: 1,
                )
                data to chunks
            }
        }.filter { it.isNotEmpty() }
        if (rows.isEmpty()) return caption
        if (oversized) {
            return caption + rows.flatMap { row -> row.flatMap { (cell, chunks) ->
                chunks.mapIndexed { index, chunk ->
                    val last = index == chunks.lastIndex
                    if (!last) chunk else chunk.copy(part = ReaderChapterPart.Table(
                        emptyList(), listOf(listOf(cell.copy(parts = listOf(chunk.part)))), sequential = true,
                    ))
                }
            } }
        }
        val anchors = mutableMapOf<String, Int>()
        var offset = 0
        fun append(chunks: List<Chunk>) = chunks.forEach { chunk ->
            chunk.shiftedAnchors(offset).forEach { (id, start) -> anchors.putIfAbsent(id, start) }
            offset += chunk.part.anchorText.length
        }
        append(caption)
        rows.forEach { row -> row.forEach { (_, chunks) ->
            append(chunks)
            offset++
        } }
        return listOf(Chunk(path, ReaderChapterPart.Table(caption.map(Chunk::part), rows.map { row -> row.map { it.first } }), anchors))
    }

    private fun readInline(node: Node, context: Context, target: InlineText) {
        checkActive()
        when (node) {
            is TextNode -> target.append(node.wholeText, context)
            is Element -> {
                val tag = node.normalName()
                if (tag in DroppedTags) return
                val style = context.inherit(node)
                node.destinations().forEach(target::anchor)
                when (tag) {
                    "br" -> target.lineBreak(style)
                    "img" -> target.image(readImage(node), style)
                    else -> {
                        node.childNodes().forEach { readInline(it, style, target) }
                        if (node.isReaderBlock()) target.lineBreak(style)
                    }
                }
            }
        }
    }

    private fun readImage(element: Element): ChapterImage {
        val reference = imageSource(element.attr("src"))
        return ChapterImage(reference.takeIf { it is ChapterImageSource.Local } ?: ChapterImageSource.Unavailable, element.attr("alt"))
    }
}

private enum class Space { Collapse, Lines, Preserve }

private data class Context(
    val styles: List<ReaderInlineStyle> = emptyList(),
    val space: Space = Space.Collapse,
    val alignment: ChapterTextAlignment? = null,
    val direction: ChapterTextDirection? = null,
) {
    fun inherit(element: Element): Context {
        val name = element.normalName()
        val styles = styles.toMutableList()
        fun set(style: ReaderInlineStyle, on: Boolean) {
            styles.remove(style)
            if (on) styles.add(style)
        }
        when (name) {
            "b", "strong", "dt" -> set(ReaderInlineStyle.Bold, true)
            "em", "i", "cite", "dfn", "var" -> set(ReaderInlineStyle.Italic, true)
            "u", "ins" -> set(ReaderInlineStyle.Underline, true)
            "s", "strike", "del" -> set(ReaderInlineStyle.Strike, true)
            "code", "kbd", "samp", "tt" -> set(ReaderInlineStyle.Code, true)
        }
        when (element.attr("data-reader-weight")) {
            "bold" -> set(ReaderInlineStyle.Bold, true)
            "normal" -> set(ReaderInlineStyle.Bold, false)
        }
        when (element.attr("data-reader-font")) {
            "italic" -> set(ReaderInlineStyle.Italic, true)
            "normal" -> set(ReaderInlineStyle.Italic, false)
        }
        val baseline = element.attr("data-reader-baseline").ifBlank { name }
        if (baseline == "super" || baseline == "sup" || baseline == "sub" || baseline == "baseline") {
            styles.removeAll { it == ReaderInlineStyle.Super || it == ReaderInlineStyle.Sub }
            if (baseline != "baseline") styles.add(if (baseline == "sub") ReaderInlineStyle.Sub else ReaderInlineStyle.Super)
        }
        if (name == "a") {
            element.attr("href").takeIf(String::isNotBlank)?.let { target ->
                styles.removeAll { it is ReaderInlineStyle.Link }
                styles.add(ReaderInlineStyle.Link(target))
            }
        }
        element.attr("lang").ifBlank { element.attr("xml:lang") }.takeIf(String::isNotBlank)?.let { language ->
            styles.removeAll { it is ReaderInlineStyle.Language }
            styles.add(ReaderInlineStyle.Language(language))
        }
        val whitespace = when (element.attr("data-reader-space")) {
            "preserve" -> Space.Preserve
            "lines" -> Space.Lines
            "collapse" -> Space.Collapse
            else -> if (name == "pre" || element.hasAttr("data-reader-verse")) Space.Preserve else space
        }
        val alignment = when (element.attr("data-reader-align")) {
            "left" -> ChapterTextAlignment.Left
            "right" -> ChapterTextAlignment.Right
            "center" -> ChapterTextAlignment.Center
            "start" -> ChapterTextAlignment.Start
            "end" -> ChapterTextAlignment.End
            "justify" -> ChapterTextAlignment.Justify
            else -> alignment
        }
        val direction = when (element.attr("dir")) {
            "ltr" -> ChapterTextDirection.LeftToRight
            "rtl" -> ChapterTextDirection.RightToLeft
            "auto" -> ChapterTextDirection.Auto
            else -> direction
        }
        return Context(styles, whitespace, alignment, direction)
    }
}

private class InlineText(private val checkActive: () -> Unit) {
    private val text = StringBuilder()
    private var pendingSpace: Context? = null
    private val ranges = mutableMapOf<ReaderInlineStyle, MutableList<ReaderTextSpan>>()
    private val anchorOffsets = mutableMapOf<String, Int>()
    val images = linkedMapOf<Int, ChapterImage>()
    val destinations get() = anchorOffsets.mapValues { (_, offset) -> offset.coerceAtMost(text.length) }
    val length get() = text.length
    val hasContent get() = text.isNotEmpty() || anchorOffsets.isNotEmpty()

    fun anchor(id: String) {
        anchorOffsets.putIfAbsent(id, text.length + if (pendingSpace != null && text.isNotEmpty() && text.last() != '\n') 1 else 0)
    }

    fun append(value: String, context: Context) {
        if (context.space == Space.Preserve) {
            flushSpace()
            add(value, context)
            return
        }
        var start = 0
        value.forEachIndexed { index, char ->
            if (index % MaxBlockCharacters == 0) checkActive()
            if (char !in HtmlWhitespace) return@forEachIndexed
            if (start < index) appendWord(value.substring(start, index), context)
            if (char == '\n' && context.space == Space.Lines) lineBreak(context)
            else pendingSpace = context
            start = index + 1
        }
        if (start < value.length) appendWord(value.substring(start), context)
    }

    fun lineBreak(context: Context) {
        pendingSpace = null
        add("\n", context)
    }

    fun image(image: ChapterImage, context: Context) {
        flushSpace()
        images[text.length] = image
        add("\uFFFC", context)
    }

    fun build(): ReaderStyledText = ReaderStyledText(text.toString(), ranges.values.flatten())

    fun split(
        path: String,
        context: Context,
        heading: Int?,
        verbatim: Boolean = false,
        verse: Boolean = false,
    ): List<Chunk> {
        if (!hasContent) return emptyList()
        val syntheticBreak = text.isNotEmpty() && text.last() != '\n' && !verbatim
        if (syntheticBreak) add("\n", context)
        val content = build()
        val anchors = destinations
        var start = 0
        var ordinal = 0
        return buildList {
            do {
                checkActive()
                // Keep prose together so layout never inserts a line break mid-paragraph.
                // Verbatim text remains bounded as it can contain many preserved lines.
                var end = if (verbatim) (start + MaxBlockCharacters).coerceAtMost(length) else length
                if (end < length) {
                    val whitespace = text.lastIndexOf(' ', end - 1)
                    val newline = text.lastIndexOf('\n', end - 1)
                    val boundary = maxOf(whitespace, newline) + 1
                    if (boundary > start + MaxBlockCharacters / 2) end = boundary
                    if (!content.text.isReaderTextBoundary(end)) end--
                }
                val spans = content.slice(start, end)
                val inlineImages = images.filterKeys { it in start until end }.mapKeys { it.key - start }
                val part = if (verbatim) {
                    val separator = if (end == length && !spans.text.endsWith('\n')) "\n" else ""
                    ReaderChapterPart.Verbatim(spans, verse, inlineImages, context.direction, separator)
                } else {
                    ReaderChapterPart.Text(spans, inlineImages, heading, context.alignment, context.direction, syntheticBreak && end == length)
                }
                val local = anchors.filterValues { it >= start && (it < end || end == length) }
                    .mapValues { (_, offset) -> offset - start }
                add(Chunk("$path/${ordinal++}", part, local))
                start = end
            } while (start < length)
        }
    }

    private fun appendWord(value: String, context: Context) {
        flushSpace()
        add(value, context)
    }

    private fun flushSpace() {
        val style = pendingSpace
        pendingSpace = null
        if (style != null && text.isNotEmpty() && text.last() != '\n') add(" ", style)
    }

    private fun add(value: String, context: Context) {
        if (value.isEmpty()) return
        val start = text.length
        text.append(value)
        context.styles.forEach { style ->
            val spans = ranges.getOrPut(style) { mutableListOf() }
            val previous = spans.lastOrNull()
            if (previous != null && previous.end == start) {
                spans[spans.lastIndex] = previous.copy(end = text.length)
            } else {
                spans += ReaderTextSpan(start, text.length, style)
            }
        }
    }
}

private fun ReaderChapterPart.withTableHeader(): ReaderChapterPart {
    if (this !is ReaderChapterPart.Text || text !is ReaderStyledText || anchorText.isEmpty()) return this
    return copy(text = text.copy(spans = text.spans + ReaderTextSpan(0, anchorText.length, ReaderInlineStyle.Bold)))
}

private fun ReaderChapterPart.isAnchorOnly(): Boolean = this is ReaderChapterPart.Text && anchorText.isEmpty()

private fun Chunk.withoutFinalSyntheticBreak(): Chunk {
    val text = part as? ReaderChapterPart.Text ?: return this
    if (!text.syntheticBreak) return this
    val end = text.anchorText.length - 1
    return copy(part = text.slice(0, end).copy(syntheticBreak = false), anchors = anchors.mapValues { it.value.coerceAtMost(end) })
}

private fun Element.destinations(): List<String> = listOf(attr("id"), if (normalName() == "a") attr("name") else "")
    .filter(String::isNotEmpty)
    .distinct()

private fun Element.headingLevel(): Int? = normalName().takeIf { it.length == 2 && it[0] == 'h' }
    ?.get(1)?.digitToIntOrNull()?.takeIf { it in 1..6 }

private fun Element.isReaderBlock(): Boolean = normalName() in BlockTags

private val HtmlWhitespace = setOf(' ', '\t', '\r', '\n', '\u000C')
private val CellTags = setOf("th", "td")
private val StandaloneImageContainers = setOf("body", "div", "p", "section")
private val BlockTags = setOf(
    "address", "article", "aside", "blockquote", "dd", "div", "dl", "dt", "figure", "figcaption", "footer", "header",
    "h1", "h2", "h3", "h4", "h5", "h6", "hr", "li", "main", "nav", "ol", "p", "pre", "section", "table", "ul",
)
private val DroppedTags = setOf("audio", "video", "script", "style", "iframe", "embed", "object", "form", "input")
