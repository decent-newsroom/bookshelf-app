package eu.decentnewsroom.bookshelf.narration

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NarrationSegmenterTest {
    @Test
    fun startsWithShortCompleteSentencesAndKeepsBlockBoundaries() {
        val blocks = listOf(
            NarratableBlock("a", "One day. Two days. Three days.", 0, NarratableBlockType.Paragraph),
            NarratableBlock("b", "A different scene.", 100, NarratableBlockType.Paragraph),
        )
        val segments = segment(blocks, 500)
        assertEquals(listOf("One day. Two days.", "Three days.", "A different scene."), segments.map { it.spokenText.trim() })
        assertEquals(listOf("a", "a", "b"), segments.map { it.blockId })
        assertEquals(100, segments.last().sourceStart)
        assertTrue(segments.all { it.chapterOccurrence == "second" && it.chapterRevision == "r1" })
    }

    @Test
    fun respectsEngineLimitAndPrefersWordsInLongSentences() {
        val text = "Alpha bravo charlie delta ".repeat(100).trimEnd()
        val passages = assertLossless(text, 21)
        assertTrue(passages.all { it.spokenText.trim().split(" ").all { word -> word in listOf("Alpha", "bravo", "charlie", "delta") } })
    }

    @Test
    fun neverCutsSurrogatesCombiningMarksOrJoinedEmoji() {
        val group = "e\u0301👩🏽‍🚀"
        val segments = assertLossless(group.repeat(80), 11)
        assertTrue(segments.none {
            it.spokenText.first().isLowSurrogate() || it.spokenText.first() == '\u0301' ||
                it.spokenText.last().isHighSurrogate() || it.spokenText.last() == '\u200D'
        })
        assertTrue(segments.all { it.spokenText.replace("👩🏽‍🚀", "").replace("e\u0301", "").isEmpty() })
    }

    @Test
    fun usesPreferredLimitEvenWithLargerEngineBudget() {
        assertLossless("a".repeat(4_000), 4_000)
        assertTrue(segment(emptyList(), 500).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun failsSafelyWhenOneCharacterExceedsEngineLimit() {
        assertLossless("🌊", 1)
    }

    private fun assertLossless(text: String, limit: Int): List<NarrationSegment> {
        val start = 25
        val block = NarratableBlock("id", text, start, NarratableBlockType.Paragraph)
        val segments = segment(listOf(block), limit)
        assertEquals(text, segments.joinToString("") { it.spokenText })
        segments.forEachIndexed { index, segment ->
            assertEquals(index, segment.index)
            assertTrue(segment.spokenText.length in 1..minOf(limit, 500))
            assertEquals(text.substring(segment.sourceStart - start, segment.sourceEnd - start), segment.spokenText)
        }
        return segments
    }

    private fun segment(blocks: List<NarratableBlock>, limit: Int) =
        NarrationSegmenter.segment(blocks, "second", "r1", Locale.ENGLISH, limit)
}
