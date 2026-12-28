package eu.decentnewsroom.bookshelf.ui.epub

import eu.decentnewsroom.bookshelf.data.epub.EpubTocItem
import org.junit.Assert.assertEquals
import org.junit.Test

class EpubReaderContentsTest {
    private val contents = EpubReaderContents(
        listOf(
            EpubTocItem("Part one", 0, null),
            EpubTocItem("Beginning", 1, "text.xhtml#start"),
            EpubTocItem("Time", 1, "text.xhtml#%C4%8Das"),
            EpubTocItem("Part two", 0, "next.xhtml"),
            EpubTocItem("Afterword", 1, "next.xhtml#afterword"),
            EpubTocItem("Notes", 0, "notes.xhtml#top"),
        ),
    )

    @Test
    fun explicitAnchorWinsAndSelectionSurvivesUnanchoredUpdatesWithinTheResource() {
        assertEquals(2, contents.currentIndex("text.xhtml", "čas", previous = 1))
        assertEquals(2, contents.currentIndex("text.xhtml", null, previous = 2))
        assertEquals(1, contents.currentIndex("text.xhtml", "start", previous = 2))
    }

    @Test
    fun changingResourcesClearsTheOldSelectionWithoutGuessingBetweenAnchors() {
        assertEquals(3, contents.currentIndex("next.xhtml", null, previous = 2))
        assertEquals(-1, contents.currentIndex("text.xhtml", null, previous = 3))
        assertEquals(5, contents.currentIndex("notes.xhtml", null, previous = 3))
        assertEquals(-1, contents.currentIndex("cover.xhtml", null, previous = 5))
    }
}
