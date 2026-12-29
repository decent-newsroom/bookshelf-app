package eu.decentnewsroom.bookshelf.data.epub

import eu.decentnewsroom.bookshelf.data.rendering.MaxNativeTableColumns
import eu.decentnewsroom.bookshelf.data.rendering.MaxNativeTableRows
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.select.NodeVisitor
import java.io.FilterInputStream
import java.io.IOException

internal const val MAX_EPUB_DOCUMENT_BYTES = 4 * 1024 * 1024
internal const val MAX_EPUB_DOM_DEPTH = 96
internal const val MAX_EPUB_DOM_NODES = 60_000
internal const val MAX_EPUB_BLOCKS = 12_000
private const val MAX_STYLESHEETS = 12
private const val MAX_ATTRIBUTE_CHARS = 2048
private const val MAX_ALT_CHARS = 4096

internal class EpubDocumentException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Converts inert XHTML to the small semantic vocabulary understood by the shared parser. */
internal suspend fun normalizeEpubXhtml(
    bytes: ByteArray,
    documentPath: String,
    localLink: (String) -> EpubReference?,
    imageAllowed: (String) -> Boolean,
    loadStyle: suspend (String) -> ByteArray? = { null },
    checkActive: () -> Unit = {},
): Element {
    val document = parseEpubMarkup(bytes, MAX_EPUB_DOCUMENT_BYTES, Parser.htmlParser(), checkActive)
    val styles = EpubSemanticStyles()
    var linkedStyles = 0
    for (element in document.select("style, link")) {
        checkActive()
        if (element.attr("media").trim().lowercase() !in setOf("", "all", "screen")) continue
        if (element.normalName() == "style") {
            if (element.attr("type").lowercase() in setOf("", "text/css")) {
                styles.add(element.data().ifEmpty { element.wholeText() }, checkActive)
            }
        } else if (linkedStyles < MAX_STYLESHEETS &&
            element.attr("rel").split(HTML_WHITESPACE).any { it.equals("stylesheet", ignoreCase = true) }
        ) {
            linkedStyles++
            val href = element.attr("href").takeIf { it.length <= MAX_ATTRIBUTE_CHARS } ?: continue
            loadStyle(href)?.let { styles.add(it.toString(Charsets.UTF_8), checkActive) }
        }
    }

    val body = document.body()
    val root = document.getElementsByTag("html").first()
    for (attribute in listOf("lang", "xml:lang", "dir")) {
        if (!body.hasAttr(attribute)) root?.attr(attribute)?.takeIf(String::isNotBlank)?.let { body.attr(attribute, it) }
    }
    val retainedFragments = mutableSetOf<String>()
    body.getElementsByTag("a").forEach { link ->
        checkActive()
        val href = link.attr("href").takeIf { it.length <= MAX_ATTRIBUTE_CHARS } ?: return@forEach
        localLink(href)?.takeIf { it.path == documentPath }?.fragment?.let(retainedFragments::add)
    }
    val notes = mutableSetOf<Element>()
    val retainedAncestors = mutableSetOf<Element>()
    body.traverse(object : NodeVisitor {
        override fun head(node: Node, depth: Int) {
            checkActive()
            val element = node as? Element ?: return
            if (element.id() in retainedFragments || element.attr("name") in retainedFragments || element.isNote()) {
                notes.add(element)
                // Once marked, the rest of this chain has already been visited.
                var parent = element.parent()
                while (parent != null && retainedAncestors.add(parent)) parent = parent.parent()
            }
        }
    })
    Normalizer(styles, localLink, imageAllowed, notes, retainedAncestors, checkActive).read(body, "body")
    // The derivative uses XML serialization so reopening does not reapply HTML's
    // whitespace or implied-element rules to the already-normalized tree.
    document.outputSettings().syntax(Document.OutputSettings.Syntax.xml).escapeMode(Entities.EscapeMode.xhtml)
    return body
}

internal fun parseEpubDerivative(bytes: ByteArray, checkActive: () -> Unit): Element =
    parseEpubMarkup(bytes, MAX_EPUB_NORMALIZED_BYTES, Parser.xmlParser(), checkActive).selectFirst("body")
        ?: throw EpubDocumentException("The saved EPUB section could not be read.")

