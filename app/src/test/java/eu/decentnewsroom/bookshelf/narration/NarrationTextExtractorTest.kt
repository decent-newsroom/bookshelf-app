package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.rendering.LegacyChapterAnnotations
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterText
import eu.decentnewsroom.bookshelf.data.rendering.ReaderStyledText
import eu.decentnewsroom.bookshelf.data.rendering.parseLegacyChapterContent
import eu.decentnewsroom.bookshelf.data.rendering.parseNormalizedChapter
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NarrationTextExtractorTest {
    @Test
    fun legacyPartsPreserveDialogueAttributionPoetryAndVisibleCaptions() {
        val html = """
            <p>By <a href="https://example.org/sea">the sea</a>.</p>
            <div class="quoteblock"><blockquote>“Hush!”</blockquote><div class="attribution">Jo</div></div>
            <hr>
            <pre class="verseblock">Wind
              and water</pre>
            <pre>println(1)</pre>
            <table><tr><td>12</td></tr></table>
            <audio controls src="https://example.org/wind.wav">Audio fallback</audio>
            <div class="imageblock"><img src="coast.jpg" alt="Photo"><div class="title">The coast</div></div>
            <p>Home.</p>
        """.trimIndent()
        // Exercise the same structural parser with a JVM stand-in for Android's HTML projection.
        val parts = parseLegacyChapterContent(html, object : LegacyChapterAnnotations {
            override fun html(fragment: String) = plain(Jsoup.parseBodyFragment(fragment).body().wholeText())
            override fun plain(text: String) = ReaderStyledText(text)
            override fun join(parts: List<ReaderChapterText>) = plain(parts.joinToString("") { it.text })
        })
        val blocks = NarrationTextExtractor.fromParts(parts)
        assertEquals(
            listOf("By the sea.", "“Hush!”", "Jo", "Wind\n  and water", "The coast", "Home."),
            blocks.map { it.text },
        )
        assertEquals(NarratableBlockType.Attribution, blocks[2].type)
        assertEquals(NarratableBlockType.Verse, blocks[3].type)
        assertProjection(parts.joinToString("") { it.anchorText }, blocks)
    }

    @Test
    fun epubBlocksKeepReaderOffsetsAcrossSkippedContentAndProjectedListLabels() {
        val document = parseNormalizedChapter(Jsoup.parseBodyFragment("""
            <h1>Voyage</h1>
            <p>See <a href="https://example.org">the map</a> <img src="a"/> before sailing.</p>
            <ol start="15"><li>Load</li><li>Leave</li></ol>
            <hr>
            <table data-reader-table-sequential><caption>Costs</caption>
                <tr><td><p>First price</p><p>Second price</p></td></tr></table>
            <p>Quiet <code>unspoken</code> waters</p>
            <p>http://example.org www.example.org nostr:example</p>
            <figure><img src="b" alt="Photo"/><figcaption>Land!</figcaption></figure>
        """.trimIndent()).body())
        val blocks = NarrationTextExtractor.fromDocument(document)
        assertEquals(
            listOf("Voyage", "See the map", "before sailing.", "Load", "Leave", "Quiet", "waters", "Land!"),
            blocks.map { it.text },
        )
        assertEquals(NarratableBlockType.Heading, blocks.first().type)
        assertEquals(NarratableBlockType.ListItem, blocks[3].type)
        assertEquals(NarratableBlockType.Caption, blocks.last().type)
        assertProjection(document.displayedText, blocks)
        for (block in blocks) {
            val source = document.blocks.single { it.key == block.blockId }
            assertTrue(block.sourceStart >= source.start)
            assertTrue(block.sourceEnd <= source.start + source.part.anchorText.length)
        }
    }

    private fun assertProjection(text: String, blocks: List<NarratableBlock>) {
        assertTrue(blocks.zipWithNext().all { (first, next) -> first.sourceEnd <= next.sourceStart })
        blocks.forEach { assertEquals(it.text, text.substring(it.sourceStart, it.sourceEnd)) }
    }
}
