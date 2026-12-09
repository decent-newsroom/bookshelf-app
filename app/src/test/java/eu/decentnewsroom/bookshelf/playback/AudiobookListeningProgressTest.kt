package eu.decentnewsroom.bookshelf.playback

import eu.decentnewsroom.bookshelf.data.audiobook.audioCacheKey
import eu.decentnewsroom.bookshelf.data.audiobook.audioPlaylistRevision
import eu.decentnewsroom.bookshelf.domain.AudiobookTrack
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookListeningProgressTest {
    private val first = chapter(1, 35)
    private val second = chapter(2, 65)
    private val checkpoint = AudiobookCheckpoint(second.occurrenceKey, checkNotNull(audioCacheKey(second)), 15_000)
    private val detail = BookDetail(
        summary = BookSummary(
            id = "book-event",
            coordinate = "30040:publisher:book",
            pubkey = "publisher",
            identifier = "book",
            title = "Book",
            summary = null,
            authors = emptyList(),
            coverImageUrl = null,
            sourceUrl = null,
            language = null,
            releaseDate = null,
            version = null,
            type = "audiobook",
            topics = emptyList(),
            relay = null,
            createdAt = 0,
            chapterCount = 2,
            chapterRefs = listOf(first.reference, second.reference),
        ),
        chapters = listOf(first, second),
        availableChapterCount = 2,
        missingChapterCount = 0,
        truncated = false,
    )

    @Test
    fun legacyCheckpointShowsChapterTimeAndDurationWeightedProgress() {
        val saved = Json.decodeFromString(
            AudiobookCheckpoint.serializer(),
            """{"chapterKey":"${checkpoint.chapterKey}","recordingKey":"${checkpoint.recordingKey}","positionMs":15000}""",
        )
        val progress = checkNotNull(audiobookListeningProgress(detail, saved))
        assertEquals(2, progress.chapterNumber)
        assertEquals(2, progress.chapterCount)
        assertEquals(15_000L, progress.positionMs)
        assertEquals(0.5f, checkNotNull(progress.fraction), 0.0001f)
        assertNull(audiobookListeningProgress(detail, null))
    }

    @Test
    fun unknownDurationOrIncompleteOrderStillShowsTheResumePosition() {
        val unknownLength = detail.copy(chapters = listOf(first.copy(audio = first.audio?.copy(durationSeconds = null)), second))
        val progress = checkNotNull(audiobookListeningProgress(unknownLength, checkpoint))
        assertNull(progress.fraction)
        assertEquals(15_000L, progress.positionMs)
        assertEquals(2, progress.chapterNumber)

        val partial = detail.copy(summary = detail.summary.copy(sectionStreamKnown = false))
        val partialProgress = checkNotNull(audiobookListeningProgress(partial, checkpoint))
        assertNull(partialProgress.chapterNumber)
        assertNull(partialProgress.fraction)
        assertEquals(second.title, partialProgress.chapterTitle)
    }

    @Test
    fun finishedIndicatorAppliesOnlyToTheSamePlayableEdition() {
        val ended = checkpoint.copy(endedPlaylistRevision = audioPlaylistRevision(detail))
        val finished = checkNotNull(audiobookListeningProgress(detail, ended))
        assertTrue(finished.isFinished)
        assertEquals(1f, checkNotNull(finished.fraction), 0f)

        val revised = detail.copy(chapters = listOf(first, second.copy(id = "new-recording")))
        val revisedProgress = checkNotNull(audiobookListeningProgress(revised, ended))
        assertFalse(revisedProgress.isFinished)
        assertEquals(0L, revisedProgress.positionMs)
        assertEquals(0.35f, checkNotNull(revisedProgress.fraction), 0.0001f)
    }

    private fun chapter(position: Int, duration: Long) = BookChapter(
        reference = ChapterReference("30041:publisher:chapter-$position", "publisher", "chapter-$position", null, null),
        position = position,
        available = true,
        title = "Chapter $position",
        summary = null,
        content = null,
        id = "recording-$position",
        createdAt = 0,
        audio = AudiobookTrack("https://archive.org/chapter-$position.mp3", "audio/mpeg", duration, null),
    )
}