private fun parseEpubMarkup(bytes: ByteArray, byteLimit: Int, parser: Parser, checkActive: () -> Unit): Document {
    if (bytes.size > byteLimit) throw EpubDocumentException("This EPUB section exceeds the document size limit.")
    // Bound the number of potential markup tokens before allocating the DOM. Count actual
    // nodes below too, because parsing may synthesize elements or split text into more nodes.
    var tags = 0
    bytes.forEachIndexed { index, byte ->
        if (index % 8192 == 0) checkActive()
        if (byte == '<'.code.toByte() && ++tags > MAX_EPUB_DOM_NODES * 2) throw complexDocument()
    }
    val input = object : FilterInputStream(bytes.inputStream()) {
        override fun read(): Int {
            checkActive()
            return super.read()
        }

        override fun read(buffer: ByteArray, offset: Int, count: Int): Int {
            checkActive()
            return super.read(buffer, offset, count)
        }
    }
    val document = try {
        input.use {
            // Set the parser's own ceiling above our accepted depth so clipped subtrees
            // cannot be silently returned as supported documents.
            Jsoup.parse(it, null, "", parser.setMaxDepth(MAX_EPUB_DOM_DEPTH + 8))
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: IOException) {
        throw EpubDocumentException("This EPUB section could not be read.", failure)
    }
    var nodes = 0
    document.traverse(object : NodeVisitor {
        override fun head(node: Node, depth: Int) {
            if (++nodes > MAX_EPUB_DOM_NODES || depth > MAX_EPUB_DOM_DEPTH) throw complexDocument()
            if (nodes % 256 == 0) checkActive()
        }
    })
    document.outputSettings().prettyPrint(false)
    return document
}

private class Normalizer(
    private val styles: EpubSemanticStyles,
    private val localLink: (String) -> EpubReference?,
    private val imageAllowed: (String) -> Boolean,
    private val notes: Set<Element>,
    private val retainedAncestors: Set<Element>,
    private val checkActive: () -> Unit,
) {
    private var blocks = 0

    fun read(element: Element, key: String, inheritedHidden: Boolean = false, inVerse: Boolean = false) {
        checkActive()
        val sourceTag = element.normalName()
        val svgWrapper = sourceTag.substringAfterLast(':') == "svg"
        if (!svgWrapper && sourceTag.substringAfterLast(':') in DISCARDED_ELEMENTS) {
            element.remove()
            return
        }
        val hints = styles.forElement(element)
        val hidden = (inheritedHidden || element.hasAttr("hidden") ||
            element.attr("aria-hidden") == "true" || hints["display"] == "none" ||
            hints["visibility"] in setOf("hidden", "collapse")) && element !in notes
        if (sourceTag != "body" && hidden && element !in retainedAncestors) {
            element.remove()
            return
        }
        if (svgWrapper && !unwrapRasterImage(element)) {
            element.remove()
            return
        }
        val tag = element.normalName()
        val classes = element.attr("class").takeIf { it.length <= MAX_ATTRIBUTE_CHARS }
            ?.lowercase()?.split(HTML_WHITESPACE).orEmpty()
        val types = element.epubTypes()
        val verse = inVerse || classes.any(VERSE_CLASSES::contains) || types.any(VERSE_CLASSES::contains)
        val verseLine = verse && tag in setOf("p", "pre", "div", "li") &&
            element.children().none { it.normalName() in BLOCK_ELEMENTS }
        val attribution = tag in setOf("p", "div", "footer") && classes.any(ATTRIBUTION_CLASSES::contains)
        val quote = tag in setOf("p", "div", "section", "aside") &&
            (classes.any(QUOTE_CLASSES::contains) || types.any(QUOTE_CLASSES::contains))
        val sourceId = element.attr("id").takeIf(::safeAttribute)
        val name = element.attr("name").takeIf { tag == "a" && safeAttribute(it) }
        val language = element.attr("lang").ifBlank { element.attr("xml:lang") }.takeIf(::safeAttribute)
        val direction = element.attr("dir").lowercase().takeIf { it in DIRECTIONS }
        val href = element.attr("href").takeIf { tag == "a" && safeAttribute(it) &&
            (localLink(it) != null || it.startsWith("https://", ignoreCase = true)) }
        val image = element.attr("src").takeIf { tag == "img" && safeAttribute(it) && imageAllowed(it) }
        val alt = if (tag == "img") element.attr("alt").take(MAX_ALT_CHARS) else null
        val alignment = hints["text-align"] ?: element.attr("align").lowercase()
            .takeIf { it in EpubSemanticStyles.ALIGNMENTS } ?: "center".takeIf { classes.any(SCENE_CLASSES::contains) }
        val start = element.attr("start").toIntOrNull()?.takeIf { tag == "ol" }
        val reversed = tag == "ol" && element.hasAttr("reversed")
        val itemNumber = element.attr("value").toIntOrNull()?.takeIf { tag == "li" }
        val rowSpan = span(element, "rowspan", allowZero = true)
        val colSpan = span(element, "colspan")
        val oversizedTable = tag == "table" && tableTooLarge(element)
        val isBlock = tag in BLOCK_ELEMENTS || hints["display"] == "block" ||
            (tag !in SEMANTIC_ELEMENTS && element.children().any { it.normalName() in BLOCK_ELEMENTS })
        if (isBlock && ++blocks > MAX_EPUB_BLOCKS) throw complexDocument()

        element.clearAttributes()
        sourceId?.let { element.attr("id", it) }
        name?.let { element.attr("name", it) }
        language?.let { element.attr("lang", it) }
        direction?.let { element.attr("dir", it) }
        alignment?.let { element.attr("data-reader-align", it) }
        href?.let { element.attr("href", it) }
        if (tag == "img") {
            element.attr("src", image.orEmpty())
            element.attr("alt", alt.orEmpty())
        }
        if (tag in TABLE_CELLS) {
            if (rowSpan != 1) element.attr("rowspan", rowSpan.toString())
            if (colSpan != 1) element.attr("colspan", colSpan.toString())
        }
        if (oversizedTable) element.attr("data-reader-table-sequential", "true")
        start?.let { element.attr("start", it.toString()) }
        if (reversed) element.attr("reversed", "")
        itemNumber?.let { element.attr("value", it.toString()) }
        if (attribution) element.attr("data-reader-attribution", "true")
        if (verseLine) element.attr("data-reader-verse", "true")
        when (hints["white-space"]) {
            "normal", "nowrap" -> element.attr("data-reader-space", "collapse")
            "pre-line" -> element.attr("data-reader-space", "lines")
            "pre", "pre-wrap", "break-spaces" -> element.attr("data-reader-space", "preserve")
            else -> if (tag == "pre" || verseLine) element.attr("data-reader-space", "preserve")
        }
        if (verseLine && hints.entries.any { (property, value) -> property in INDENT_PROPERTIES && value != "0" }) {
            element.attr("data-reader-indent", "2")
        }
        hints["font-weight"]?.let {
            element.attr("data-reader-weight", if (it in BOLD_VALUES) "bold" else "normal")
        }
        hints["font-style"]?.let {
            element.attr("data-reader-font", if (it == "normal") "normal" else "italic")
        }
        hints["vertical-align"]?.let { element.attr("data-reader-baseline", it) }
        element.attr("data-reader-key", key)
        var elementIndex = 0
        var child = if (element.childNodeSize() == 0) null else element.childNode(0)
        while (child != null) {
            val next = child.nextSibling()
            when (child) {
                is Element -> read(child, "$key/${elementIndex++}", hidden, verse)
                is TextNode -> if (hidden) child.remove()
                else -> child.remove()
            }
            child = next
        }
        if (quote) element.tagName("blockquote")
        if (tag !in SEMANTIC_ELEMENTS) {
            if (isBlock || sourceId != null || language != null || direction != null || hints.isNotEmpty()) {
                element.tagName(if (isBlock) "div" else "span")
            } else {
                element.unwrap()
            }
        }
    }

    /** EPUB cover pages often use an SVG viewport around a single manifest raster image. */
    private fun unwrapRasterImage(svg: Element): Boolean {
        val children = svg.children()
        val raster = children.singleOrNull { it.normalName().substringAfterLast(':') in setOf("image", "img") }
            ?: return false
        if (children.any { it !== raster && it.normalName().substringAfterLast(':') !in setOf("title", "desc") }) return false
        val href = raster.attr("href").ifBlank { raster.attr("xlink:href") }.ifBlank { raster.attr("src") }
        if (!safeAttribute(href) || !imageAllowed(href)) return false
        val alt = svg.attr("aria-label").ifBlank { raster.attr("aria-label") }.ifBlank {
            children.firstOrNull { it.normalName().substringAfterLast(':') == "title" }?.text().orEmpty()
        }.ifBlank { raster.attr("alt") }
        svg.empty().tagName("img").attr("src", href).attr("alt", alt.take(MAX_ALT_CHARS))
        return true
    }

    private fun tableTooLarge(table: Element): Boolean {
        val rows = tableRows(table)
        if (rows.size > MaxNativeTableRows) return true
        val occupied = IntArray(MaxNativeTableColumns)
        for ((rowIndex, row) in rows.withIndex()) {
            var column = 0
            for (cell in row.children().filter { it.normalName() in TABLE_CELLS }) {
                while (column < occupied.size && occupied[column] > rowIndex) column++
                val width = span(cell, "colspan")
                val height = span(cell, "rowspan", allowZero = true)
                if (width > occupied.size - column || height > MaxNativeTableRows) return true
                val end = column + width
                while (column < end) {
                    if (occupied[column] > rowIndex) return true
                    occupied[column++] = if (height == 0) rows.size else rowIndex + height
                }
            }
        }
        return false
    }
}

private fun tableRows(table: Element): List<Element> = table.children().flatMap {
    when (it.normalName()) {
        "tr" -> listOf(it)
        in TABLE_GROUPS -> it.children().filter { child -> child.normalName() == "tr" }
        else -> emptyList()
    }
}

private fun span(element: Element, name: String, allowZero: Boolean = false): Int {
    val value = element.attr(name)
    return value.toIntOrNull()?.coerceAtLeast(if (allowZero) 0 else 1)
        ?: if (value.length > 9 && value.all(Char::isDigit)) Int.MAX_VALUE else 1
}

private fun Element.epubTypes(): List<String> = attr("epub:type").takeIf { it.length <= MAX_ATTRIBUTE_CHARS }
    ?.lowercase()?.split(HTML_WHITESPACE).orEmpty()

private fun Element.isNote(): Boolean = epubTypes().any(NOTE_TYPES::contains) ||
    attr("role").removePrefix("doc-").lowercase() in NOTE_TYPES

private fun safeAttribute(value: String): Boolean =
    value.length in 1..MAX_ATTRIBUTE_CHARS && value.none { it.isISOControl() }

private fun complexDocument() = EpubDocumentException("This EPUB section exceeds the document complexity limit.")

private val HTML_WHITESPACE = Regex("[ \\t\\n\\r\\u000c]+")
private val DIRECTIONS = setOf("ltr", "rtl", "auto")
private val NOTE_TYPES = setOf("footnote", "footnotes", "endnote", "endnotes", "rearnote", "rearnotes", "note")
private val VERSE_CLASSES = setOf("verse", "verseblock", "poem", "poetry", "stanza", "epigraph-verse")
private val ATTRIBUTION_CLASSES = setOf("attribution", "epigraph-attribution", "quote-attribution")
private val QUOTE_CLASSES = setOf("blockquote", "epigraph", "pullquote")
private val SCENE_CLASSES = setOf("scene-break", "scenebreak", "ornament")
private val BOLD_VALUES = setOf("bold", "bolder", "600", "700", "800", "900")
private val INDENT_PROPERTIES = setOf("margin-left", "margin-inline-start", "padding-inline-start", "text-indent")
private val TABLE_CELLS = setOf("td", "th")
private val TABLE_GROUPS = setOf("thead", "tbody", "tfoot")
private val DISCARDED_ELEMENTS = setOf(
    "script", "style", "link", "base", "meta", "title", "form", "input", "select", "option", "textarea",
    "button", "iframe", "frame", "frameset", "object", "embed", "applet", "portal", "svg", "math",
    "canvas", "source", "track", "audio", "video", "noscript", "template", "col", "colgroup",
)
private val BLOCK_ELEMENTS = setOf(
    "address", "article", "aside", "blockquote", "caption", "dd", "div", "dl", "dt", "figcaption",
    "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "li", "main", "nav", "ol",
    "p", "pre", "section", "table", "td", "th", "tr", "ul",
)
private val SEMANTIC_ELEMENTS = BLOCK_ELEMENTS + TABLE_GROUPS + setOf(
    "body", "a", "abbr", "b", "bdi", "bdo", "br", "cite", "code", "del", "dfn", "em", "i", "img",
    "ins", "kbd", "mark", "q", "ruby", "rp", "rt", "s", "samp", "small", "span", "strike", "strong",
    "sub", "sup", "time", "tt", "u", "var", "wbr",
)
