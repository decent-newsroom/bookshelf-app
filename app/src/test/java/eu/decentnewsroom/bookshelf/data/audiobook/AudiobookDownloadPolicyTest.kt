package eu.decentnewsroom.bookshelf.data.audiobook

import eu.decentnewsroom.bookshelf.data.connectivity.isPublicMediaUrl
import eu.decentnewsroom.bookshelf.domain.AudiobookTrack
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookDownloadPolicyTest {
    @Test
    fun repeatedOccurrencesReuseBytesButNewRecordingRevisionDoesNot() {
        val chapter = BookChapter(
            reference = ChapterReference("30041:author:chapter", "author", "chapter", null, null),
            position = 1,
            available = true,
            title = "Chapter one",
            summary = null,
            content = null,
            id = "chapter-event",
            createdAt = 10,
            audio = AudiobookTrack("https://archive.org/example.mp3", "audio/mpeg", 20, "Narrator"),
        )
        val cacheKey = audioCacheKey(chapter)
        assertEquals(cacheKey, audioCacheKey(chapter.copy(position = 12, occurrenceKey = "another/occurrence")))
        assertNotEquals(cacheKey, audioCacheKey(chapter.copy(id = "new-chapter-event")))
        assertNotEquals(cacheKey, audioCacheKey(chapter.copy(audio = chapter.audio?.copy(url = "https://archive.org/other.mp3"))))
        assertNull(audioCacheKey(chapter.copy(audio = null)))
    }

    @Test
    fun interruptedOrCancelledUpdateRetainsEarlierPlaylist() {
        val old = AudiobookEdition("old", paused = true)
        val replacement = AudiobookEdition("replacement")
        val staged = AudiobookAlbum(old, replacement)
        val needed = setOf("unchanged", "updated")

        assertEquals(staged, staged.adoptCompletedUpdate(needed, setOf("unchanged")))
        assertEquals(staged, staged.adoptCompletedUpdate(emptySet(), needed))
        val cancelled = staged.copy(pending = replacement.copy(paused = true))
        assertEquals(cancelled, cancelled.adoptCompletedUpdate(needed, needed))
        assertEquals(AudiobookAlbum(replacement), staged.adoptCompletedUpdate(needed, needed))
    }

    @Test
    fun restrictsMediaRequestTargetsBeforeConnecting() {
        assertTrue("https://archive.org/book.mp3".toHttpUrl().isPublicMediaUrl())
        assertTrue("https://[2606:4700:4700::1111]/book.mp3".toHttpUrl().isPublicMediaUrl())
        for (invalid in listOf(
            "http://archive.org/book.mp3",
            "https://user:password@archive.org/book.mp3",
            "https://127.0.0.1/book.mp3",
            "https://169.254.169.254/book.mp3",
            "https://192.168.10.1/book.mp3",
            "https://100.64.10.1/book.mp3",
            "https://[::1]/book.mp3",
            "https://[fd00::1]/book.mp3",
            "https://printer.local/book.mp3",
        )) assertFalse(invalid, invalid.toHttpUrl().isPublicMediaUrl())
    }
}
