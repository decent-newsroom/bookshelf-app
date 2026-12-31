package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.text.TextLayoutResult
import eu.decentnewsroom.bookshelf.data.rendering.isReaderTextBoundary
import kotlin.math.roundToInt

/** UTF-16 offsets are chapter-wide. Pixel coordinates start at the outer edge of the lazy item. */
internal class ReaderTextLayouts {
    private data class MeasuredText(val offset: Int, val result: TextLayoutResult, val topPx: Int) {
        val end get() = offset + result.layoutInput.text.length
        val bottomPx get() = topPx + result.size.height
    }

    private val measurements = mutableStateMapOf<Int, MeasuredText>()

    fun record(offset: Int, result: TextLayoutResult, topPx: Int) {
        if (result.lineCount == 0 || result.layoutInput.text.isEmpty()) return
        // A global placement callback also fires on ordinary scrolling, when the relative top is unchanged.
        val previous = measurements[offset]
        if (previous != null && previous.topPx == topPx && previous.result === result) return
        measurements[offset] = MeasuredText(offset, result, topPx)
    }

    /** In a header, image or gap, start at the next visible text. Ties use reading order. */
    fun leadingOffset(scrollOffsetPx: Int): Int? {
        val first = measurements.values.asSequence()
            .filter { it.bottomPx > scrollOffsetPx }
            .minWithOrNull(compareBy<MeasuredText> { maxOf(scrollOffsetPx, it.topPx) }.thenBy { it.offset })
            ?: measurements.values.maxByOrNull { it.end } ?: return null
        val y = (scrollOffsetPx - first.topPx).coerceIn(0, first.result.size.height)
        val line = first.result.getLineForVerticalPosition(y.toFloat())
        return first.offset + first.result.getLineStart(line)
    }

    /** Wait for the actual containing text instead of jumping to an unrelated, already placed block. */
    fun topForOffset(offset: Int, sample: String? = null): Int? {
        val text = measurements.values.firstOrNull { offset in it.offset until it.end } ?: return null
        val local = offset - text.offset
        if (!text.result.layoutInput.text.text.matchesNarration(local, sample)) return null
        val line = text.result.getLineForOffset(local)
        return text.topPx + text.result.getLineTop(line).roundToInt()
    }

    fun clear() = measurements.clear()
}

/** A malformed HTML fragment can project differently through the reader and speech parsers. */
internal fun String.matchesNarration(start: Int, sample: String?): Boolean =
    isReaderTextBoundary(start) && (sample == null || startsWith(sample, start))

/** Intersect an absolute, half-open chapter range with a visible slice, dropping synthetic separators. */
internal fun localTextRange(range: IntRange, offset: Int, length: Int): IntRange? {
    if (range.isEmpty() || length <= 0) return null
    val first = maxOf(range.first, offset)
    val last = minOf(range.last, offset + length - 1)
    return if (first <= last) (first - offset)..(last - offset) else null
}
