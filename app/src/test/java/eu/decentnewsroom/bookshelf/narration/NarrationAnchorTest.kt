package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class NarrationAnchorTest {
    private val book = ReaderPublicationId.Nostr("book")
    private val chapter = NarrationChapter(book, "Title", "Chapter", "part-2", "v1", "de")
    private val first = NarrationSegment(0, "part-2", "v1", "a", 0, 5, "Start")
    private val second = NarrationSegment(1, "part-2", "v1", "b", 9, 15, "🌙mond")
    private val anchor = narrationAnchor(chapter, second)

    @Test
    fun savedPositionUsesUtf16WithinTheSamePublicationAndOccurrence() {
        val saved = Json.decodeFromString<NarrationAnchor>(Json.encodeToString(anchor))
        assertEquals(9, saved.resolveOffset(book, "part-2", "v1") { error("Unnecessary reparse") })
        assertEquals(6, saved.end - saved.start)
        assertNull(saved.resolveOffset(book, "part-1", "v1") { emptyList() })
        assertNull(saved.resolveOffset(ReaderPublicationId.LocalEpub("book"), "part-2", "v1") { emptyList() })
        assertFalse(saved.toString().contains("mond"))
    }

    @Test
    fun contextDoesNotEndWithHalfASurrogatePair() {
        val text = "a".repeat(79) + "📚"
        val saved = narrationAnchor(chapter, first.copy(spokenText = text, sourceEnd = text.length))
        assertEquals("a".repeat(79), saved.context)
    }

    @Test
    fun editedChapterRequiresExactlyOneMatchWithinTheSameOccurrence() {
        fun resolve(vararg texts: String) = anchor.resolveOffset(book, "part-2", "v2") {
            texts.mapIndexed { i, text -> NarratableBlock("new-$i", text, 30 + i * 100, NarratableBlockType.Paragraph) }
        }
        assertEquals(33, resolve("🌕 🌙mond"))
        assertNull(resolve("missing"))
        assertNull(resolve("🌙mond", "🌙mond"))
        assertNull(resolve("🌙mond 🌙mond"))
    }

    @Test
    fun pickTheContainingOrNextSpokenPassageAndPreferTheSavedAnchor() {
        val segments = listOf(first, second)
        fun select(offset: Int?, saved: NarrationAnchor? = null) =
            narrationStartIndex(chapter.copy(startOffset = offset, startAnchor = saved), segments)
        assertEquals(0, select(null))
        assertEquals(0, select(4))
        assertEquals(1, select(5))
        assertEquals(1, select(8))
        assertEquals(1, select(13))
        assertEquals(1, select(15))
        assertEquals(1, select(0, anchor))
        assertEquals(0, select(null, anchor.copy(revision = "unknown")))
    }
}
