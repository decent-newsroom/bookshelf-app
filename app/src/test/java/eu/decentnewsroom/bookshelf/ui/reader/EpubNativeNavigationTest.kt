package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.EpubOutlineEntry
import eu.decentnewsroom.bookshelf.data.epub.EpubPrivateHighlight
import eu.decentnewsroom.bookshelf.data.epub.EpubSpineOccurrence
import eu.decentnewsroom.bookshelf.data.epub.EpubTarget
import eu.decentnewsroom.bookshelf.data.epub.EpubTextAnchor
import eu.decentnewsroom.bookshelf.data.highlights.EpubCitation
import eu.decentnewsroom.bookshelf.data.highlights.EpubHighlightSource
import eu.decentnewsroom.bookshelf.data.rendering.parseNormalizedChapter
import eu.decentnewsroom.bookshelf.ui.highlights.requireRecord
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class EpubNativeNavigationTest {
    private val first = EpubSpineOccurrence(0, "Text/part.xhtml", true, "first")
    private val repeat = EpubSpineOccurrence(2, "Text/part.xhtml", true, "repeat")

    @Test
    fun contentsHighlightsLastPassedAnchorWithinTheCurrentOccurrence() {
        val document = chapter("<h1 id='start'>Beginning</h1><p>First passage.</p><h2 id='after'>Afterword</h2><p>Final passage.</p>")
        val entries = listOf(
            EpubOutlineEntry("beginning", "group", 1, "Beginning", EpubTarget(first, "start")),
            EpubOutlineEntry("afterword", "group", 1, "Afterword", EpubTarget(first, "after")),
            EpubOutlineEntry("missing", null, 0, "Missing", EpubTarget(first, "missing")),
        )
        val after = checkNotNull(document.anchors["after"]).textOffset
        assertEquals("beginning", activeEpubContentsKey(entries, document, after - 1))
        assertEquals("afterword", activeEpubContentsKey(entries, document, after))
        assertEquals("afterword", activeEpubContentsKey(entries, document, document.displayedText.length))
        val repeated = EpubOutlineEntry("repeated", null, 0, "Second occurrence", EpubTarget(repeat))
        assertEquals("repeated", activeEpubContentsKey(listOf(repeated), document, after))
        assertNull(activeEpubContentsKey(emptyList(), document, after))
    }

    @Test
    fun privateHighlightAndResumeRecoverUtf16ContextAfterBlockPathsChange() {
        val quote = "A passage about \uD83C\uDF19 and memory"
        val firstDocument = chapter("<p>Before</p><p>$quote.</p><p>After</p>")
        val offset = firstDocument.displayedText.indexOf(quote)
        val block = firstDocument.blocks.last { it.start <= offset }
        val anchor = EpubTextAnchor.capture(first.key, firstDocument, block.key, offset)
        val record = EpubPrivateHighlight("private", anchor, quote)

        val moved = chapter("<section><p>A newly inserted introduction</p><p>Before</p><p>$quote.</p><p>After</p></section>")
        val newOffset = moved.displayedText.indexOf(quote)
        assertEquals(newOffset, anchor.resolve(moved))
        assertEquals(newOffset until newOffset + quote.length, record.range(moved))
        assertNull(record.range(chapter("<p>Different text.</p>")))
    }

    @Test
    fun existingPrivateHighlightsKeepTheirIdentityAndLocationInTheSharedReader() {
        val legacy = """{"id":"local","quote":"Snow","anchor":{"occurrenceKey":"first","blockKey":"b","textOffset":7,"context":"Winter Snow","contextOffset":7}}"""
        val saved = Json.decodeFromString<EpubPrivateHighlight>(legacy)
        val book = EpubBook("hash", "Garden notes", "Jo Green")
        val source = EpubHighlightSource(book.id, 7, EpubCitation.from(book, null).copy(chapter = "Winter"))
        val presented = saved.asReaderHighlight(source, 2)
        assertEquals(saved.id, presented.id)
        assertEquals("Winter", presented.chapterTitle)
        assertEquals(7, presented.startOffset)
        assertEquals(11, presented.endOffset)
        assertNull(presented.chapterEvent)
        assertNull(presented.publishedEventId)
        assertEquals(saved, listOf(saved).requireRecord(presented))
        val changed = saved.copy(anchor = saved.anchor.copy(occurrenceKey = "other"))
        assertThrows(IllegalStateException::class.java) { listOf(changed).requireRecord(presented) }
        val updated = saved.copy(comment = "Lovely", publishedEventId = "signed")
        val restored = Json.decodeFromString<EpubPrivateHighlight>(Json.encodeToString(EpubPrivateHighlight.serializer(), updated))
        assertEquals("signed", restored.asReaderHighlight(source, 2).publishedEventId)
        assertEquals("Lovely", restored.comment)
        assertEquals(saved.anchor, restored.anchor)
    }

    @Test
    fun aCheckpointCannotSplitAnEmojiOrUseStalePixelsAsItsTextAnchor() {
        val emoji = "\uD83C\uDF19"
        val document = chapter("<p id='moon'>Before $emoji after</p>")
        val emojiOffset = document.displayedText.indexOf(emoji)
        val block = document.blocks.first()
        val anchor = EpubTextAnchor.capture(first.key, document, block.key, emojiOffset + 1, "moon")
        assertEquals(emojiOffset, anchor.resolve(document))
        val changed = chapter("<h2 id='moon'>A different reading passage</h2>")
        assertEquals(changed.anchors["moon"]?.textOffset, anchor.resolve(changed))
    }

    @Test
    fun aFreshOpenKeepsAnOpeningSceneBreakBeforeTheFirstText() {
        val document = chapter("<hr><p id='text'>Beginning</p>")
        val divider = document.blocks.first()
        val destination = checkNotNull(document.anchors["text"])
        assertEquals(divider, epubBlockForPosition(document, 0, null, null))
        assertEquals(destination.blockKey, epubBlockForPosition(document, destination.textOffset, destination.blockKey, null)?.key)
    }

    private fun chapter(html: String) = parseNormalizedChapter(Jsoup.parseBodyFragment(html).body())
}
