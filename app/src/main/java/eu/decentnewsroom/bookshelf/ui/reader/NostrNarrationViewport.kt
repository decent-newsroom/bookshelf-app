package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.narration.NarrationAnchor
import eu.decentnewsroom.bookshelf.narration.NarrationTextExtractor
import eu.decentnewsroom.bookshelf.narration.resolveOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Resolve against the visible edition, which may have changed since playback or Read here. */
@Composable
internal fun rememberNostrNarrationRange(
    sync: ReaderNarration,
    detail: BookDetail,
    navigation: ReaderNavigation,
    list: LazyListState,
    layouts: Map<String, ReaderTextLayouts>,
    positioned: Boolean,
    online: Boolean,
    busy: Boolean,
    load: (Int) -> Unit,
    save: (NarrationAnchor, ReaderObservation) -> Unit,
): Pair<String, IntRange>? {
    val target = sync.target ?: sync.restore
    val anchor = target ?: sync.active ?: return null
    val key = anchor.occurrence
    val item = navigation.listItemForEntry(key)
    val index = item?.let(navigation::chapterAt)
    val chapter = index?.let(detail.chapters::getOrNull)
    val revision = chapter?.id
    val publication = ReaderPublicationId.Nostr(detail.summary.coordinate)
    val readingHere = sync.readingHere
    val restoring = anchor == sync.restore && sync.target == null
    val html = chapter?.renderedHtml
    // A playback prefetch never changes the open reader. Request its normal validated batch
    // once for a missing section, even when several spoken passages go by during the request.
    var requested by remember(key, online, sync.following, readingHere) { mutableStateOf(false) }
    if (item == null || index == null || revision == null || chapter?.available != true || html == null) {
        LaunchedEffect(key, target != null, online, busy, readingHere) {
            if (target == null || restoring || busy) return@LaunchedEffect
            if (index != null && online && !requested) {
                requested = true
                load(index)
            } else {
                sync.unavailable()
            }
        }
        return null
    }

    // If playback outlives a revision, parse the replacement once, only on the worker.
    val revisedBlocks = remember(html) { lazy { NarrationTextExtractor.fromHtml(html) } }
    var range by remember(anchor, revision) { mutableStateOf<IntRange?>(null) }
    LaunchedEffect(anchor, revision, item, html, target, layouts, positioned, readingHere) {
        val offset = if (revision == anchor.revision) {
            anchor.start.takeIf { anchor.matches(publication, key) }
        } else withContext(Dispatchers.Default) {
            anchor.resolveOffset(publication, key, revision) { revisedBlocks.value }
        }
        if (offset == null) {
            // An ambiguous revision must never mark an unrelated line.
            if (target != null && !restoring) sync.unavailable()
            return@LaunchedEffect
        }
        val length = if (revision == anchor.revision) anchor.end - anchor.start else anchor.context.length
        range = offset until offset + length
        if (!positioned || target == null || (target != sync.target && !restoring)) return@LaunchedEffect
        if (!restoring) sync.moving()
        val top = list.revealNarration(item, key, force = readingHere || restoring) {
            layouts[key]?.topForOffset(offset, anchor.context)
        }
        if (target != sync.target || restoring) return@LaunchedEffect
        if (top == null) {
            sync.unavailable()
        } else if (readingHere && sync.readingHere) {
            val current = anchor.copy(revision = revision, start = offset, end = offset + length)
            save(current, ReaderObservation(
                chapterIndex = index,
                scrollOffsetPx = top,
                reachedEnd = false,
                readingActivity = false,
                readerEntryKey = key,
                readerEntryScrollOffsetPx = top,
            ))
            sync.completeRead(anchor)
            sync.restoreReading(current)
        }
    }
    return range?.takeIf { sync.active == anchor }?.let { key to it }
}
