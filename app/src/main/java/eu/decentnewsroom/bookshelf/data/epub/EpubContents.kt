package eu.decentnewsroom.bookshelf.data.epub

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.parser.Parser
import java.io.FilterInputStream

private const val MAX_NAV_BYTES = 2 * 1024 * 1024
private const val MAX_SAMPLE_BYTES = 32 * 1024
private const val MAX_SAMPLES = 512
private const val MAX_NAV_DEPTH = 32
private const val MAX_DOM_DEPTH = 256
private const val MAX_DOM_NODES = 100_000
private const val MAX_TITLE = 512
private const val NCX_NAMESPACE = "http://www.daisy.org/z3986/2005/ncx/"
private const val EPUB_NAMESPACE = "http://www.idpf.org/2007/ops"
private val whitespace = Regex("\\s+")
private val nestedEntries = setOf("ol", "ul", "navpoint")

internal fun buildEpubOutline(
    spine: List<EpubSpineOccurrence>,
    navigation: List<Pair<String, Boolean>>,
    read: (path: String, limit: Int, sample: Boolean) -> ByteArray,
    checkActive: () -> Unit,
): List<EpubOutlineEntry> {
    val firstByPath = spine.asReversed().associateBy(EpubSpineOccurrence::path)
    var selected = emptyList<EpubOutlineEntry>()
    for ((path, ncx) in navigation) {
        checkActive()
        val document = optionalEpubValue { boundedDocument(read(path, MAX_NAV_BYTES, false), ncx, checkActive) } ?: continue
        val entries = navigationEntries(document, path, firstByPath, ncx, checkActive)
        if (entries.any { it.target != null }) {
            selected = entries
            break
        }
    }

    val covered = selected.mapNotNullTo(mutableSetOf()) { it.target?.occurrence?.key }
    val missing = spine.filterNot { it.key in covered }
    val fallback = spineEntries(missing, spine.size, read, checkActive)
    if (selected.isEmpty()) return fallback.flatten()
    if (fallback.isEmpty()) return selected

    // Place generated sections beside the publisher's top-level groups. Group
    // subtrees stay together even if their links point outside reading order.
    val nextFallback = fallback.iterator()
    var next = nextFallback.next()
    val result = ArrayList<EpubOutlineEntry>(selected.size + fallback.sumOf { it.size })
    val groupStarts = selected.indices.filter { selected[it].depth == 0 } + selected.size
    var pending = true
    for (groupIndex in 0 until groupStarts.lastIndex) {
        checkActive()
        val group = selected.subList(groupStarts[groupIndex], groupStarts[groupIndex + 1])
        val firstOrdinal = group.firstNotNullOfOrNull { it.target?.occurrence?.ordinal }
        while (pending && firstOrdinal != null && checkNotNull(next.first().target).occurrence.ordinal < firstOrdinal) {
            result.addAll(next)
            if (nextFallback.hasNext()) next = nextFallback.next() else pending = false
        }
        result.addAll(group)
    }
    if (pending) result.addAll(next)
    while (nextFallback.hasNext()) result.addAll(nextFallback.next())
    return result
}

private fun Element.hasToken(attribute: String, token: String): Boolean =
    attr(attribute).split(whitespace).any { it.equals(token, ignoreCase = true) }

private val Element.localTag get() = normalName().substringAfter(':')
private val Element.prefix get() = tagName().substringBefore(':', "")

private fun Element.namespace(prefix: String): String {
    val attribute = if (prefix.isEmpty()) "xmlns" else "xmlns:$prefix"
    return generateSequence(this) { it.parent() }.firstOrNull { it.hasAttr(attribute) }?.attr(attribute).orEmpty()
}

private fun Element.epubType(): String? = attributes().firstOrNull {
    it.key.substringAfter(':', "") == "type" &&
        (namespace(it.key.substringBefore(':')) == EPUB_NAMESPACE ||
            it.key == "epub:type" && namespace("epub").isEmpty())
}?.value

private fun navigationEntries(
    document: Document,
    path: String,
    spine: Map<String, EpubSpineOccurrence>,
    ncx: Boolean,
    checkActive: () -> Unit,
): List<EpubOutlineEntry> {
    val root = if (ncx) {
        val ncxRoot = document.children().firstOrNull { it.localTag == "ncx" } ?: return emptyList()
        val namespace = ncxRoot.namespace(ncxRoot.prefix)
        if (namespace.isNotEmpty() && namespace != NCX_NAMESPACE) return emptyList()
        ncxRoot.children().firstOrNull {
            it.localTag == "navmap" && it.namespace(it.prefix) == namespace
        } ?: return emptyList()
    } else {
        val navs = document.select("nav")
        navs.firstOrNull {
            it.epubType()?.split(whitespace)?.any { token -> token.equals("toc", ignoreCase = true) } == true ||
                it.hasToken("role", "doc-toc") || it.id() == "toc"
        }
            ?: navs.firstOrNull { it.epubType() == null && !it.hasAttr("role") }
            ?: if (navs.isEmpty()) document.body() else return emptyList()
    }
    val entries = mutableListOf<EpubOutlineEntry>()
    val ncxNamespace = if (ncx) root.namespace(root.prefix) else ""
    fun Element.matchesNcx(tag: String) = localTag == tag && namespace(prefix) == ncxNamespace

    var serial = 0
    fun visit(node: Element, parentKey: String?, depth: Int, nesting: Int) {
        checkActive()
        if (nesting >= MAX_NAV_DEPTH || entries.size >= EPUB_MAX_ENTRIES) return
        if (ncx && !node.matchesNcx("navmap") && !node.matchesNcx("navpoint")) return
        val label = when (node.localTag) {
            "navpoint" -> node.children().firstOrNull { it.matchesNcx("navlabel") }
            "li" -> node.children().firstOrNull { it.localTag !in setOf("ol", "ul") }
            "a" -> node
            else -> {
                node.children().forEach { visit(it, parentKey, depth, nesting + 1) }
                return
            }
        }
        val link = when {
            ncx -> node.children().firstOrNull { it.matchesNcx("content") }
            label?.localTag == "a" -> label
            else -> label?.selectFirst("a[href]")
        }
        val title = label?.text().orEmpty().ifBlank { node.ownText() }.ifBlank { label?.attr("aria-label").orEmpty() }
            .ifBlank { label?.selectFirst("img[alt]")?.attr("alt").orEmpty() }.trim().take(MAX_TITLE)
        val raw = link?.attr(if (ncx) "src" else "href").orEmpty().trim()
        val target = resolveArchiveReference(path, raw)?.let { reference ->
            spine[reference.path]?.let { EpubTarget(it, reference.fragment) }
        }
        val key = "navigation:$path:${serial++}"
        val outputIndex = entries.size
        val hasLabel = title.isNotEmpty()
        if (hasLabel) entries += EpubOutlineEntry(key, parentKey, depth, title, target)
        for (child in node.children()) {
            if (child.localTag in nestedEntries) {
                if (hasLabel) visit(child, key, depth + 1, nesting + 1)
                else visit(child, parentKey, depth, nesting + 1)
            }
        }
        if (hasLabel && target == null && entries.size == outputIndex + 1) entries.removeAt(outputIndex)
    }
    visit(root, null, 0, 0)
    return entries
}

