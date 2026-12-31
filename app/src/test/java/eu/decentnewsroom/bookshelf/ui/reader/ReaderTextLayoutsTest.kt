package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterPart
import eu.decentnewsroom.bookshelf.data.rendering.parseNormalizedChapter
import eu.decentnewsroom.bookshelf.narration.NarrationTextExtractor
import eu.decentnewsroom.bookshelf.ui.uniquelySelectedRange
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTextLayoutsTest {
    @Test fun mismatchedSpeechProjectionCannotMarkOrRevealAnUnrelatedPassage() {
        val text = "📚 A visible passage"
        assertTrue(text.matchesNarration(3, "A visible"))
        assertFalse(text.matchesNarration(2, "A visible"))
        assertFalse(text.matchesNarration(3, "Other"))
        assertFalse(text.matchesNarration(1, null))
        assertFalse(text.matchesNarration(text.length, "A visible"))
    }

    @Test fun halfOpenPassagesOnlyIntersectVisibleText() {
        assertNull(localTextRange(0 until 8, 8, 12))
        assertNull(localTextRange(20 until 24, 8, 12))
        assertNull(localTextRange(10 until 10, 8, 12))
        assertNull(localTextRange(10 until 20, 10, 0))
        assertEquals(0 until 2, localTextRange(0 until 10, 8, 12))
        assertEquals(11 until 12, localTextRange(19 until 30, 8, 12))
        assertEquals(0 until 12, localTextRange(6 until 30, 8, 12))
    }

    @Test fun selectingAndDrawingAgreeAcrossProjectedLabelsImagesInlineCodeAndSurrogates() {
        val document = parseNormalizedChapter(Jsoup.parseBodyFragment("""
            <ol start="12"><li>📚 Read <code>silent</code> this.</li></ol>
            <figure><img src="coast.jpg"/><figcaption>The coast.</figcaption></figure>
        """.trimIndent()).body())
        val passages = NarrationTextExtractor.fromDocument(document)
        assertEquals(listOf("📚 Read", "this.", "The coast."), passages.map { it.text })
        passages.forEach { passage ->
            val block = document.blocks.single { it.key == passage.blockId }
            val (offset, text) = when (val part = block.part) {
                is ReaderChapterPart.Block -> block.start + part.projectedPrefix.length to part.parts.single().anchorText
                is ReaderChapterPart.Figure -> block.start + part.captionStart to part.caption!!.text
                else -> error("Expected a list item or caption")
            }
            val absolute = passage.sourceStart until passage.sourceEnd
            val local = localTextRange(absolute, offset, text.length)!!
            assertEquals(passage.text, text.substring(local))
            assertEquals(local, uniquelySelectedRange(text, passage.text))
            assertEquals(passage.sourceStart, offset + local.first)
        }
    }

    @Test fun noCoordinatesAreInventedBeforeLayout() {
        val layouts = ReaderTextLayouts()
        assertNull(layouts.leadingOffset(0))
        assertNull(layouts.topForOffset(15))
    }
}
