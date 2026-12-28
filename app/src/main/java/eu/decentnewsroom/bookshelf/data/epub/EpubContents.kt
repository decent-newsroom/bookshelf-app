package eu.decentnewsroom.bookshelf.data.epub

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.DataInputStream
import java.io.File
import java.net.URI
import java.util.zip.ZipFile

/** A null href is a non-navigable heading with navigable descendants. */
internal data class EpubTocItem(val title: String, val depth: Int, val href: String?)

private const val MAX_DOCUMENT_BYTES = 2 * 1024 * 1024
private const val MAX_ENTRIES = 10_000
private const val MAX_DEPTH = 32
private const val MAX_TITLE = 512
private const val MAX_HREF = 4096
private val whitespace = Regex("\\s+")
private val tocNames = setOf("toc", "nav", "contents")
private val nestedEntries = setOf("ol", "ul", "navpoint")

internal fun List<EpubTocItem>.hasUsableContents(spineSize: Int): Boolean {
    val targets = asSequence().mapNotNull { it.href }.distinct().take(2).count()
    // A lone "Start" or "Cover" should not obscure the rest of a multi-file book.
    return targets >= if (spineSize > 1) 2 else 1
}

/**
 * Best-effort recovery for an imported book with no usable Readium TOC. Call on IO.
 * The archive supplies labels and fragments only. Every target uses the exact href of
 * a Readium reading-order resource, even when the publisher encoded its path differently.
 */
