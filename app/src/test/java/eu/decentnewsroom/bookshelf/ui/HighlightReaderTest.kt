package eu.decentnewsroom.bookshelf.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HighlightReaderTest {
    @Test
    fun onlyUniqueSelectionsHaveUtf16Offsets() {
        val text = "📚 Read this, then read this again"
        assertEquals(3 until 7, uniquelySelectedRange(text, "Read"))
        assertNull(uniquelySelectedRange(text, "this"))
        assertNull(uniquelySelectedRange(text, "missing"))
    }
}
