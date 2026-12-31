package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.runtime.mutableStateOf
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.narration.NarrationAnchor
import eu.decentnewsroom.bookshelf.narration.NarrationState
import org.junit.Assert.*
import org.junit.Test

class ReaderNarrationTest {
    private val book = ReaderPublicationId.Nostr("book")
    private val first = NarrationAnchor("nostr/book", "a", "v1", "p", 0, 5, "Hello")
    private val second = first.copy(occurrence = "b")
    private val speech = mutableStateOf(NarrationState(publication = book, anchor = first, sessionId = "1", playWhenReady = true))
    private var pauses = 0
    private var stops = 0
    private var clears = 0
    private val sync = ReaderNarration(
        book, speech, mutableStateOf(null), mutableStateOf(false),
        latest = { speech.value }, pause = { pauses++ }, stop = { stops++ }, clearReading = { clears++ },
    )

    @Test
    fun browseDetachesAcrossChaptersWithoutPausingOrRemovingTheMark() {
        assertEquals(first, sync.target)
        sync.moving()
        sync.browse()
        speech.value = speech.value.copy(anchor = second)
        assertEquals(second, sync.active)
        assertNull(sync.target)
        assertFalse(sync.suppressProgress)
        assertEquals(0, pauses)
        assertEquals(0, stops)
        sync.follow()
        assertEquals(second, sync.target)
        assertTrue(sync.suppressProgress)
    }

    @Test
    fun turningOffFollowingDoesNotSaveTheAutomaticallyShownLine() {
        sync.moving()
        sync.detach()
        assertTrue(sync.suppressProgress)
        assertFalse(sync.following)
        assertEquals(0, clears)
        sync.follow()
        assertEquals(first, sync.target)
        assertTrue(sync.following)
    }

    @Test
    fun bufferingAndStoppingDoNotFlushAnAutomaticViewportIntoReadingProgress() {
        sync.moving()
        speech.value = speech.value.copy(anchor = null)
        assertTrue(sync.suppressProgress)
        speech.value = NarrationState()
        assertTrue(sync.suppressProgress)
        sync.browse()
        assertFalse(sync.suppressProgress)
        assertEquals(1, clears)
    }

    @Test
    fun readHereFreezesTheRequestedAnchorAndStopsOnlyAfterItWasRevealed() {
        sync.browse()
        sync.readHere()
        assertEquals(1, pauses)
        speech.value = speech.value.copy(anchor = second)
        assertEquals(first, sync.target)
        sync.completeRead(second)
        assertEquals(0, stops)
        sync.completeRead(first)
        assertEquals(1, stops)
        assertFalse(sync.readingHere)
        assertTrue(sync.suppressProgress)
    }

    @Test
    fun aReplacedSessionCannotCompleteAnOldHandoffOrFollowAnotherBook() {
        sync.readHere()
        speech.value = speech.value.copy(sessionId = "2", publication = ReaderPublicationId.LocalEpub("book"))
        sync.completeRead(first)
        assertEquals(0, stops)
        assertNull(sync.active)
        assertNull(sync.target)
        assertFalse(sync.readingHere)
    }

    @Test
    fun restoreSurvivesReflowUntilDeliberateInput() {
        speech.value = NarrationState()
        sync.restoreReading(first)
        assertTrue(sync.suppressProgress)
        assertEquals(first, sync.restore)
        sync.browse()
        assertNull(sync.restore)
        assertEquals(1, clears)
        assertFalse(sync.suppressProgress)
    }
}