internal fun recoverEpubContents(file: File, readingOrder: List<String>): List<EpubTocItem> {
    return try {
        ZipFile(file).use { zip ->
            val spine = readingOrder.take(MAX_ENTRIES).mapNotNull { href ->
                val path = archivePath("", href) ?: return@mapNotNull null
                path to href.substringBefore('#')
            }.toMap()
            for ((path, ncx) in zip.navigationDocuments()) {
                val document = zip.document(path, xml = ncx) ?: continue
                val entries = navigationEntries(document, path, spine, ncx)
                if (entries.hasUsableContents(spine.size)) return entries
            }
            zip.spineEntries(spine)
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun ZipFile.navigationDocuments(): List<Pair<String, Boolean>> {
    val packagePath = document("META-INF/container.xml", xml = true)
        ?.getAllElements()?.firstOrNull { it.localTag == "rootfile" }?.attr("full-path") ?: return emptyList()
    val opf = document(packagePath, xml = true)?.getAllElements() ?: return emptyList()
    val items = opf.filter { it.localTag == "item" }
    val toc = opf.firstOrNull { it.localTag == "spine" }?.attr("toc").orEmpty()
    val nav = items.firstOrNull { it.hasToken("properties", "nav") }
    val ncx = items.firstOrNull { toc.isNotBlank() && it.attr("id") == toc }
    val ncxType = "application/x-dtbncx+xml"
    val guide = opf.firstOrNull { it.localTag == "reference" && it.hasToken("type", "toc") }
    return listOfNotNull(
        nav,
        ncx,
        items.firstOrNull { it.attr("media-type") == ncxType || it.attr("href").endsWith(".ncx") },
        guide,
        items.firstOrNull {
            val name = it.attr("href").substringAfterLast('/').substringBefore('.').lowercase()
            name in tocNames && it.attr("media-type").contains("html")
        },
    ).mapNotNull {
        val path = archivePath(packagePath, it.attr("href")) ?: return@mapNotNull null
        path to (it == ncx || it.attr("media-type") == ncxType || path.endsWith(".ncx", ignoreCase = true))
    }.distinct()
}

private fun Element.hasToken(attribute: String, token: String) =
    attr(attribute).split(whitespace).any { it.equals(token, ignoreCase = true) }

private val Element.localTag get() = normalName().substringAfter(':')

private fun navigationEntries(
    document: Document,
    path: String,
    spine: Map<String, String>,
    ncx: Boolean,
): List<EpubTocItem> {
    val root = if (ncx) {
        document.getAllElements().firstOrNull { it.localTag == "navmap" } ?: return emptyList()
    } else {
        val navs = document.select("nav")
        navs.firstOrNull { it.hasToken("epub:type", "toc") || it.hasToken("role", "doc-toc") || it.id() == "toc" }
            ?: navs.firstOrNull { !it.hasAttr("epub:type") && !it.hasAttr("role") }
            ?: if (navs.isEmpty()) document.body() else return emptyList()
    }
    val entries = mutableListOf<EpubTocItem>()
    fun visit(node: Element, depth: Int, nesting: Int) {
        if (nesting >= MAX_DEPTH || entries.size >= MAX_ENTRIES) return
        val label = when (node.localTag) {
            "navpoint" -> node.children().firstOrNull { it.localTag == "navlabel" }
            "li" -> node.children().firstOrNull { it.localTag != "ol" && it.localTag != "ul" }
            "a" -> node
            else -> {
                node.children().forEach { visit(it, depth, nesting + 1) }
                return
            }
        }
        val link = when {
            ncx -> node.children().firstOrNull { it.localTag == "content" }
            label?.localTag == "a" -> label
            else -> label?.selectFirst("a[href]")
        }
        val title = label?.text().orEmpty().ifBlank { label?.attr("aria-label").orEmpty() }
            .ifBlank { label?.selectFirst("img[alt]")?.attr("alt").orEmpty() }.trim().take(MAX_TITLE)
        val raw = link?.attr(if (ncx) "src" else "href").orEmpty().trim()
        val href = archivePath(path, raw)?.let { spine[it] }?.let { base ->
            val fragment = raw.substringAfter('#', "")
            if (fragment.isEmpty()) base else {
                // Preserve existing %-escapes while encoding Unicode and unescaped spaces.
                runCatching { base + URI("#" + fragment.replace(" ", "%20")).toASCIIString() }.getOrNull()
            }
        }
        val index = entries.size
        if (title.isNotEmpty()) entries += EpubTocItem(title, depth, href)
        val childDepth = if (entries.size > index) depth + 1 else depth
        node.children().forEach {
            if (it.localTag in nestedEntries) visit(it, childDepth, nesting + 1)
        }
        if (href == null && title.isNotEmpty() && entries.size == index + 1) entries.removeAt(index)
    }
    visit(root, 0, 0)
    return entries
}

private fun ZipFile.spineEntries(spine: Map<String, String>): List<EpubTocItem> {
    // Sample the start of chapters only, up to 16 MiB total. A book with a cover
    // and one large body document can expose a whole outline through heading anchors.
    val entries = mutableListOf<EpubTocItem>()
    val outline = spine.size <= 4
    val limit = if (outline) MAX_DOCUMENT_BYTES else 32 * 1024
    spine.entries.forEachIndexed { index, (path, href) ->
        val chapter = if (index < 512) document(path, limit = limit) else null
        val headings = chapter?.select("h1, h2, h3, h4, h5, h6, [role=heading]").orEmpty()
        val title = headings.firstOrNull()?.text().orEmpty().ifBlank { chapter?.title().orEmpty() }
        entries += EpubTocItem(title.ifBlank { "Section ${index + 1}" }.take(MAX_TITLE), 0, href)
        if (!outline) return@forEachIndexed
        val remainingFiles = spine.size - index - 1
        for (heading in headings.asSequence().drop(1)) {
            if (entries.size + remainingFiles >= MAX_ENTRIES) break
            val id = heading.id().ifBlank { heading.selectFirst("a[id]")?.id().orEmpty() }
                .ifBlank { heading.parent()?.takeIf { it.normalName() == "section" }?.id().orEmpty() }
            val text = heading.text().take(MAX_TITLE)
            if (id.isBlank() || id.length > MAX_HREF || text.isBlank()) continue
            val fragment = URI(null, null, null, id).toASCIIString()
            entries += EpubTocItem(text, 0, href + fragment)
        }
    }
    // Some converters stamp the same book title on every spine document.
    val counts = entries.groupingBy { it.title }.eachCount()
    return entries.mapIndexed { index, item ->
        if (counts[item.title] == 1) item else item.copy(title = "${item.title} · ${index + 1}")
    }
}

// Jsoup parses only the supplied bytes. No external entities, linked documents or
// publisher scripts are loaded. Tolerate missing namespaces and HTML-style markup.
private fun ZipFile.document(path: String, xml: Boolean = false, limit: Int = MAX_DOCUMENT_BYTES): Document? {
    return try {
        val entry = getEntry(path) ?: return null
        if (entry.isDirectory || entry.size <= 0) return null
        val bytes = ByteArray(minOf(entry.size, limit.toLong()).toInt())
        DataInputStream(getInputStream(entry)).use { it.readFully(bytes) }
        Jsoup.parse(bytes.inputStream(), null, "", if (xml) Parser.xmlParser() else Parser.htmlParser())
    } catch (_: Exception) {
        null
    }
}

private fun archivePath(base: String, href: String): String? {
    if (href.isBlank() || href.length > MAX_HREF) return null
    val uri = runCatching { URI(href.substringBefore('#').substringBefore('?').replace(" ", "%20")) }.getOrNull()
        ?: return null
    if (uri.isAbsolute || uri.rawAuthority != null || uri.path.contains('\\') || ':' in uri.path) return null
    if (uri.path.isEmpty()) return base.takeIf { it.isNotEmpty() }
    val segments = if (uri.path.startsWith('/')) mutableListOf() else base.split('/').dropLast(1).toMutableList()
    for (part in uri.path.split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.lastIndex)
            else -> segments.add(part)
        }
    }
    return segments.joinToString("/").takeIf { it.isNotEmpty() }
}