private fun spineEntries(
    occurrences: List<EpubSpineOccurrence>,
    spineSize: Int,
    read: (String, Int, Boolean) -> ByteArray,
    checkActive: () -> Unit,
): List<List<EpubOutlineEntry>> {
    val sampleHeadings = spineSize <= 4
    val limit = if (sampleHeadings) MAX_NAV_BYTES else MAX_SAMPLE_BYTES
    val documents = mutableMapOf<String, List<Pair<String, String?>>>()
    var remainingHeadings = EPUB_MAX_ENTRIES - occurrences.size
    val groups = occurrences.map { occurrence ->
        checkActive()
        val labels = documents.getOrPut(occurrence.path) {
            if (documents.size >= MAX_SAMPLES) emptyList() else {
                val chapter = optionalEpubValue {
                    boundedDocument(read(occurrence.path, limit, true), false, checkActive)
                }
                val headings = chapter?.select("h1, h2, h3, h4, h5, h6, [role=heading]").orEmpty()
                buildList {
                    add(headings.firstOrNull()?.text().orEmpty().ifBlank { chapter?.title().orEmpty() }.take(MAX_TITLE) to null)
                    if (sampleHeadings) for (heading in headings.asSequence().drop(1).take(EPUB_MAX_ENTRIES)) {
                        checkActive()
                        val id = heading.id().ifBlank {
                            heading.selectFirst("a[id], a[name]")?.let { it.id().ifBlank { it.attr("name") } }.orEmpty()
                        }.ifBlank { heading.parent()?.takeIf { it.normalName() == "section" }?.id().orEmpty() }
                        val label = heading.text().take(MAX_TITLE)
                        if (id.isNotBlank() && id.length <= 4096 && label.isNotBlank()) add(label to id)
                    }
                }
            }
        }
        val section = "section:${occurrence.key}"
        val title = labels.firstOrNull()?.first.orEmpty().ifBlank { "Section ${occurrence.ordinal + 1}" }
        val anchors = labels.asSequence().drop(1).distinctBy { it.second }.take(remainingHeadings).toList()
        remainingHeadings -= anchors.size
        buildList {
            add(EpubOutlineEntry(section, null, 0, title, EpubTarget(occurrence)))
            anchors.forEachIndexed { index, (label, fragment) ->
                add(EpubOutlineEntry("$section:anchor:$index", section, 1, label, EpubTarget(occurrence, fragment)))
            }
        }
    }
    val counts = groups.groupingBy { it.first().title }.eachCount()
    return groups.map { group ->
        val heading = group.first()
        if (counts[heading.title] == 1) group else {
            val number = checkNotNull(heading.target).occurrence.ordinal + 1
            listOf(heading.copy(title = "${heading.title} · $number")) + group.drop(1)
        }
    }
}

// Jsoup only reads the supplied bytes. No external entities, linked documents or
// publisher scripts are loaded. Recovery samples supply labels, never reader text.
private fun boundedDocument(bytes: ByteArray, ncx: Boolean, checkActive: () -> Unit): Document? {
    checkActive()
    var possibleTags = 0
    bytes.forEachIndexed { index, byte ->
        if (index % 8192 == 0) checkActive()
        if (byte == '<'.code.toByte() && ++possibleTags > MAX_DOM_NODES * 2) return null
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
    val parser = if (ncx) Parser.xmlParser() else Parser.htmlParser()
    val document = input.use { Jsoup.parse(it, null, "", parser.setMaxDepth(MAX_DOM_DEPTH + 8)) }
    val pending = ArrayDeque<Pair<Node, Int>>()
    pending.addLast(document to 0)
    var count = 0
    while (pending.isNotEmpty()) {
        checkActive()
        val (node, depth) = pending.removeLast()
        if (++count > MAX_DOM_NODES || depth >= MAX_DOM_DEPTH || pending.size + node.childNodeSize() > MAX_DOM_NODES) return null
        node.childNodes().forEach { pending.addLast(it to depth + 1) }
    }
    return document
}
