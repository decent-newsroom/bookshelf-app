package eu.decentnewsroom.bookshelf.ui.epub

import eu.decentnewsroom.bookshelf.data.epub.EpubTocItem
import eu.decentnewsroom.bookshelf.data.epub.hasUsableContents
import eu.decentnewsroom.bookshelf.data.epub.recoverEpubContents
import org.readium.r2.shared.publication.Href
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.RelativeUrl
import java.io.File
import java.net.URI

internal class EpubReaderContents(val entries: List<EpubTocItem> = emptyList()) {
    private val byResource = entries.indices.groupBy { entries[it].href?.substringBefore('#') }

    fun linkAt(index: Int): Link? {
        val item = entries.getOrNull(index) ?: return null
        val href = item.href?.let { Href(it) } ?: return null
        return Link(href = href, title = item.title)
    }

    fun currentIndex(locator: Locator, previous: Int): Int = currentIndex(
        resource = locator.href.toString().substringBefore('#'),
        fragment = locator.href.fragment ?: locator.locations.fragments.firstOrNull(),
        previous = previous,
    )

    fun currentIndex(resource: String, fragment: String?, previous: Int): Int {
        val matches = byResource[resource] ?: return -1
        matches.singleOrNull()?.let { return it }
        // Readium generally reports the resource without an anchor after a page turn.
        // Keep an explicit jump within that document, but don't guess between siblings.
        if (fragment != null) {
            matches.firstOrNull { index ->
                entries[index].href?.let { URI(it).fragment } == fragment
            }?.let { return it }
        }
        if (previous in matches) return previous
        return matches.firstOrNull { entries[it].href?.contains('#') == false } ?: -1
    }
}

/** Match both published and recovered targets to the exact resources the navigator can open. */
internal fun loadEpubReaderContents(file: File, readingOrder: List<Link>, toc: List<Link>): EpubReaderContents {
    val spine = readingOrder.filter { it.url() is RelativeUrl }.associateBy { it.href.toString().substringBefore('#') }
    val published = buildList<EpubTocItem> {
        fun collect(links: List<Link>, depth: Int, nesting: Int) {
            if (nesting >= 32) return
            for (link in links) {
                val title = link.title.orEmpty().trim()
                if (title.isBlank()) {
                    collect(link.children, depth, nesting + 1)
                    continue
                }
                val href = link.href.toString().takeIf { it.substringBefore('#') in spine }
                val index = size
                add(EpubTocItem(title, depth, href))
                collect(link.children, depth + 1, nesting + 1)
                // Readium uses "#" for a non-navigable division. Only keep it with children.
                if (href == null && size == index + 1) removeAt(index)
            }
        }
        collect(toc, depth = 0, nesting = 0)
    }
    if (published.hasUsableContents(spine.size)) return EpubReaderContents(published)
    val recovered = recoverEpubContents(file, spine.keys.toList())
    return EpubReaderContents(recovered.ifEmpty {
        spine.entries.mapIndexed { index, (href, link) ->
            EpubTocItem(link.title?.takeIf { it.isNotBlank() } ?: "Section ${index + 1}", 0, href)
        }
    })
}
