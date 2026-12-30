package eu.decentnewsroom.bookshelf.ui

import eu.decentnewsroom.bookshelf.ui.reader.withReaderParagraphSpacing
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTextFormattingTest {
    @Test
    fun addsABreakAfterEachParagraphRegardlessOfTagCaseOrWhitespace() {
        val html = "<p>First.</p><P>Second.</P >"
        assertEquals("<p>First.</p><br><P>Second.</P ><br>", html.withReaderParagraphSpacing())
    }
}
