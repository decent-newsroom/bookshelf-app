package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.epub.EpubOutlineEntry
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterBlock
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument

/** Contents aliases share a body. The last visible destination is active, along with its ancestors. */
internal fun activeEpubContentsKey(
    entries: List<EpubOutlineEntry>,
    document: ReaderChapterDocument?,
    offset: Int,
): String? {
    var best: EpubOutlineEntry? = null
    var bestOffset = -1
    for (entry in entries) {
        val target = entry.target ?: continue
        val fragment = target.fragment
        val destination = if (fragment == null) 0 else document?.anchors?.get(fragment)?.textOffset ?: continue
        if (destination <= offset &&
            (destination > bestOffset || (destination == bestOffset && entry.depth > (best?.depth ?: -1)))
        ) {
            best = entry
            bestOffset = destination
        }
    }
    return best?.key ?: entries.firstOrNull()?.key
}

internal fun epubBlockForPosition(
    document: ReaderChapterDocument,
    offset: Int,
    fragmentBlock: String?,
    savedBlock: String?,
): ReaderChapterBlock? {
    val blocks = document.blocks
    fragmentBlock?.let { key -> blocks.firstOrNull { it.key == key } }?.let { return it }
    savedBlock?.let { key ->
        blocks.firstOrNull { it.key == key && offset in it.start..(it.start + it.part.anchorText.length) }
    }?.let { return it }
    return if (offset == 0) blocks.firstOrNull() else blocks.lastOrNull { it.start <= offset }
}
