package eu.decentnewsroom.bookshelf.data.rendering

import eu.decentnewsroom.bookshelf.ui.reader.epubBlockEndsParagraph
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizedChapterParserTest {
    @Test
    fun preservesStylesLinksAndUtf16DestinationsAcrossLineBreaks() {
        val doc = chapter(
            """<h2 id="chapter" data-reader-key="body/0">The orchard</h2>
               <p id="prose" dir="rtl" lang="he">אב 😀 <a href="#chapter"><strong>First<br>second</strong></a>
               <sup id="note">2</sup></p>""",
        )
        val heading = doc.blocks.first()
        val paragraph = doc.blocks.last().part as ReaderChapterPart.Text
        val text = paragraph.text as ReaderStyledText
        assertEquals(2, (heading.part as ReaderChapterPart.Text).headingLevel)
        assertEquals(ChapterTextDirection.RightToLeft, paragraph.direction)
        assertEquals("The orchard\nאב 😀 First\nsecond 2\n", doc.displayedText)
        assertEquals(ReaderChapterAnchor(heading.key, 0), doc.anchors["chapter"])
        val link = text.spans.single { it.style is ReaderInlineStyle.Link }
        assertEquals(ReaderInlineStyle.Link("#chapter"), link.style)
        assertEquals("First\nsecond", text.text.substring(link.start, link.end))
        val bold = text.spans.single { it.style == ReaderInlineStyle.Bold }
        assertEquals(link.start until link.end, bold.start until bold.end)
        assertEquals(doc.displayedText.indexOf('2'), doc.anchors.getValue("note").textOffset)
        assertEquals("prose", doc.fragmentAt(doc.displayedText.indexOf("First")))
        assertTrue(doc.displayedText.isReaderTextBoundary(doc.anchors.getValue("note").textOffset))
        assertFalse(doc.displayedText.isReaderTextBoundary(doc.displayedText.indexOf("😀") + 1))
    }

    @Test
    fun preservesVerseAndOrderedNestedProse() {
        val doc = chapter(
            """<blockquote><p>Tell me.</p><p data-reader-attribution="true">— Author</p></blockquote>
               <div data-reader-verse="true" data-reader-indent="2"><em>First</em><br><br>  second</div>
               <hr><ol start="4"><li>Outer<ul><li>Inner</li></ul></li><li value="8">Next</li></ol>""",
        )
        val verse = doc.blocks.map { it.part }.filterIsInstance<ReaderChapterPart.Verbatim>().single()
        assertEquals("  First\n\n  second", verse.text.text)
        assertEquals(ReaderTextSpan(2, 7, ReaderInlineStyle.Italic), (verse.text as ReaderStyledText).spans.single())
        assertTrue(doc.blocks.any { it.part == ReaderChapterPart.Divider })
        assertTrue(doc.displayedText.endsWith("4. Outer\n• Inner\n8. Next\n"))
    }

    @Test
    fun scopesLocalImagesAndPreservesCaptionAndTableOffsets() {
        val reference = ChapterImageSource.Local("book", "Text/read.xhtml", "Assets/orchard.png")
        val doc = chapter(
            """<p>Text <img src="../Assets/orchard.png" alt="Leaf"> and an <img src="https://invalid.example/leaf" alt="Acorn">.</p>
               <figure><img src="../Assets/orchard.png" alt="Orchard"><figcaption id="caption">Apple <i>tree</i></figcaption></figure>
               <table><caption>Fruit</caption><tr><th colspan="2">Name</th></tr>
               <tr><td rowspan="2" id="lime">Lime</td><td>Green</td></tr><tr><td>Small</td></tr></table>""",
        ) { src ->
            if (src == "../Assets/orchard.png") reference else ChapterImageSource.Remote(src)
        }
        val paragraph = doc.blocks[0].part as ReaderChapterPart.Text
        assertEquals(reference, paragraph.inlineImages.values.first().reference)
        assertEquals(ChapterImageSource.Unavailable, paragraph.inlineImages.values.last().reference)
        assertEquals("Acorn", paragraph.inlineImages.values.last().altText)
        val figure = doc.blocks[1].part as ReaderChapterPart.Figure
        assertEquals(2, figure.captionStart)
        assertEquals("Apple tree", figure.caption?.text)
        assertEquals(doc.blocks[1].start + figure.captionStart, doc.anchors.getValue("caption").textOffset)
        val table = doc.blocks[2].part as ReaderChapterPart.Table
        assertEquals("Fruit\nName\nLime\nGreen\nSmall\n", table.anchorText)
        assertEquals(2, table.rows[0][0].columns)
        assertEquals(2, table.rows[1][0].rows)
        assertEquals(doc.displayedText.indexOf("Lime"), doc.anchors.getValue("lime").textOffset)
    }

    @Test
    fun keepsLongParagraphWholeAndSequentialTablesKeepAnchors() {
        val doc = chapter(
            "<a name=\"start\"></a><p>${"a".repeat(4_095)}😀<span id=\"after\">end</span></p>" +
                """<table data-reader-table-sequential="true"><tr><th>A</th><td id="second">B</td></tr></table>""",
        )
        assertEquals(4_101, doc.blocks[0].part.anchorText.length)
        assertTrue(doc.blocks[0].part.anchorText.contains("😀end"))
        assertEquals(doc.blocks[0].key, doc.anchors.getValue("start").blockKey)
        assertEquals(4_097, doc.anchors.getValue("after").textOffset)
        assertEquals(doc.displayedText.indexOf('B'), doc.anchors.getValue("second").textOffset)
        assertTrue(doc.blocks.drop(1).all { (it.part as ReaderChapterPart.Table).sequential })
    }

    @Test
    fun longParagraphsRemainSeparateAndHaveParagraphSpacing() {
        val doc = chapter("<p>${"word ".repeat(1200)}</p><p>Next paragraph</p>")
        assertEquals(2, doc.blocks.size)
        assertTrue(epubBlockEndsParagraph(doc.blocks.first().part))
        assertTrue(epubBlockEndsParagraph(doc.blocks.last().part))
    }

    @Test
    fun boundsLazyBlockCount() {
        val html = "<p>x</p>".repeat(MaxNormalizedBlocks)
        assertEquals(MaxNormalizedBlocks, chapter(html).blocks.size)
        assertThrows(IllegalArgumentException::class.java) { chapter("$html<p>One more</p>") }
    }

    private fun chapter(
        html: String,
        imageSource: (String) -> ChapterImageSource = { ChapterImageSource.Unavailable },
    ) = parseNormalizedChapter(Jsoup.parseBodyFragment(html).body(), imageSource)
}
