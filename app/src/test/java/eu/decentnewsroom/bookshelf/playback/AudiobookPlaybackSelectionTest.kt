package eu.decentnewsroom.bookshelf.playback

import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import org.junit.Assert.assertEquals
import org.junit.Test

class AudiobookPlaybackSelectionTest {
    @Test
    fun `bookmark restores the correct repeated occurrence and recording revision`() {
        val first = chapter("first occurrence", "old")
        val repeated = chapter("second occurrence", "old")
        val tracks = listOf(first, repeated)
        val saved = AudiobookCheckpoint(repeated.occurrenceKey, "old", 15_000)

        assertEquals(AudiobookSelection(repeated.occurrenceKey, 15_000), select(tracks, saved))
        assertEquals(AudiobookSelection(repeated.occurrenceKey), select(listOf(first, repeated.copy(id = "new")), saved))
        assertEquals(AudiobookSelection(first.occurrenceKey), select(listOf(first), saved))
    }

    @Test
    fun `explicit selection wins while a missing target falls back to the bookmark`() {
        val first = chapter("first", "1")
        val second = chapter("second", "2")
        val tracks = listOf(first, second)
        val saved = AudiobookCheckpoint(second.occurrenceKey, "2", 20_000)

        assertEquals(AudiobookSelection(first.occurrenceKey), select(tracks, saved, first.occurrenceKey))
        assertEquals(AudiobookSelection(second.occurrenceKey, 20_000), select(tracks, saved, "missing"))
        assertEquals(AudiobookSelection(null), select(emptyList(), saved))
    }

    @Test
    fun `offline queue keeps contiguous downloads and allows tapping a later chapter`() {
        val tracks = (0..5).map { chapter("occurrence-$it", "recording-$it") }
        val downloaded = setOf(tracks[0], tracks[1], tracks[3], tracks[4])

        assertEquals(0..1, audiobookQueueWindow(tracks, 0) { it in downloaded })
        assertEquals(3..4, audiobookQueueWindow(tracks, 4) { it in downloaded })
        assertEquals(0..5, audiobookQueueWindow(tracks, 2) { true })
    }

    private fun select(tracks: List<BookChapter>, saved: AudiobookCheckpoint, requested: String? = null) =
        audiobookSelection(tracks, requested, saved, BookChapter::id)

    private fun chapter(key: String, recordingId: String) = BookChapter(
        reference = ChapterReference("30041:author:chapter", "author", "chapter", null, null),
        position = 1,
        available = true,
        title = "Chapter",
        summary = null,
        content = null,
        id = recordingId,
        createdAt = 0,
        occurrenceKey = key,
    )
}
