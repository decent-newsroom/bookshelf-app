package eu.decentnewsroom.bookshelf.ui.narration

import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.narration.NarrationAnchor
import eu.decentnewsroom.bookshelf.narration.NarrationChapter
import eu.decentnewsroom.bookshelf.narration.NarrationChapterSource
import eu.decentnewsroom.bookshelf.narration.NarrationError
import eu.decentnewsroom.bookshelf.narration.NarrationException
import eu.decentnewsroom.bookshelf.narration.narrationKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListenStartTest {
    private val book = ReaderPublicationId.LocalEpub("a".repeat(64))
    private val visible = NarrationChapter(
        book, "Book", "Repeated", "first", book.sha256, "en", startOffset = 123,
    )
    private val saved = NarrationAnchor(book.narrationKey, "second", book.sha256, "p", 8, 24, "Sample")

    @Test fun defaultsToVisibleOffsetAndOnlyLoadsADifferentChapterForResume() = runBlocking {
        val requests = mutableListOf<String>()
        val current = visible.copy(source = object : NarrationChapterSource {
            override suspend fun next(chapter: NarrationChapter): NarrationChapter? = error("No prefetch")
            override suspend fun at(occurrence: String): NarrationChapter {
                requests.add(occurrence)
                return visible.copy(occurrence = occurrence, source = this)
            }
        })
        val options = current.startChoices(saved)
        assertEquals(listOf(ListenStart.Here, ListenStart.Chapter, ListenStart.Resume), options)
        assertEquals(current, current.listeningTarget(options.first(), saved))
        assertEquals(current.copy(startOffset = null), current.listeningTarget(ListenStart.Chapter, saved))
        assertEquals(emptyList<String>(), requests)
        val target = current.listeningTarget(ListenStart.Resume, saved)
        assertEquals(listOf("second"), requests)
        assertEquals("second", target.occurrence)
        assertEquals(saved, target.startAnchor)
        assertNull(target.startOffset)
    }

    @Test fun missingLayoutDefaultsToChapterAndSameOccurrenceResumeNeedsNoLookup() = runBlocking {
        val chapter = visible.copy(startOffset = null)
        val here = saved.copy(occurrence = chapter.occurrence)
        assertEquals(listOf(ListenStart.Chapter), chapter.startChoices(saved))
        assertEquals(listOf(ListenStart.Chapter, ListenStart.Resume), chapter.startChoices(here))
        assertEquals(chapter.copy(startAnchor = here), chapter.listeningTarget(ListenStart.Resume, here))
    }

    @Test fun mismatchedPublicationOrReturnedOccurrenceCannotStartPlayback() = runBlocking {
        val current = visible.copy(source = object : NarrationChapterSource {
            override suspend fun next(chapter: NarrationChapter): NarrationChapter? = null
            override suspend fun at(occurrence: String) = visible
        })
        val foreign = saved.copy(publicationKey = "another book")
        assertEquals(listOf(ListenStart.Here, ListenStart.Chapter), current.startChoices(foreign))
        val failure = runCatching { current.listeningTarget(ListenStart.Resume, saved) }.exceptionOrNull()
        assertEquals(NarrationError.ChapterUnavailable, (failure as? NarrationException)?.reason)
    }
}
