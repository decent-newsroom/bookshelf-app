package eu.decentnewsroom.bookshelf.data.rendering

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AsciidoctorChapterRendererTest {
    @Test
    fun hidesAttributeUnsetsOutsideVerbatimBlocks() = runBlocking {
        val source = """
            = Chapter title
            :old-label: unwanted value
            :!old-label:
            :book-name: The Orchard

            Welcome to {book-name}. Removed value: {old-label}.

            :figure-caption!:

            .Apple blossom
            image::https://example.com/blossom.jpg[Apple blossom]

            ----
            :figure-caption!:
            :!old-label:
            ----
        """.trimIndent()

        val rendered = AsciidoctorChapterRenderer().render(source) as RenderedChapter.Html
        val parts = parseLegacyChapterContent(rendered.html, literalAnnotations)
        val example = parts.filterIsInstance<ReaderChapterPart.Verbatim>().single()

        assertTrue(rendered.html.contains("Welcome to The Orchard."))
        assertFalse(rendered.html.contains("unwanted value"))
        assertEquals(":figure-caption!:\n:!old-label:", example.text.text)
        assertEquals(1, Regex(Regex.escape(":figure-caption!:")).findAll(rendered.html).count())
        assertEquals(1, Regex(Regex.escape(":!old-label:")).findAll(rendered.html).count())
        assertEquals("Apple blossom", parts.filterIsInstance<ReaderChapterPart.Figure>().single().caption?.text)
    }

    @Test
    fun exposesOrderedAudioBlocksAndLeavesListingExamplesAsText() = runBlocking {
        val source = """
            Before the first clip.

            audio::https://example.com/first.mp3?a=1&b=2[]

            Between clips.

            ----
            audio::https://example.com/example.mp3[]
            ----

            audio::https://example.com/last.ogg[]

            After both clips.
        """.trimIndent()
        val rendered = AsciidoctorChapterRenderer().render(source) as RenderedChapter.Html
        val content = parseLegacyChapterContent(rendered.html, literalAnnotations)

        assertEquals(
            listOf("https://example.com/first.mp3?a=1&b=2", "https://example.com/last.ogg"),
            content.filterIsInstance<ReaderChapterPart.Audio>().map { it.source },
        )
        assertTrue(content.first().anchorText.contains("Before the first clip."))
        assertTrue(content.any { it.anchorText.contains("Between clips.") })
        assertTrue(content.filterIsInstance<ReaderChapterPart.Verbatim>().single().text.text
            .contains("audio::https://example.com/example.mp3[]"))
        assertTrue(content.last().anchorText.contains("After both clips."))
    }

    @Test
    fun exposesAudioFromAnOlderCachedFragment() {
        val html = """
            <div class="audioblock">
            <div class="content">
            <audio src="https://example.com/clip.mp3" controls>
            Your browser does not support the audio tag.
            </audio>
            </div>
            </div>
        """.trimIndent()

        val content = parseLegacyChapterContent(html, literalAnnotations)

        assertEquals("https://example.com/clip.mp3", content.filterIsInstance<ReaderChapterPart.Audio>().single().source)
        assertFalse(content.joinToString("") { it.anchorText }.contains("Your browser"))
    }

    @Test
    fun exposesFiguresWithCaptionsAndKeepsInlineImagesInTheirParagraph() = runBlocking {
        val source = """
            Before image:https://example.com/icon.png[Icon] after.

            .The *harbor* at dawn
            image::https://example.com/harbor.jpg?a=1&b=2[Boats at anchor]

            audio::https://example.com/clip.mp3[]

            image::https://example.com/map.png[A map]

            After both figures.
        """.trimIndent()
        val rendered = AsciidoctorChapterRenderer().render(source) as RenderedChapter.Html
        val content = parseLegacyChapterContent(rendered.html, literalAnnotations)
        val firstParagraph = content.first() as ReaderChapterPart.Text
        assertTrue(firstParagraph.text.text.contains("Before \uFFFC after."))
        assertEquals("Icon", firstParagraph.inlineImages.values.single().altText)

        assertEquals(
            listOf(
                "https://example.com/harbor.jpg?a=1&b=2",
                "https://example.com/clip.mp3",
                "https://example.com/map.png",
            ),
            content.mapNotNull { part ->
                when (part) {
                    is ReaderChapterPart.Figure -> (part.image.reference as ChapterImageSource.Remote).url
                    is ReaderChapterPart.Audio -> part.source
                    else -> null
                }
            },
        )
        val figures = content.filterIsInstance<ReaderChapterPart.Figure>()
        assertEquals("Boats at anchor", figures[0].image.altText)
        assertEquals("The <strong>harbor</strong> at dawn", figures[0].caption?.text)
        assertNull(figures[1].caption)
        assertTrue(content.last().anchorText.contains("After both figures."))
    }

    @Test
    fun exposesLegacyCachedFigureAndCaption() {
        val html = """
            <div class="imageblock">
            <div class="content">
            <img src="https://example.com/harbor.jpg" alt="Boats &amp; piers">
            </div>
            <div class="title">Figure 1. The harbor</div>
            </div>
            <p>After the figure.</p>
        """.trimIndent()
        val content = parseLegacyChapterContent(html, literalAnnotations)
        val figure = content.filterIsInstance<ReaderChapterPart.Figure>().single()

        assertEquals("Boats & piers", figure.image.altText)
        assertEquals("Figure 1. The harbor", figure.caption?.text)
        assertTrue(figure.captionStart > 1)
        assertEquals("Figure 1. The harbor", figure.anchorText.substring(figure.captionStart))
        assertTrue(content.last().anchorText.contains("After the figure."))
    }

    @Test
    fun exposesReaderBlocksFromAsciiDocInDocumentOrder() = runBlocking {
        val source = """
            [quote, Jane Austen, Persuasion]
            She had been forced into prudence in her youth.

            [verse]
            ____
            First line
              Indented second line
            ____

            '''

            [source,kotlin]
            ----
            fun main() {
                println("Hello") <1>
            }
            ----
            <1> Prints a greeting.

            [literal]
            This *stays* literal.
              This line is indented.

            [WARNING]
            ====
            Keep the figure with this callout.

            image::https://example.com/diagram.png[Diagram]
            ====

            [%header]
            |===
            |Fruit |Color
            |Lime |Green
            |===
        """.trimIndent()
        val rendered = AsciidoctorChapterRenderer().render(source) as RenderedChapter.Html
        val parts = parseLegacyChapterContent(rendered.html, literalAnnotations)
            .filterNot { it is ReaderChapterPart.Text }
        val quote = parts[0] as ReaderChapterPart.Block
        assertEquals(ChapterBlockKind.Quote, quote.kind)
        assertTrue(quote.anchorText.contains("Jane Austen"))
        assertTrue(quote.anchorText.contains("Persuasion"))

        assertEquals(
            ReaderChapterPart.Verbatim(ReaderStyledText("First line\n  Indented second line"), isVerse = true),
            parts[1],
        )
        assertEquals(ReaderChapterPart.Divider, parts[2])
        assertTrue((parts[3] as ReaderChapterPart.Verbatim).text.text.contains("\n    println(\"Hello\") <1>"))
        val callouts = parts[4] as ReaderChapterPart.Block
        assertEquals(ChapterBlockKind.CalloutList, callouts.kind)
        assertEquals("1", (callouts.parts.single() as ReaderChapterPart.Block).label)
        assertEquals(
            ReaderChapterPart.Verbatim(ReaderStyledText("This *stays* literal.\n  This line is indented."), isVerse = false),
            parts[5],
        )
        val admonition = parts[6] as ReaderChapterPart.Block
        assertEquals("Warning", admonition.label)
        assertEquals("Diagram", admonition.parts.filterIsInstance<ReaderChapterPart.Figure>().single().image.altText)
        val table = parts[7] as ReaderChapterPart.Table
        assertTrue(table.rows.first().all { it.isHeader })
        assertEquals(listOf("Lime", "Green"), table.rows.last().map { it.anchorText })
    }

    @Test
    fun preservesMergedTableCellsAndNestedContentInSavedHtml() {
        val html = """
            <table><caption>Lookup</caption>
            <thead><tr><th colspan="2">Heading</th></tr></thead>
            <tbody><tr><td rowspan="2">Shared</td><td><blockquote>Excerpt</blockquote></td></tr>
            <tr><td>Last</td></tr></tbody></table>
            <hr>
            <audio controls src="https://example.com/clip.mp3"></audio>
        """.trimIndent()
        val parts = parseLegacyChapterContent(html, literalAnnotations).filterNot { it is ReaderChapterPart.Text }
        val table = parts[0] as ReaderChapterPart.Table
        assertEquals("Lookup", table.captionText)
        assertEquals(2, table.rows[0][0].columns)
        assertEquals(2, table.rows[1][0].rows)
        assertEquals(
            ChapterBlockKind.Quote,
            table.rows[1][1].parts.filterIsInstance<ReaderChapterPart.Block>().single().kind,
        )
        assertEquals("Last", table.rows[2][0].anchorText)
        assertEquals(ReaderChapterPart.Divider, parts[1])
        assertEquals(ReaderChapterPart.Audio("https://example.com/clip.mp3"), parts[2])
    }

    @Test
    fun convertsAsciiDocToHtmlFragment() = runBlocking {
        val rendered = AsciidoctorChapterRenderer().render("*bold* and _italic_")

        assertTrue(rendered is RenderedChapter.Html)
        val html = (rendered as RenderedChapter.Html).html
        assertTrue(html.contains("<strong>bold</strong>"))
        assertTrue(html.contains("<em>italic</em>"))
        assertFalse(html.contains("_italic_"))
        assertFalse(html.contains("<!DOCTYPE"))
        assertFalse(html.contains("<html"))
        assertFalse(html.contains("<title>"))
        assertFalse(html.contains("<style>"))
        assertFalse(html.contains(":root"))
    }
}

/** Characterizes the structure parser independently of Android's HTML-to-text conversion. */
private val literalAnnotations = object : LegacyChapterAnnotations {
    override fun html(fragment: String) = ReaderStyledText(fragment)
    override fun plain(text: String) = ReaderStyledText(text)
    override fun join(parts: List<ReaderChapterText>) = ReaderStyledText(parts.joinToString("") { it.text })
}
