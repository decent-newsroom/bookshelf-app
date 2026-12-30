package eu.decentnewsroom.bookshelf.data.rendering

internal data class ReaderChapterDocument(
    val blocks: List<ReaderChapterBlock>,
    val anchors: Map<String, ReaderChapterAnchor>,
) {
    val displayedText = blocks.joinToString("") { it.part.anchorText }
    private val fragmentsByOffset by lazy {
        anchors.entries.sortedBy { it.value.textOffset }.distinctBy { it.value.textOffset }
    }

    fun fragmentAt(offset: Int): String? {
        val index = fragmentsByOffset.binarySearchBy(offset) { it.value.textOffset }
        return fragmentsByOffset.getOrNull(if (index >= 0) index else -index - 2)?.key
    }
}

internal data class ReaderChapterBlock(
    val key: String,
    val start: Int,
    val part: ReaderChapterPart,
    // Large tables can be flattened into ordinary text blocks for incremental layout.
    val inTable: Boolean = false,
)

/** Offsets are measured in the chapter's canonical UTF-16 projection. */
internal data class ReaderChapterAnchor(val blockKey: String, val textOffset: Int)

internal sealed interface ChapterImageSource {
    data class Remote(val url: String) : ChapterImageSource
    data class Local(val bookHash: String, val documentPath: String, val entryPath: String) : ChapterImageSource
    data object Unavailable : ChapterImageSource
}

internal data class ChapterImage(val reference: ChapterImageSource, val altText: String)

/**
 * The legacy HTML adapter can preserve Android's original annotations while normalized
 * publications provide platform-independent semantic ranges.
 */
internal interface ReaderChapterText {
    val text: String
    fun slice(start: Int, end: Int): ReaderChapterText
    fun replaceText(replacement: String): ReaderChapterText
}

internal data class ReaderStyledText(
    override val text: String,
    val spans: List<ReaderTextSpan> = emptyList(),
) : ReaderChapterText {
    override fun slice(start: Int, end: Int): ReaderStyledText = ReaderStyledText(
        text.substring(start, end),
        spans.mapNotNull { span ->
            val first = maxOf(start, span.start)
            val last = minOf(end, span.end)
            if (first < last) span.copy(start = first - start, end = last - start) else null
        },
    )

    override fun replaceText(replacement: String): ReaderStyledText = copy(text = replacement)
}

internal data class ReaderTextSpan(val start: Int, val end: Int, val style: ReaderInlineStyle)

internal sealed interface ReaderInlineStyle {
    data object Bold : ReaderInlineStyle
    data object Italic : ReaderInlineStyle
    data object Underline : ReaderInlineStyle
    data object Strike : ReaderInlineStyle
    data object Super : ReaderInlineStyle
    data object Sub : ReaderInlineStyle
    data object Code : ReaderInlineStyle
    data class Link(val target: String) : ReaderInlineStyle
    data class Language(val tag: String) : ReaderInlineStyle
}

internal enum class ChapterTextAlignment { Left, Right, Center, Start, End, Justify }
internal enum class ChapterTextDirection { LeftToRight, RightToLeft, Auto }

internal sealed interface ReaderChapterPart {
    val anchorText: String

    data class Text(
        val text: ReaderChapterText,
        val inlineImages: Map<Int, ChapterImage> = emptyMap(),
        val headingLevel: Int? = null,
        val alignment: ChapterTextAlignment? = null,
        val direction: ChapterTextDirection? = null,
        val syntheticBreak: Boolean = false,
    ) : ReaderChapterPart {
        override val anchorText get() = text.text

        fun slice(start: Int, end: Int): Text = copy(
            text = text.slice(start, end),
            inlineImages = inlineImages.filterKeys { it in start until end }.mapKeys { it.key - start },
        )
    }

    data class Figure(
        val image: ChapterImage,
        val caption: ReaderChapterText?,
        val captionLeadingText: String = "",
        val trailingText: String = "",
        val captionImages: Map<Int, ChapterImage> = emptyMap(),
    ) : ReaderChapterPart {
        val captionStart get() = 1 + captionLeadingText.length
        override val anchorText get() = "\uFFFC" + captionLeadingText + caption?.text.orEmpty() + trailingText
    }

    data class Audio(val source: String) : ReaderChapterPart {
        override val anchorText get() = ""
    }

    data class Block(
        val kind: ChapterBlockKind,
        val parts: List<ReaderChapterPart>,
        val label: String? = null,
        val projectedPrefix: String = "",
    ) : ReaderChapterPart {
        override val anchorText = projectedPrefix + parts.joinToString("") { it.anchorText }
    }

    data class Verbatim(
        val text: ReaderChapterText,
        val isVerse: Boolean,
        val inlineImages: Map<Int, ChapterImage> = emptyMap(),
        val direction: ChapterTextDirection? = null,
        val trailingText: String = "",
    ) : ReaderChapterPart {
        override val anchorText get() = text.text + trailingText
    }

    data class Table(
        val caption: List<ReaderChapterPart>,
        val rows: List<List<ChapterTableCell>>,
        val sequential: Boolean = false,
    ) : ReaderChapterPart {
        val captionText = caption.joinToString("") { it.anchorText }
        override val anchorText = captionText + rows.joinToString("") { row ->
            row.joinToString("") { it.anchorText + "\n" }
        }
    }

    data object Divider : ReaderChapterPart {
        override val anchorText get() = ""
    }
}

internal enum class ChapterBlockKind { Quote, Attribution, Admonition, Callout, CalloutList, ListItem }

internal data class ChapterTableCell(
    val parts: List<ReaderChapterPart>,
    val isHeader: Boolean,
    val columns: Int,
    val rows: Int,
) {
    val anchorText = parts.joinToString("") { it.anchorText }
}

internal fun String.isReaderTextBoundary(offset: Int): Boolean =
    offset in 0..length &&
        !(offset > 0 && offset < length && this[offset - 1].isHighSurrogate() && this[offset].isLowSurrogate())
