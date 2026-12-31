package eu.decentnewsroom.bookshelf.data.epub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubContentsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val first = "OPS/Text/one two.xhtml"
    private val second = "OPS/Text/three.xhtml"
    private val navFile = "OPS/nav/list.xhtml"
    private val manifest = """
        <item id="first" href="Text/one%20two.xhtml" media-type="application/xhtml+xml"/>
        <item id="second" href="Text/three.xhtml" media-type="application/xhtml+xml"/>
    """
    private val order = "<itemref idref='first'/><itemref idref='second'/>"

    @Test
    fun epub2ReopensWithIsbnEvenWhenTheStoredIdentifierIsAUuid() {
        val file = book(
            packageAttributes = "version='2.0' unique-identifier='bookid' xmlns:opf='http://www.idpf.org/2007/opf'",
            metadata = """
                <dc:identifier id="bookid" opf:scheme="UUID">urn:uuid:349b407b-4324-427e-a758-ddbe3af9af10</dc:identifier>
                <dc:identifier opf:scheme="ISBN">0-8044-2957-x</dc:identifier>
                <dc:source>urn:isbn:9780306406157</dc:source>
            """,
        )
        val inspection = inspectEpub(file, hash(file), validateExpansion = true) {}
        assertEquals("urn:uuid:349b407b-4324-427e-a758-ddbe3af9af10", inspection.book.identifier)
        assertEquals("080442957X", inspection.index.isbn)
        assertEquals(inspection.index.isbn, reopen(file).isbn)
    }

    @Test
    fun epub3PrefersTheEditionIdentifierAndHonoursIdentifierRefinements() {
        val file = book(
            packageAttributes = "version='3.0' unique-identifier='edition'",
            metadata = """
                <dc:identifier>urn:isbn:9780306406157</dc:identifier>
                <dc:identifier id="edition">979-10-90636-07-1</dc:identifier>
                <meta refines="#edition" property="identifier-type" scheme="onix:codelist5">15</meta>
            """,
        )
        assertEquals("9791090636071", reopen(file).isbn)
        assertEquals("9780140328721", reopen(book(metadata = """
            <dc:identifier>9780306406157</dc:identifier>
            <dc:identifier scheme="eISBN">9780140328721</dc:identifier>
        """)).isbn)
    }

    @Test
    fun isbnFallbacksUseBookMetadataThenExplicitlyLabelledSources() {
        val source = "<dc:source>urn:isbn:9780306406157</dc:source>"
        assertEquals("9780306406157", reopen(book(metadata = source)).isbn)
        assertEquals("080442957X", reopen(book(metadata = source + """<meta name="ISBN" content="080442957X"/>""")).isbn)
        assertEquals("9780140328721", reopen(book(metadata = """<meta property="schema:isbn">9780140328721</meta>""")).isbn)
        assertEquals("0306406152", reopen(book(metadata = "<dc:identifier>0306406152</dc:identifier>")).isbn)
    }

    @Test
    fun unrelatedMetadataIsNeverUsedForTheBookIsbn() {
        val file = book(metadata = """
            <dc:identifier scheme="UUID">9780306406157</dc:identifier>
            <dc:identifier id="other">9780140328721</dc:identifier>
            <meta refines="#other" property="identifier-type" scheme="onix:codelist5">06</meta>
            <meta refines="#other" property="schema:isbn">9780140328721</meta>
            <dc:identifier>urn:isbn:9780306406158</dc:identifier>
            <dc:identifier>file:///local/9780306406157.epub</dc:identifier>
            <dc:description>ISBN: 9780306406157</dc:description>
            <dc:source>9780306406157</dc:source>
        """)
        assertNull(reopen(file).isbn)
    }

    @Test
    fun validatesAndReopensTheOriginalBytesWithDecodedNestedNavTargets() = runBlocking {
        val file = book(
            navFile to """
                <!DOCTYPE html><html><body>
                <nav epub:type="page-list"><a href="../Text/three.xhtml">Page 3</a></nav>
                <nav role="doc-toc"><ol><li><span>Part I</span><ol>
                  <li><a href="../Text/one two.xhtml#ž%20a"><b>One</b> &amp; two</a></li>
                  <li><a href="../Text/three.xhtml?x=1#notes">Three</a></li>
                </ol></li></ol></nav></body></html>
            """,
            first to "<p>Original words.</p>",
        )
        val digest = hash(file)
        val inspection = inspectEpub(file, digest, validateExpansion = true) {}
        val duplicate = temporary.newFile()
        Files.copy(file.toPath(), duplicate.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        assertEquals(digest, hash(duplicate))
        assertEquals("Garden notes", inspection.book.title)
        assertEquals("Bookshelf Reader", inspection.book.author)
        val open = inspectEpub(duplicate, digest, validateExpansion = false) {}.index
        val entries = open.contents
        assertEquals(listOf("Part I", "One & two", "Three"), entries.map { it.title })
        assertEquals(listOf(0, 1, 1), entries.map { it.depth })
        assertNull(entries[0].target)
        assertEquals(entries[0].key, entries[1].parentKey)
        assertEquals(EpubTarget(open.spine[0], "ž a"), entries[1].target)
        assertEquals(EpubTarget(open.spine[1], "notes"), entries[2].target)
        assertEquals("<p>Original words.</p>", open.read(first, 1024).toString(Charsets.UTF_8))
    }

    @Test
    fun pageListFallsThroughToNamespacedNcxEvenWithNonstandardExtension() {
        val index = reopen(book(
            navFile to """
                <nav epub:type="page-list"><a href="../Text/three.xhtml">Page three</a></nav>
            """,
            "OPS/index.xml" to """
                <!DOCTYPE ncx SYSTEM "https://example.invalid/ncx.dtd">
                <n:ncx xmlns:n="http://www.daisy.org/z3986/2005/ncx/" xmlns:p="urn:pages">
                  <p:navMap><p:navPoint><p:navLabel>Wrong namespace</p:navLabel><p:content src="Text/three.xhtml"/></p:navPoint></p:navMap>
                  <n:navMap>
                    <n:navPoint><n:navLabel><n:text>Introduction</n:text></n:navLabel><n:content src="Text/one%20two.xhtml"/>
                      <n:navPoint><n:navLabel><n:text>Details</n:text></n:navLabel><n:content src="Text/three.xhtml#details"/></n:navPoint>
                    </n:navPoint>
                  </n:navMap>
                </n:ncx>
            """,
        ))
        assertEquals(listOf("Introduction", "Details"), index.contents.map { it.title })
        assertEquals(index.contents[0].key, index.contents[1].parentKey)
        assertEquals(EpubTarget(index.spine[1], "details"), index.contents[1].target)
    }

    @Test
    fun partialEpub3NavKeepsPublisherLabelsAheadOfNcxAndFillsTheGap() {
        val index = reopen(book(
            navFile to """
                <html xmlns:sem="http://www.idpf.org/2007/ops"><body>
                  <nav sem:type="page-list"><a href="../Text/three.xhtml">Page three</a></nav>
                  <nav sem:type="toc"><a href="../Text/one%20two.xhtml#start">Publisher start</a></nav>
                </body></html>
            """,
            "OPS/index.xml" to """
                <ncx><navMap>
                  <navPoint><navLabel><text>Old first label</text></navLabel><content src="Text/one%20two.xhtml"/></navPoint>
                  <navPoint><navLabel><text>Old second label</text></navLabel><content src="Text/three.xhtml"/></navPoint>
                </navMap></ncx>
            """,
            second to "<h1>Ending</h1>",
        ))
        assertEquals(listOf("Publisher start", "Ending"), index.contents.map { it.title })
        assertEquals(EpubTarget(index.spine[0], "start"), index.contents.first().target)
    }

    @Test
    fun partialLegacyTocKeepsAliasesAndAddsEachUncoveredOccurrence() {
        val index = reopen(book(
            "OPS/legacy.xhtml" to """
                <body>
                  <p><a href="https://example.invalid/OPS/Text/three.xhtml">Remote</a></p>
                  <p><a href="//example.invalid/OPS/Text/three.xhtml">Remote</a></p>
                  <p><a href="%2E%2E/../OPS/Text/three.xhtml">Escape</a></p>
                  <p><a href="other.xhtml">Not readable</a></p>
                  <p><a href="Text/one%20two.xhtml#first">First</a></p>
                  <p><a href="Text/one%20two.xhtml#next">Next</a></p>
                </body>
            """,
            first to "<h1>Again</h1>",
            second to "<h1>Three</h1>",
            spine = order + "<itemref idref='first'/>",
        ))
        val entries = index.contents
        assertEquals(listOf("First", "Next", "Three", "Again"), entries.map { it.title })
        assertEquals(listOf(0, 0, 1, 2), entries.map { it.target!!.occurrence.ordinal })
        assertEquals(listOf("first", "next", null, null), entries.map { it.target!!.fragment })
        assertNotEquals(index.spine[0].key, index.spine[2].key)
        val reference = index.resolve(first, "#footnote")!!
        assertEquals(EpubTarget(index.spine[2], "footnote"), index.target(reference, index.spine[2]))
        assertEquals(EpubTarget(index.spine[0], "footnote"), index.target(reference, index.spine[1]))
    }

    @Test
    fun missingTocUsesSpineTitlesHeadingsAndSectionAnchors() {
        val index = reopen(book(
            first to "<html><head><title>Cover</title></head></html>",
            second to """
                <title>Book</title><h1>Introduction</h1>
                <section id="čas"><h2>Time</h2></section>
                <h2>Unaddressable</h2><h2 id="end">End</h2>
            """,
        ))
        assertEquals(listOf("Cover", "Introduction", "Time", "End"), index.contents.map { it.title })
        assertEquals(listOf(0, 0, 1, 1), index.contents.map { it.depth })
        assertEquals(listOf(null, null, "čas", "end"), index.contents.map { it.target?.fragment })
    }

    @Test
    fun repeatedDocumentTitlesRemainDistinguishableAndDeepNavFallsBack() {
        val index = reopen(book(
            navFile to "<nav role='doc-toc'>" + "<div>".repeat(100) +
                "<a href='../Text/one%20two.xhtml'>Hidden</a><a href='../Text/three.xhtml'>Text</a>",
            first to "<title>Same book</title><p>First</p>",
            second to "<title>Same book</title><p>Next</p>",
        ))
        assertEquals(listOf("Same book · 1", "Same book · 2"), index.contents.map { it.title })
    }

    @Test
    fun resolvesOnlyManifestResourcesAndPreservesAuxiliaryNotes() {
        val index = reopen(book(
            "OPS/Notes/notes.xhtml" to "<h1>Notes</h1>",
            "OPS/hidden.xhtml" to "<p>Not in the manifest</p>",
            extraManifest = """
                <item id="notes" href="Notes/notes.xhtml" media-type="application/xhtml+xml"/>
            """,
        ))
        val note = index.target(index.resolve(first, "../Notes/notes.xhtml#one")!!)!!
        assertEquals("OPS/Notes/notes.xhtml", note.occurrence.path)
        assertEquals(false, note.occurrence.linear)
        assertEquals(-1, note.occurrence.ordinal)
        assertEquals("one", note.fragment)
        assertNull(index.resolve(first, "../hidden.xhtml"))
        assertNull(index.resolve(first, "/OPS/Notes/notes.xhtml"))
    }

    @Test
    fun pathResolutionIsStrictAndDecodesOnce() {
        for (reference in listOf(
            "/OPS/Text/book.xhtml", "//host/book.xhtml", "C:/book.xhtml", "https://host/book.xhtml",
            "%2e%2e/%2e%2e/%2e%2e/book.xhtml", "../Text%2fbook.xhtml", "../Text%5cbook.xhtml",
            "broken%ab.xhtml", "broken%ZZ.xhtml", "broken%.xhtml", "#bad%",
        )) {
            assertNull(reference, resolveArchiveReference(first, reference))
        }
        assertEquals(EpubReference(first, "one two"), resolveArchiveReference(first, "#one%20two"))
        assertEquals(EpubReference("OPS/%2e%2e/book.xhtml", null), resolveArchiveReference(first, "../%252e%252e/book.xhtml"))
    }

    @Test
    fun rejectsUnsafePathsMalformedXmlAndAliases() {
        assertReason(EpubPackageException.Reason.INVALID, book("../escape.xhtml" to "<p>Escape</p>"))
        assertReason(EpubPackageException.Reason.INVALID, book(
            "OPS/Path" to "",
            "OPS/Path/child.xhtml" to "<p>Nested under a file.</p>",
        ))
        assertReason(EpubPackageException.Reason.INVALID, book("OPS/Text/three.xhtml/" to ""))
        assertReason(EpubPackageException.Reason.INVALID, book(
            extraManifest = "<item id='alias' href='./Text/one two.xhtml' media-type='application/xhtml+xml'/>",
        ))
        assertReason(EpubPackageException.Reason.INVALID, book(
            "META-INF/container.xml" to """<!DOCTYPE container [<!ENTITY x SYSTEM "file:///forbidden">]>
                <container><rootfiles><rootfile full-path="&x;"/></rootfiles></container>
            """,
        ))
        assertReason(EpubPackageException.Reason.INVALID, book("META-INF/container.xml" to "<container><rootfiles></container>"))
    }

    @Test
    fun rejectsArchiveEntryAndXmlNodeCountsAboveTheirLimits() {
        val tooManyEntries = Array(EPUB_MAX_ENTRIES) { "unreferenced/$it" to "" }
        assertReason(EpubPackageException.Reason.LIMIT, book(*tooManyEntries))
        assertReason(EpubPackageException.Reason.LIMIT, book(metadata = "<empty/>".repeat(100_001)))
    }

    @Test
    fun distinguishesFixedLayoutUnsupportedContentAndInvalidSpine() {
        assertReason(EpubPackageException.Reason.FIXED_LAYOUT, book(
            metadata = "<meta property='rendition:layout'>pre-paginated</meta>",
        ))
        assertReason(EpubPackageException.Reason.FIXED_LAYOUT, book(
            spine = "<itemref idref='first' properties='rendition:layout-pre-paginated'/>",
        ))
        assertReason(EpubPackageException.Reason.UNSUPPORTED, book(
            "OPS/illustration.svg" to "<svg/>",
            extraManifest = "<item id='art' href='illustration.svg' media-type='image/svg+xml'/>",
            spine = "<itemref idref='art'/>",
        ))
        assertReason(EpubPackageException.Reason.INVALID, book(spine = "<itemref idref='missing'/>"))
    }

    @Test
    fun fontObfuscationIsPermittedOnlyForAnUnusedManifestFont() {
        val actualFont = book(
            "OPS/Fonts/font.otf" to "opaque font bytes",
            "META-INF/encryption.xml" to encryption("OPS/Fonts/font.otf"),
            extraManifest = "<item id='font' href='Fonts/font.otf' media-type='font/otf'/>",
        )
        assertEquals("Garden notes", inspectEpub(actualFont, hash(actualFont), validateExpansion = true) {}.book.title)
        assertReason(EpubPackageException.Reason.DRM, book(
            "META-INF/encryption.xml" to encryption("OPS/Text/one%20two.xhtml"),
        ))
        assertReason(EpubPackageException.Reason.DRM, book(
            "META-INF/encryption.xml" to encryption("OPS/unlisted.otf"),
        ))
        assertReason(EpubPackageException.Reason.DRM, book(
            "META-INF/encryption.xml" to encryption("OPS/Text/one%20two.xhtml", "unsupported"),
        ))
    }

    @Test
    fun rejectsOversizedAndOverdeepMetadataAndPreservesCancellation() {
        assertReason(EpubPackageException.Reason.LIMIT, book(metadata = "<description>" + "x".repeat(4 * 1024 * 1024) + "</description>"))
        // The package and metadata elements account for the first two levels.
        fun nestedMetadata(levels: Int) = "<wrap>".repeat(levels) + "</wrap>".repeat(levels)
        val atLimit = book(metadata = nestedMetadata(254))
        assertEquals("Garden notes", inspectEpub(atLimit, hash(atLimit), validateExpansion = true) {}.book.title)
        assertReason(EpubPackageException.Reason.LIMIT, book(metadata = nestedMetadata(255)))
        val file = book()
        assertThrows(CancellationException::class.java) {
            inspectEpub(file, hash(file), validateExpansion = true) { throw CancellationException() }
        }
        assertThrows(CancellationException::class.java) {
            buildEpubOutline(
                reopen(file).spine,
                listOf(navFile to false),
                read = { _, _, _ -> throw CancellationException() },
                checkActive = {},
            )
        }
    }

    @Test
    fun actualChapterReadHonorsItsCallerBudget() {
        val index = reopen(book(first to "<p>First chapter</p>"))
        assertEquals(EpubPackageException.Reason.LIMIT, assertThrows(EpubPackageException::class.java) {
            runBlocking { index.read(first, 10) }
        }.reason)
    }

    private fun reopen(file: File): EpubPackage = inspectEpub(file, hash(file), validateExpansion = false) {}.index

    private fun hash(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun assertReason(reason: EpubPackageException.Reason, file: File) {
        assertEquals(reason, assertThrows(EpubPackageException::class.java) {
            inspectEpub(file, hash(file), validateExpansion = true) {}
        }.reason)
    }

    private fun encryption(path: String, algorithm: String = "http://www.idpf.org/2008/embedding"): String = """
        <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
                    xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
          <enc:EncryptedData>
            <enc:EncryptionMethod Algorithm="$algorithm"/>
            <enc:CipherData><enc:CipherReference URI="$path"/></enc:CipherData>
          </enc:EncryptedData>
        </encryption>
    """

    private fun book(
        vararg documents: Pair<String, String>,
        extraManifest: String = "",
        spine: String = order,
        metadata: String = "",
        packageAttributes: String = "version='3.0'",
    ): File {
        val overrides = documents.toMap()
        val entries = linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """
                <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
            """,
            "OPS/book.opf" to """
                <package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/" $packageAttributes>
                  <metadata><dc:title>Garden notes</dc:title><dc:creator>Bookshelf Reader</dc:creator>$metadata</metadata>
                  <manifest>
                    $manifest
                    <item id="nav" properties="scripted nav" href="nav/list.xhtml" media-type="application/xhtml+xml"/>
                    <item id="index" href="index.xml" media-type="application/x-dtbncx+xml"/>
                    <item id="legacy" href="legacy.xhtml" media-type="application/xhtml+xml"/>
                    $extraManifest
                  </manifest>
                  <spine toc="index">$spine</spine>
                  <guide><reference type="toc" href="legacy.xhtml"/></guide>
                </package>
            """,
            first to "<p>First chapter.</p>",
            second to "<p>Second chapter.</p>",
        ).apply { putAll(overrides) }
        return temporary.newFile().also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                entries.forEach { (path, text) ->
                    val bytes = text.trimIndent().toByteArray()
                    val entry = ZipEntry(path)
                    if (path == "mimetype") {
                        entry.method = ZipEntry.STORED
                        entry.size = bytes.size.toLong()
                        entry.crc = java.util.zip.CRC32().apply { update(bytes) }.value
                    }
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }
    }
}
