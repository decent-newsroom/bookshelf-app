package eu.decentnewsroom.bookshelf.narration

import java.text.BreakIterator
import java.util.Locale

internal data class NarrationSegment(
    val index: Int,
    val chapterOccurrence: String,
    val chapterRevision: String,
    val blockId: String,
    val sourceStart: Int,
    val sourceEnd: Int,
    val spokenText: String,
)

internal object NarrationSegmenter {
    private const val TargetLength = 150
    private const val PreferredLimit = 500

    fun segment(
        blocks: List<NarratableBlock>,
        chapterOccurrence: String,
        chapterRevision: String,
        locale: Locale,
        maxInputLength: Int,
    ): List<NarrationSegment> = buildList {
        require(maxInputLength > 0)
        val sentences = BreakIterator.getSentenceInstance(locale)
        val words = BreakIterator.getWordInstance(locale)
        val characters = BreakIterator.getCharacterInstance(locale)
        for (block in blocks) {
            val text = block.text
            sentences.setText(text)
            words.setText(text)
            characters.setText(text)
            var sentence = sentences.next()
            var word = words.first()
            var start = 0
            while (start < text.length) {
                val limit = start + minOf(text.length - start, PreferredLimit, maxInputLength)
                var end = start
                var count = 0
                // Keep both cursors moving forward even for a chapter with no punctuation.
                while (sentence != BreakIterator.DONE && sentence <= limit) {
                    end = sentence
                    sentence = sentences.next()
                    count++
                    if (end - start >= TargetLength || (isEmpty() && count == 2)) break
                }
                if (end == start) {
                    while (word != BreakIterator.DONE && word <= limit) {
                        if (word > start) end = word
                        word = words.next()
                    }
                    val candidate = if (end == start) limit else end
                    end = characters.safeCut(text, start, candidate, maxInputLength)
                }
                val spoken = text.substring(start, end)
                if (spoken.isNotBlank()) {
                    add(NarrationSegment(
                        index = size,
                        chapterOccurrence = chapterOccurrence,
                        chapterRevision = chapterRevision,
                        blockId = block.blockId,
                        sourceStart = block.sourceStart + start,
                        sourceEnd = block.sourceStart + end,
                        spokenText = spoken,
                    ))
                }
                start = end
            }
        }
    }

    private fun BreakIterator.safeCut(text: String, start: Int, candidate: Int, maxInputLength: Int): Int {
        var cut = if (isBoundary(candidate)) candidate else preceding(candidate)
        while (cut > start && text.joinsEmoji(cut)) cut = previous()
        if (cut > start) return cut

        // A single cluster may exceed the preferred length, but never the engine limit.
        cut = following(start)
        while (cut != BreakIterator.DONE && text.joinsEmoji(cut)) cut = next()
        require(cut > start && cut - start <= maxInputLength) { "A character exceeds the speech input limit." }
        return cut
    }

    // Older Java character iterators can split joined emoji and skin-tone modifiers.
    private fun String.joinsEmoji(offset: Int): Boolean = offset in 1 until length &&
        (this[offset - 1] == '\u200D' || this[offset] == '\u200D' || codePointAt(offset) in 0x1F3FB..0x1F3FF)
}
