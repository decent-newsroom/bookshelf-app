package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.ui.text.AnnotatedString
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.util.UUID

internal fun parseChapterContent(
    html: String,
    annotate: (String) -> AnnotatedString,
): List<ReaderChapterPart> {
    if (!StructuralHtml.containsMatchIn(html)) return parseChapterMedia(html, annotate)
    val document = Jsoup.parse(html, "", Parser.htmlParser().setTrackPosition(true))
    document.outputSettings().prettyPrint(false)
    val body = document.body()
    return ChapterBlockParser(html, annotate).read(0, html.length, body.children())
}

private val StructuralHtml = Regex("""<(?:blockquote|pre|hr|table)\b|\b(?:quoteblock|admonitionblock|callout-list|colist)\b""", RegexOption.IGNORE_CASE)

private class ChapterBlockParser(
    private val source: String,
    private val annotate: (String) -> AnnotatedString,
) {
    private data class LocatedBlock(val start: Int, val end: Int, val part: ReaderChapterPart)

    fun read(start: Int, end: Int, elements: Iterable<Element>): List<ReaderChapterPart> {
        val blocks = buildList { collect(elements, start, end, this) }.sortedBy(LocatedBlock::start)
        if (blocks.isEmpty() || blocks.zipWithNext().any { (first, next) -> first.end > next.start }) {
            return parseChapterMedia(source.substring(start, end), annotate)
        }

        // Keep the surrounding HTML intact so inline links and formatting still reach Compose.
        val marker = "chapter-block-${UUID.randomUUID()}"
        val tagged = buildString {
            var position = start
            blocks.forEach { block ->
                append(source, position, block.start)
                if (block.part == ReaderChapterPart.Divider) append(marker) else append("<div>$marker</div>")
                position = block.end
            }
            append(source, position, end)
        }
        val converted = parseChapterMedia(tagged, annotate)
        val parts = mutableListOf<ReaderChapterPart>()
        var index = 0
        converted.forEach { part ->
            if (part !is ReaderChapterPart.Text) {
                parts.add(part)
                return@forEach
            }
            var position = 0
            var boundary = part.text.indexOf(marker)
            while (boundary >= 0 && index < blocks.size) {
                parts.add(part.copy(text = part.text.subSequence(position, boundary)))
                parts.add(blocks[index++].part)
                position = boundary + marker.length
                boundary = part.text.indexOf(marker, position)
            }
            parts.add(part.copy(text = part.text.subSequence(position, part.text.length)))
        }
        return if (index == blocks.size) parts else parseChapterMedia(source.substring(start, end), annotate)
    }

    private fun collect(elements: Iterable<Element>, start: Int, end: Int, blocks: MutableList<LocatedBlock>) {
        elements.forEach { element ->
            val opening = element.sourceRange()
            val closing = element.endSourceRange()
            val first = opening.startPos()
            val last = if (element.normalName() == "hr") opening.endPos() else closing.endPos()
            val part = if (first >= start && last in (first + 1)..end) readBlock(element) else null
            if (part == null) {
                collect(element.children(), start, end, blocks)
            } else {
                blocks.add(LocatedBlock(first, last, part))
            }
        }
    }

    private fun readBlock(element: Element): ReaderChapterPart? = when {
        element.normalName() == "hr" -> ReaderChapterPart.Divider
        element.normalName() == "pre" -> {
            val verse = element.hasClass("verseblock") || element.parents().any { it.hasClass("verseblock") }
            val text = if (verse && element.childrenSize() > 0) readStyledVerse(element) else AnnotatedString(element.wholeText())
            ReaderChapterPart.Verbatim(text, verse)
        }
        element.hasClass("quoteblock") ||
            (element.normalName() == "blockquote" && element.parent()?.hasClass("quoteblock") != true) ->
            ReaderChapterPart.Block(ChapterBlockKind.Quote, inner(element))
        element.hasClass("attribution") -> ReaderChapterPart.Block(ChapterBlockKind.Attribution, inner(element))
        element.hasClass("admonitionblock") -> {
            val table = element.children().firstOrNull { it.normalName() == "table" }
            val cells = table?.tableRows()?.firstOrNull()?.children()
            val content = cells?.firstOrNull { it.hasClass("content") }
            val icon = cells?.firstOrNull { it.hasClass("icon") }
            val label = icon?.text()?.takeIf(String::isNotBlank)?.lowercase()
                ?: element.classNames().firstOrNull { it in AdmonitionLabels } ?: "note"
            ReaderChapterPart.Block(
                ChapterBlockKind.Admonition, inner(content ?: element), label.replaceFirstChar(Char::titlecase),
            )
        }
        element.hasClass("callout-list") || element.hasClass("colist") -> readCallouts(element)
        element.normalName() == "table" -> readTable(element)
        else -> null
    }

    private fun inner(element: Element): List<ReaderChapterPart> {
        val start = element.sourceRange().endPos()
        val end = element.endSourceRange().startPos()
        return if (start in 0..end && end <= source.length) {
            read(start, end, element.children())
        } else {
            parseChapterMedia(element.html(), annotate)
        }
    }

    private fun readStyledVerse(element: Element): AnnotatedString {
        val original = element.wholeText()
        val used = original.filter { it in PrivateUseCharacters }.toSet()
        val marks = PrivateUseCharacters.asSequence().filterNot(used::contains).take(VerseWhitespace.length).toList()
        if (marks.size != VerseWhitespace.length) return AnnotatedString(original)

        // Encode whitespace one character at a time so Compose can preserve the original annotation offsets.
        val encoded = element.clone()
        encoded.select("br").forEach { it.replaceWith(TextNode("\n")) }
        encoded.nodeStream(TextNode::class.java).forEach { node ->
            node.text(buildString {
                node.getWholeText().forEach { character ->
                    val slot = VerseWhitespace.indexOf(character)
                    append(if (slot < 0) character else marks[slot])
                }
            })
        }
        val styled = annotate(encoded.html())
        val decoded = buildString {
            styled.text.forEach { character ->
                val slot = marks.indexOf(character)
                append(if (slot < 0) character else VerseWhitespace[slot])
            }
        }
        val annotations = mutableListOf<AnnotatedString.Range<AnnotatedString.Annotation>>()
        styled.mapAnnotations { annotation ->
            annotations.add(AnnotatedString.Range(annotation.item, annotation.start, annotation.end, annotation.tag))
            annotation
        }
        return AnnotatedString(decoded, annotations)
    }

    private fun readCallouts(element: Element): ReaderChapterPart? {
        val list = if (element.normalName() == "ol") element else element.children().firstOrNull { it.normalName() == "ol" }
        val rows = element.children().firstOrNull { it.normalName() == "table" }?.tableRows().orEmpty()
        val items = if (list != null) {
            list.children().filter { it.normalName() == "li" }.mapIndexed { index, item ->
                val label = item.attr("data-callout").toIntOrNull()?.toString() ?: (index + 1).toString()
                ReaderChapterPart.Block(ChapterBlockKind.Callout, inner(item), label)
            }
        } else {
            rows.mapIndexedNotNull { index, row ->
                val cells = row.children()
                val content = cells.getOrNull(1) ?: return@mapIndexedNotNull null
                val label = cells.first()?.text().orEmpty().filter(Char::isDigit).ifBlank { (index + 1).toString() }
                ReaderChapterPart.Block(ChapterBlockKind.Callout, inner(content), label)
            }
        }
        if (items.isEmpty()) return null
        return ReaderChapterPart.Block(ChapterBlockKind.CalloutList, items)
    }

    private fun readTable(element: Element): ReaderChapterPart.Table? {
        val rows = element.tableRows().map { row ->
            row.children().filter { it.normalName() in TableCellTags }.map { cell ->
                ChapterTableCell(
                    parts = inner(cell),
                    isHeader = cell.normalName() == "th",
                    columns = cell.attr("colspan").toIntOrNull()?.coerceIn(1, 1000) ?: 1,
                    rows = cell.attr("rowspan").toIntOrNull()?.coerceAtLeast(0) ?: 1,
                )
            }
        }
        if (rows.all { it.isEmpty() }) return null
        val caption = element.children().firstOrNull { it.normalName() == "caption" }?.let(::inner).orEmpty()
        return ReaderChapterPart.Table(caption, rows)
    }

    private fun Element.tableRows(): List<Element> = children().flatMap { element ->
        when (element.normalName()) {
            "tr" -> listOf(element)
            "thead", "tbody", "tfoot" -> element.children().filter { it.normalName() == "tr" }
            else -> emptyList()
        }
    }
}

private val AdmonitionLabels = setOf("note", "tip", "important", "warning", "caution")
private val TableCellTags = setOf("th", "td")
private val PrivateUseCharacters = '\uE000'..'\uF8FF'
private const val VerseWhitespace = " \n\t"
