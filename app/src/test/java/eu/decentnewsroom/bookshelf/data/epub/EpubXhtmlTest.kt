package eu.decentnewsroom.bookshelf.data.epub

import eu.decentnewsroom.bookshelf.data.rendering.ChapterImageSource
import eu.decentnewsroom.bookshelf.data.rendering.MaxNativeTableColumns
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterPart
import eu.decentnewsroom.bookshelf.data.rendering.ReaderInlineStyle
import eu.decentnewsroom.bookshelf.data.rendering.ReaderStyledText
import eu.decentnewsroom.bookshelf.data.rendering.parseNormalizedChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubXhtmlTest {
    @Test
    fun rendersImageOnlyCoverPagesIncludingSvgRasterWrappers() = runBlocking {
        val path = "Text/cover.xhtml"
        val href = "../Images/cover.jpg"
        val cover = ChapterImageSource.Local("a".repeat(64), path, "Images/cover.jpg")
        val pages = listOf(
            """<img id="cover" src="$href" alt="Book cover" />""",
            """<svg id="cover" xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink">
                <title>Book cover</title><image xlink:href="$href" width="600" height="900"/>
            </svg>""",
        )
        for (page in pages) {
            val clean = normalizeEpubXhtml("<body>$page</body>".toByteArray(), path, { null }, { it == href })
            val imageSource: (String) -> ChapterImageSource = { source ->
                if (source == href) cover else ChapterImageSource.Unavailable
            }
            val document = parseNormalizedChapter(clean, imageSource = imageSource)
            val figure = document.blocks.single().part as ReaderChapterPart.Figure
            assertEquals(cover, figure.image.reference)
            assertEquals("Book cover", figure.image.altText)
            assertEquals("\uFFFC", document.displayedText.trim())
            assertEquals(0, document.anchors.getValue("cover").textOffset)
            assertTrue(clean.select("svg, image, [xlink:href]").isEmpty())

            val reopened = parseEpubDerivative(clean.outerHtml().toByteArray()) {}
            val ready = parseNormalizedChapter(reopened, imageSource = imageSource)
            assertEquals(cover, (ready.blocks.single().part as ReaderChapterPart.Figure).image.reference)
        }
    }

    @Test
    fun svgWrappersCannotUseUnapprovedImagesOrCarryActiveContent() = runBlocking {
        val clean = normalizeEpubXhtml(
            """<body>
                <svg><image href="https://invalid.example/cover.jpg"/></svg>
                <svg><image href="cover.jpg"/><script>active content</script></svg>
                <p>Chapter text</p>
            </body>""".toByteArray(),
            "cover.xhtml", { null }, { it == "cover.jpg" },
        )
        assertTrue(clean.select("svg, img, image, script").isEmpty())
        assertEquals("Chapter text", clean.text())
    }

    @Test
    fun keepsSemanticContentAndDropsPublisherResourceLoaders() = runBlocking {
        val requests = mutableListOf<String>()
        val clean = normalizeEpubXhtml(
            """
                <html xml:lang="ar" dir="rtl">
                <head>
                <base href="https://invalid.example/" />
                <link rel="stylesheet" href="book.css" />
                <link rel="stylesheet" href="https://invalid.example/ignored.css" />
                <style>@import "https://invalid.example/import.css"; .gone { display: none; }</style>
                </head>
                <body>
                <h2 id="start" onclick="steal()">Chapter 🌱</h2>
                <custom>Readable <em>word</em></custom>
                <p class="gone">Publisher chrome</p>
                <p><a href="#note">note</a> <a href="javascript:steal()">bad link</a>
                <a href="https://example.org/article">explicit link</a></p>
                <aside id="note" epub:type="footnote" hidden="hidden">Return <a href="#start">back</a></aside>
                <p><img src="local.png" alt="Leaf" srcset="https://invalid.example/remote.png 2x" /></p>
                <p><img src="https://invalid.example/remote.png" alt="Remote art" /></p>
                <iframe src="https://invalid.example/frame">frame fallback</iframe>
                <script>steal()</script><form>Form data</form><audio src="https://invalid.example/audio" />
                </body></html>
            """.trimIndent().toByteArray(),
            documentPath = "Text/chapter.xhtml",
            localLink = { href ->
                if (href.startsWith("#")) EpubReference("Text/chapter.xhtml", href.removePrefix("#")) else null
            },
            imageAllowed = { it == "local.png" },
            loadStyle = { href ->
                // This boundary receives candidates only. The package source reads manifest CSS.
                if (href != "book.css") null else {
                    requests.add(href)
                    "h2 { text-align: center; color: red; }".toByteArray()
                }
            },
        )
        val document = parseNormalizedChapter(clean, imageSource = { source ->
            if (source == "local.png") {
                ChapterImageSource.Local("a".repeat(64), "Text/chapter.xhtml", "Text/local.png")
            } else {
                ChapterImageSource.Unavailable
            }
        })

        assertEquals(listOf("book.css"), requests)
        assertEquals("ar", clean.attr("lang"))
        assertEquals("rtl", clean.attr("dir"))
        assertEquals("center", clean.selectFirst("h2")?.attr("data-reader-align"))
        assertEquals(listOf("local.png", ""), clean.select("img").map { it.attr("src") })
        assertEquals(listOf("Leaf", "Remote art"), clean.select("img").eachAttr("alt"))
        assertTrue(clean.select("base, script, form, iframe, audio, [onclick], [srcset], [style]").isEmpty())
        assertTrue(document.displayedText.contains("Readable word"))
        assertTrue(document.displayedText.contains("Return back"))
        assertFalse(document.displayedText.contains("Publisher chrome"))
        assertEquals("R", document.displayedText[document.anchors.getValue("note").textOffset].toString())
        assertEquals(listOf("#note", "https://example.org/article", "#start"), clean.select("a[href]").eachAttr("href"))
    }

    @Test
    fun keepsInlineRangesWhitespaceAndStableDestinationsAcrossDerivativeRoundtrip() = runBlocking {
        val clean = normalizeEpubXhtml(
            """
                <html><body>
                <style>
                .poetry { color: red; } p.line { white-space: pre-wrap; text-indent: 2em; }
                .raised { vertical-align: super; } .heavy { font-weight: 700; }
                </style>
                <section class="poetry"><p id="one" class="line">  Fir <em>🌱</em>

                   Pine</p><p id="two" class="line">  Oak</p></section>
                <p><span class="heavy">Stem<span class="raised">2</span></span></p>
                <figure><img src="leaf.png" alt="Leaf"/><figcaption id="caption">A <em>leaf</em></figcaption></figure>
                </body></html>
            """.trimIndent().toByteArray(),
            documentPath = "chapter.xhtml",
            localLink = { null },
            imageAllowed = { it == "leaf.png" },
        )
        val original = parseNormalizedChapter(clean)
        val derivative = parseEpubDerivative(clean.outerHtml().toByteArray()) {}
        val restored = parseNormalizedChapter(derivative)
        val verse = original.blocks.map { it.part }.filterIsInstance<ReaderChapterPart.Verbatim>()
        val prose = original.blocks.map { it.part }.filterIsInstance<ReaderChapterPart.Text>()
            .single { it.text.text.contains("Stem2") }.text as ReaderStyledText
        val seedling = (verse.first().text as ReaderStyledText).spans.single { it.style == ReaderInlineStyle.Italic }

        assertEquals(2, verse.size)
        assertTrue(verse.first().text.text.contains("\n\n"))
        assertEquals("🌱", verse.first().text.text.substring(seedling.start, seedling.end))
        assertEquals(2, seedling.end - seedling.start)
        assertTrue(prose.spans.any { it.style == ReaderInlineStyle.Bold && it.start == 0 && it.end == 5 })
        assertTrue(prose.spans.any { it.style == ReaderInlineStyle.Super && it.start == 4 && it.end == 5 })
        assertTrue(original.displayedText.substring(original.anchors.getValue("caption").textOffset).startsWith("A leaf"))
        assertEquals(original.displayedText, restored.displayedText)
        assertEquals(original.blocks.map { it.key }, restored.blocks.map { it.key })
        assertEquals(original.anchors, restored.anchors)
    }

    @Test
    fun degradesOversizedTablesInCellOrderAndMarksHeaders() = runBlocking {
        val cells = (1..MaxNativeTableColumns).joinToString("") { "<td>Cell $it</td>" }
        val clean = normalizeEpubXhtml(
            "<table><caption>Caption</caption><tr><th>Header</th>$cells</tr></table>".toByteArray(),
            "chapter.xhtml", { null }, { false },
        )
        val document = parseNormalizedChapter(clean)
        val text = document.displayedText
        val tableParts = document.blocks.map { it.part }.filterIsInstance<ReaderChapterPart.Table>()
        assertTrue(clean.selectFirst("table")?.hasAttr("data-reader-table-sequential") == true)
        assertTrue(tableParts.all { it.sequential })
        assertTrue(tableParts.first().rows.first().first().isHeader)
        assertTrue(text.indexOf("Caption") < text.indexOf("Header"))
        assertTrue(text.indexOf("Cell 1") < text.indexOf("Cell $MaxNativeTableColumns"))
    }

    @Test
    fun enforcesByteDepthNodeAndBlockBudgets() {
        fun normalize(bytes: ByteArray) = runBlocking { normalizeEpubXhtml(bytes, "book.xhtml", { null }, { false }) }
        assertThrows(EpubDocumentException::class.java) { normalize(ByteArray(MAX_EPUB_DOCUMENT_BYTES + 1)) }
        assertThrows(EpubDocumentException::class.java) {
            normalize(("<div>".repeat(MAX_EPUB_DOM_DEPTH + 1) + "Text" + "</div>".repeat(MAX_EPUB_DOM_DEPTH + 1)).toByteArray())
        }
        assertThrows(EpubDocumentException::class.java) {
            normalize("<span>x</span>".repeat(MAX_EPUB_DOM_NODES / 2 + 1).toByteArray())
        }
        assertThrows(EpubDocumentException::class.java) {
            normalize("<p>x</p>".repeat(MAX_EPUB_BLOCKS + 1).toByteArray())
        }
    }

    @Test
    fun ignoresOversizedCssAndPropagatesCancellation() = runBlocking {
        val clean = normalizeEpubXhtml(
            "<link rel=stylesheet href=style.css><p class=hidden>Still readable</p>".toByteArray(),
            "book.xhtml", { null }, { false },
            loadStyle = { (" ".repeat(MAX_EPUB_CSS_BYTES) + ".hidden { display: none; }").toByteArray() },
        )
        assertNotNull(clean.selectFirst("p"))
        assertThrows(CancellationException::class.java) {
            runBlocking {
                normalizeEpubXhtml("<p>Text</p>".toByteArray(), "book.xhtml", { null }, { false },
                    checkActive = { throw CancellationException() },
                )
            }
        }
        Unit
    }

    @Test
    fun checksImageDimensionsAndPixelProduct() {
        assertTrue(validImageBounds(4000, 4000))
        assertFalse(validImageBounds(4001, 4000))
        assertFalse(validImageBounds(8193, 1))
        assertFalse(validImageBounds(0, 1))
    }
}
