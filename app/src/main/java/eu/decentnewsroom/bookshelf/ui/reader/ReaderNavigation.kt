package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.effectiveOutline
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress

internal data class ReaderOutlineEntry(
    val occurrenceKey: String,
    val parentKey: String?,
    val depth: Int,
    val title: String,
    val isDivision: Boolean,
    val chapterIndex: Int? = null,
    val diagnostic: String? = null,
)

internal fun readerActiveOutlineKeys(entries: Map<String, ReaderOutlineEntry>, entryKey: String?): Set<String> {
    val keys = mutableSetOf<String>()
    var node = entryKey?.let(entries::get)
    while (node != null && keys.add(node.occurrenceKey)) node = node.parentKey?.let(entries::get)
    return keys
}

/** A single projection shared by the reader rows, Contents, resume and tracked sections. */
internal class ReaderNavigation(detail: BookDetail) {
    val entries = detail.effectiveOutline().map { node ->
        val chapter = node.chapterIndex?.let { detail.chapters.getOrNull(it) }
        ReaderOutlineEntry(
            node.occurrenceKey,
            node.parentKey,
            node.depth,
            if (node.isDivision) node.title else chapter?.title ?: node.title,
            node.isDivision,
            node.chapterIndex,
            if (chapter?.isDeferred == true) "Load this section to read it." else node.diagnostic ?: when {
                node.isDivision -> null
                chapter == null -> "This section was not loaded on this device."
                !chapter.available -> "This section is unavailable."
                else -> null
            },
        )
    }
    private val entryIndexes = entries.mapIndexed { index, node -> node.occurrenceKey to index + 1 }.toMap()
    private val leafIndexes = entries.mapIndexedNotNull { index, node ->
        node.chapterIndex?.takeIf { it in detail.chapters.indices }?.let { it to index + 1 }
    }.toMap()
    private val nodesByKey = entries.associateBy { it.occurrenceKey }

    fun listItemForChapter(chapterIndex: Int): Int = leafIndexes[chapterIndex] ?: 0
    fun initialListItem(progress: ReadingProgress, explicitChapterIndex: Int?): Int {
        if (explicitChapterIndex != null) return listItemForChapter(explicitChapterIndex)
        listItemForEntry(progress.readerEntryKey)?.let { return it }
        // A first open must show leading Book/Act headings before the first chapter.
        if (!progress.hasStarted && progress.currentChapterIndex == 0 && progress.chapterScrollOffsetPx == 0) {
            return if (entries.isEmpty()) 0 else 1
        }
        return listItemForChapter(progress.currentChapterIndex)
    }
    fun listItemForEntry(key: String?): Int? = key?.let(entryIndexes::get)
    fun entryAt(listItemIndex: Int): ReaderOutlineEntry? = entries.getOrNull(listItemIndex - 1)
    fun chapterAt(listItemIndex: Int): Int? = entryAt(listItemIndex)?.chapterIndex?.takeIf(leafIndexes::containsKey)

    /** A header or division leads into its first section. Never skip an unloaded leaf to read another one. */
    fun listenChapterAt(listItemIndex: Int): Int? {
        if (listItemIndex > entries.size) return entries.lastOrNull { !it.isDivision }?.chapterIndex
        val current = entryAt(listItemIndex) ?: return entries.firstOrNull { !it.isDivision }?.chapterIndex
        if (!current.isDivision) return current.chapterIndex
        return entries.asSequence().drop(listItemIndex).takeWhile { it.depth > current.depth }
            .firstOrNull { !it.isDivision }?.chapterIndex
    }

    fun trackingChapterAt(listItemIndex: Int, reachedEnd: Boolean): Int? =
        if (reachedEnd) leafIndexes.keys.maxOrNull() else chapterAt(listItemIndex)

    fun activeKeys(entryKey: String?): Set<String> = readerActiveOutlineKeys(nodesByKey, entryKey)
}

/** Preserve outline order and occurrence identity while hiding children of collapsed divisions. */
internal fun visibleReaderContents(
    entries: List<ReaderOutlineEntry>,
    expandedKeys: Set<String>,
): List<ReaderOutlineEntry> {
    val allKeys = entries.mapTo(mutableSetOf()) { it.occurrenceKey }
    val visibleKeys = mutableSetOf<String>()
    return entries.filter { node ->
        val parent = node.parentKey
        val visible = parent == null || parent !in allKeys || (parent in visibleKeys && parent in expandedKeys)
        if (visible) visibleKeys += node.occurrenceKey
        visible
    }
}

internal fun expandedReaderContentsForActive(
    entries: List<ReaderOutlineEntry>,
    expandedKeys: Set<String>,
    activeKeys: Set<String>,
): Set<String> = expandedKeys + entries.asSequence()
    .filter { it.isDivision && it.occurrenceKey in activeKeys }
    .map { it.occurrenceKey }
    .toSet()
