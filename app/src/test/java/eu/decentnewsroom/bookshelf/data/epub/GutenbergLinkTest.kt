package eu.decentnewsroom.bookshelf.data.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GutenbergLinkTest {
    @Test fun recognizesGutenbergPathsAndIdentifiers() {
        assertEquals("1342", gutenbergIdFromUrl("https://www.gutenberg.org/ebooks/1342.epub.images"))
        assertEquals("1342", gutenbergIdFromUrl("https://www.gutenberg.org/files/1342/1342-0.epub"))
        assertEquals("1342", gutenbergIdFromUrl("https://www.gutenberg.org/cache/epub/1342/pg1342.epub"))
        assertEquals("1342", gutenbergIdFromIdentifier("pg1342-en"))
    }

    @Test fun rejectsUntrustedHostsAndUnrelatedPaths() {
        assertNull(gutenbergIdFromUrl("https://gutenberg.org.example/ebooks/1342"))
        assertNull(gutenbergIdFromUrl("http://gutenberg.org/ebooks/1342"))
        assertNull(gutenbergIdFromUrl("https://gutenberg.org/ebooks/13420x"))
        assertNull(gutenbergIdFromIdentifier("pg13420x"))
    }
}
