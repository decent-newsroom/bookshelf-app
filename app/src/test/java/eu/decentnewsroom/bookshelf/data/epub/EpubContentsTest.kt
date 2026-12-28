package eu.decentnewsroom.bookshelf.data.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubContentsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val first = "OPS/Text/one%20two.xhtml"
    private val second = "OPS/Text/three.xhtml"
    private val spine = listOf(first, second)

    @Test
    fun roleOnlyNavPreservesGroupsAndEncodedTargetsWithoutUsingPageList() {
        val file = book("OPS/nav/list.xhtml" to """
            <!DOCTYPE html><html><body>
            <nav epub:type="page-list"><a href="../Text/three.xhtml">Page 3</a></nav>
            <nav role="doc-toc"><ol><li><span>Part I</span><ol>
              <li><a href="../Text/one two.xhtml#ž%20a"><b>One</b> &amp; two</a></li>
              <li><a href="../Text/three.xhtml?x=1#notes">Three</a></li>
            </ol></li></ol></nav></body></html>
        """)
        assertEquals(
            listOf(
                EpubTocItem("Part I", 0, null),
                EpubTocItem("One & two", 1, "$first#%C5%BE%20a"),
                EpubTocItem("Three", 1, "$second#notes"),
            ),
            recoverEpubContents(file, spine),
        )
    }

    @Test
    fun loneStartOrPageListFallsThroughToNestedNcxEvenWithNonstandardExtension() {
        val file = book(
            "OPS/nav/list.xhtml" to """
                <nav epub:type="page-list"><a href="../Text/three.xhtml">Page three</a></nav>
                <nav epub:type="toc"><ol><li><a href="../Text/one%20two.xhtml">Start</a></li></ol></nav>
            """,
            "OPS/index.xml" to """
                <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap>
                  <navPoint><navLabel><text>Introduction</text></navLabel><content src="Text/one%20two.xhtml"/>
                    <navPoint><navLabel><text>Details</text></navLabel><content src="Text/three.xhtml#details"/></navPoint>
                  </navPoint>
                </navMap></ncx>
            """,
        )
        assertEquals(
            listOf(EpubTocItem("Introduction", 0, first), EpubTocItem("Details", 1, "$second#details")),
            recoverEpubContents(file, spine),
        )
    }

    @Test
    fun legacyGuideFiltersExternalEscapingAndNonSpineLinks() {
        val file = book("OPS/legacy.xhtml" to """
            <body>
              <p><a href="https://example.com/OPS/Text/three.xhtml">Remote</a></p>
              <p><a href="//example.com/OPS/Text/three.xhtml">Remote</a></p>
              <p><a href="%2E%2E/../OPS/Text/three.xhtml">Escape</a></p>
              <p><a href="other.xhtml">Not readable</a></p>
              <p><a href="Text/one%20two.xhtml#first">First</a></p>
              <p><a href="Text/one%20two.xhtml#next">Next</a></p>
            </body>
        """)
        assertEquals(
            listOf(EpubTocItem("First", 0, "$first#first"), EpubTocItem("Next", 0, "$first#next")),
            recoverEpubContents(file, spine),
        )
    }

    @Test
    fun missingTocUsesSpineTitlesHeadingsAndSectionAnchors() {
        val file = book(
            "OPS/Text/one two.xhtml" to "<html><head><title>Cover</title></head></html>",
            second to """
                <title>Book</title><h1>Introduction</h1>
                <section id="čas"><h2>Time</h2></section>
                <h2>Unaddressable</h2><h2 id="end">End</h2>
            """,
        )
        assertEquals(
            listOf(
                EpubTocItem("Cover", 0, first),
                EpubTocItem("Introduction", 0, second),
                EpubTocItem("Time", 0, "$second#%C4%8Das"),
                EpubTocItem("End", 0, "$second#end"),
            ),
            recoverEpubContents(file, spine),
        )
    }

    @Test
    fun repeatedDocumentTitlesRemainDistinguishable() {
        val file = book(
            "OPS/Text/one two.xhtml" to "<title>Same book</title><p>First</p>",
            second to "<title>Same book</title><p>Next</p>",
        )
        assertEquals(
            listOf("Same book · 1", "Same book · 2"),
            recoverEpubContents(file, spine).map { it.title },
        )
    }

    @Test
    fun deepMarkupAndUntitledDocumentsStillProvideSpineNavigation() {
        val file = book(
            "OPS/nav/list.xhtml" to "<nav role='doc-toc'>" + "<div>".repeat(100) +
                "<a href='../Text/one%20two.xhtml'>Hidden</a><a href='../Text/three.xhtml'>Text</a>",
            "OPS/Text/one two.xhtml" to "<p>Body</p>",
            second to "<h1>Ending</h1>",
        )
        assertEquals(
            listOf(EpubTocItem("Section 1", 0, first), EpubTocItem("Ending", 0, second)),
            recoverEpubContents(file, spine),
        )
    }

    @Test
    fun duplicateTargetsAndGroupsDoNotMakeAnIncompleteOutlineUsable() {
        val items = listOf(EpubTocItem("Group", 0, null), EpubTocItem("Start", 1, first), EpubTocItem("Again", 1, first))
        assertTrue(items.hasUsableContents(spineSize = 1))
        assertFalse(items.hasUsableContents(spineSize = 2))
        assertFalse(emptyList<EpubTocItem>().hasUsableContents(spineSize = 1))
    }

    private fun book(vararg documents: Pair<String, String>): File {
        val file = temporary.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.trimIndent().toByteArray())
                zip.closeEntry()
            }
            add("META-INF/container.xml", "<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>")
            add("OPS/book.opf", """
                <package xmlns="http://www.idpf.org/2007/opf">
                  <manifest>
                    <item id="nav" properties="scripted nav" href="nav/list.xhtml" media-type="application/xhtml+xml"/>
                    <item id="index" href="index.xml" media-type="application/x-dtbncx+xml"/>
                  </manifest>
                  <spine toc="index"/>
                  <guide><reference type="toc" href="legacy.xhtml"/></guide>
                </package>
            """)
            documents.forEach { (path, text) -> add(path, text) }
        }
        return file
    }
}
