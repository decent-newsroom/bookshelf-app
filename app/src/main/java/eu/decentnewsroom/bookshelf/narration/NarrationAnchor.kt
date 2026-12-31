package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import kotlinx.serialization.Serializable

internal val ReaderPublicationId.narrationKey: String
    get() = when (this) {
        is ReaderPublicationId.Nostr -> "nostr/$coordinate"
        is ReaderPublicationId.LocalEpub -> "epub/$sha256"
    }

/** Exclusive UTF-16 offsets in the reader projection. Context is private to the device. */
@Serializable
internal data class NarrationAnchor(
    val publicationKey: String,
    val occurrence: String,
    val revision: String,
    val blockId: String,
    val start: Int,
    val end: Int,
    val context: String,
) {
    fun matches(publication: ReaderPublicationId, key: String) =
        publicationKey == publication.narrationKey && occurrence == key && start >= 0 && end > start

    override fun toString() = "NarrationAnchor(start=$start, end=$end)"
}

internal fun narrationAnchor(chapter: NarrationChapter, segment: NarrationSegment): NarrationAnchor {
    val sample = segment.spokenText.take(80).dropLastWhile { it.isHighSurrogate() }
    return NarrationAnchor(
        chapter.publication.narrationKey, chapter.occurrence, chapter.revision, segment.blockId,
        segment.sourceStart, segment.sourceEnd, sample,
    )
}

/** A revision can change block numbering. Require a unique match within the original occurrence. */
internal fun NarrationAnchor.resolveOffset(
    publication: ReaderPublicationId,
    key: String,
    currentRevision: String,
    blocks: () -> List<NarratableBlock>,
): Int? {
    if (!matches(publication, key)) return null
    if (revision == currentRevision) return start
    if (context.isBlank()) return null
    var found: Int? = null
    for (block in blocks()) {
        val offset = block.text.indexOf(context)
        if (offset < 0) continue
        if (found != null || block.text.indexOf(context, offset + 1) >= 0) return null
        found = block.sourceStart + offset
    }
    return found
}

/** Start with the containing passage, or the next spoken passage for an omitted region. */
internal fun narrationStartIndex(chapter: NarrationChapter, segments: List<NarrationSegment>): Int {
    if (segments.isEmpty()) return 0
    val offset = chapter.startAnchor?.resolveOffset(chapter.publication, chapter.occurrence, chapter.revision) {
        when {
            chapter.document != null -> NarrationTextExtractor.fromDocument(chapter.document)
            chapter.html != null -> NarrationTextExtractor.fromHtml(chapter.html)
            else -> emptyList()
        }
    } ?: chapter.startOffset ?: return 0
    return segments.indexOfFirst { it.sourceEnd > offset }.takeIf { it >= 0 } ?: segments.lastIndex
}
