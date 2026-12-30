package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.rendering.ChapterBlockKind
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterPart
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterText
import eu.decentnewsroom.bookshelf.data.rendering.ReaderInlineStyle
import eu.decentnewsroom.bookshelf.data.rendering.ReaderStyledText
import eu.decentnewsroom.bookshelf.data.rendering.parseLegacyChapterContent

internal enum class NarratableBlockType { Paragraph, Heading, Quote, Attribution, Verse, ListItem, Caption }

/** A contiguous slice of the reader's UTF-16 projection, with an exclusive end. */
internal data class NarratableBlock(
    val blockId: String,
    val text: String,
    val sourceStart: Int,
    val type: NarratableBlockType,
) {
    val sourceEnd get() = sourceStart + text.length
}

internal object NarrationTextExtractor {
    fun fromHtml(html: String): List<NarratableBlock> =
        fromParts(parseLegacyChapterContent(html, NarrationHtmlAnnotations))

    fun fromParts(parts: List<ReaderChapterPart>): List<NarratableBlock> = buildList {
        var offset = 0
        parts.forEachIndexed { index, part ->
            collectPart("html-$index", offset, part)
            offset += part.anchorText.length
        }
    }

    fun fromDocument(document: ReaderChapterDocument): List<NarratableBlock> = buildList {
        document.blocks.forEach { block ->
            if (!block.inTable) collectPart(block.key, block.start, block.part)
        }
    }

    private fun MutableList<NarratableBlock>.collectPart(
        key: String,
        start: Int,
        part: ReaderChapterPart,
        type: NarratableBlockType = NarratableBlockType.Paragraph,
    ) {
        when (part) {
            is ReaderChapterPart.Text -> collectText(
                key, start, part.text, if (part.headingLevel != null) NarratableBlockType.Heading else type,
            )
            is ReaderChapterPart.Figure -> part.caption?.let {
                collectText(key, start + part.captionStart, it, NarratableBlockType.Caption)
            }
            is ReaderChapterPart.Verbatim -> if (part.isVerse) {
                collectText(key, start, part.text, NarratableBlockType.Verse)
            }
            is ReaderChapterPart.Block -> {
                val nested = when (part.kind) {
                    ChapterBlockKind.Quote -> NarratableBlockType.Quote
                    ChapterBlockKind.Attribution -> NarratableBlockType.Attribution
                    ChapterBlockKind.ListItem, ChapterBlockKind.Callout -> NarratableBlockType.ListItem
                    else -> type
                }
                var offset = start + part.projectedPrefix.length
                part.parts.forEach { child ->
                    collectPart(key, offset, child, nested)
                    offset += child.anchorText.length
                }
            }
            // Segments never span separate parts, retaining a boundary at scene breaks.
            ReaderChapterPart.Divider, is ReaderChapterPart.Audio, is ReaderChapterPart.Table -> Unit
        }
    }

    private fun MutableList<NarratableBlock>.collectText(
        key: String,
        start: Int,
        content: ReaderChapterText,
        type: NarratableBlockType,
    ) {
        // Split around omitted material instead of rewriting offsets in the spoken text.
        val text = content.text
        val cuts = if (type == NarratableBlockType.Verse) VerseCuts else ProseCuts
        val excluded = cuts.findAll(text).map { it.range }.toMutableList()
        if (content is ReaderStyledText) {
            for (span in content.spans) {
                if (span.style == ReaderInlineStyle.Code) excluded.add(span.start until span.end)
            }
            excluded.sortBy { it.first }
        }

        fun emit(first: Int, end: Int) {
            var left = first
            var right = end
            while (left < right && text[left].isWhitespace()) left++
            while (right > left && text[right - 1].isWhitespace()) right--
            if (left >= right) return
            val slice = text.substring(left, right)
            // A skipped link or inline image can leave only punctuation. Some voices
            // return an empty audio file when asked to synthesize it by itself.
            if (SpeechContent.containsMatchIn(slice)) add(NarratableBlock(key, slice, start + left, type))
        }

        var cursor = 0
        for (range in excluded) {
            emit(cursor, range.first)
            cursor = maxOf(cursor, range.last + 1)
        }
        emit(cursor, text.length)
    }

    // Links already expose their label only. Also omit bare URLs and inline image markers.
    private const val Omitted = """(?:\b(?:[a-z][a-z0-9+.-]{0,20}://|www\.|mailto:|nostr:|data:)[^\s\u00a0\uFFFC]+|\uFFFC+)"""
    private val SpeechContent = Regex("""[\p{L}\p{N}\p{So}]""")
    private val VerseCuts = Regex(Omitted, RegexOption.IGNORE_CASE)
    private val ProseCuts = Regex("""$Omitted|[\r\n]+""", RegexOption.IGNORE_CASE)
}
