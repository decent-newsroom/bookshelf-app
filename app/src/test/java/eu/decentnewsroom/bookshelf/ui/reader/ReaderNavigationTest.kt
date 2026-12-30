package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.domain.*
import org.junit.Assert.*
import org.junit.Test

class ReaderNavigationTest {
    @Test fun listenResolvesTheVisibleOccurrenceAndSkipsOnlyHeadings() {
        val navigation = ReaderNavigation(detail())
        assertEquals(0, navigation.listenChapterAt(0))
        assertEquals(0, navigation.listenChapterAt(1))
        assertEquals(0, navigation.listenChapterAt(2))
        assertEquals(1, navigation.listenChapterAt(3))
        assertEquals(1, navigation.listenChapterAt(4))
        assertEquals(1, navigation.listenChapterAt(5))
    }

    @Test fun listenDoesNotSubstituteAnotherChapterForAnUnresolvedTarget() {
        val book = detail()
        val (part, first, act, second) = book.outline
        val missing = ReaderNavigation(book.copy(outline = listOf(part, first.copy(chapterIndex = null), act, second)))
        assertNull(missing.listenChapterAt(1))
        assertNull(missing.listenChapterAt(2))
        val emptyDivision = ReaderNavigation(book.copy(outline = listOf(part, act, first)))
        assertNull(emptyDivision.listenChapterAt(2))
    }

    @Test fun firstOpenShowsLeadingDivisionWhileExplicitTargetSkipsToChapter() {
        val navigation = ReaderNavigation(detail())
        val initial = eu.decentnewsroom.bookshelf.data.reader.ReadingProgress.initial("book", 2)
        assertEquals(1, navigation.initialListItem(initial, null))
        assertEquals(2, navigation.initialListItem(initial, 0))
        assertEquals(3, navigation.initialListItem(initial.copy(readerEntryKey = "act"), null))
        assertEquals(4, navigation.initialListItem(initial.copy(hasStarted = true, currentChapterIndex = 1), null))
    }
    @Test fun mixedEntriesHaveExplicitLeafTargetsAndAncestorSelection() {
        val navigation = ReaderNavigation(detail())
        assertEquals(2, navigation.listItemForChapter(0))
        assertEquals(4, navigation.listItemForChapter(1))
        assertEquals(3, navigation.listItemForEntry("act"))
        assertNull(navigation.chapterAt(1))
        assertNull(navigation.trackingChapterAt(3, false))
        assertEquals(1, navigation.trackingChapterAt(5, true))
        assertEquals(setOf("second", "act", "part"), navigation.activeKeys("second"))
    }

    @Test fun repeatedCoordinatesKeepDistinctOccurrenceTargetsAndOffsets() {
        val navigation = ReaderNavigation(detail())
        assertNotEquals(navigation.listItemForEntry("first"), navigation.listItemForEntry("second"))
        val tracker = ReaderResumePositionTracker(2, 0 to 0, navigation)
        assertEquals(1 to 73, tracker.observe(4, 73))
        assertNull(tracker.observe(3, 600))
        assertEquals(1 to 73, tracker.positionOnExit(5, 100))
    }

    @Test fun divisionOnlyOutlineNeverInventsAChapterOrEndpoint() {
        val divisions = detail().copy(chapters = emptyList(), outline = detail().outline.filter { it.isDivision })
        val navigation = ReaderNavigation(divisions)
        assertEquals(2, navigation.entries.size)
        assertEquals(2, navigation.listItemForEntry("act"))
        assertNull(navigation.trackingChapterAt(2, true))
        assertFalse(readerHasTerminalActions(true, 0, 0, false))
    }

    @Test fun legacyFlatDetailsKeepTheirChapterTargets() {
        val navigation = ReaderNavigation(detail().copy(outline = emptyList()))
        assertEquals(1, navigation.listItemForChapter(0))
        assertEquals(2, navigation.listItemForChapter(1))
        assertNull(navigation.trackingChapterAt(0, false))
        assertEquals(0, navigation.trackingChapterAt(1, false))
        assertEquals(1, navigation.trackingChapterAt(2, false))
        assertNull(navigation.trackingChapterAt(3, false))
        assertEquals(1, navigation.trackingChapterAt(3, true))
    }

    @Test fun detachedLayoutFlushesTheLastPositionWithoutInventingAnEndpoint() {
        val tracker = ReaderResumePositionTracker(2, 0 to 0, ReaderNavigation(detail()))
        val initial = ReaderObservation(0, 0, false, false)
        val detached = ReaderLayoutSnapshot(0, 0, false, false, 0)
        assertNull(tracker.observation(detached, null, initial, true, true, false))
        val chapter = tracker.observation(
            ReaderLayoutSnapshot(4, 97, true, true, 600), null, initial, true, true, true,
        )!!
        assertEquals(1, chapter.chapterIndex)
        assertEquals(97, chapter.scrollOffsetPx)
        val heading = tracker.observation(
            ReaderLayoutSnapshot(3, 10, true, true, 600), chapter, initial, true, true, true,
        )!!
        assertTrue(readerShouldPublishPosition(chapter, heading, false))
        assertEquals("act", heading.readerEntryKey)
        assertEquals(10, heading.readerEntryScrollOffsetPx)
        assertEquals(97, heading.scrollOffsetPx)
        assertNull(heading.trackingChapterIndex)
        assertFalse(heading.reachedEnd)
        assertSame(heading, tracker.observation(detached, heading, initial, true, true, false))
    }

    @Test fun terminalCardsRequireCompleteContentAndRetainTheLastChapterOffset() {
        val tracker = ReaderResumePositionTracker(2, 1 to 47, ReaderNavigation(detail()))
        val initial = ReaderObservation(1, 47, false, false)
        val terminal = ReaderLayoutSnapshot(5, 720, false, true, 600)
        val partial = tracker.observation(terminal, null, initial, false, true, false)!!
        assertFalse(partial.reachedEnd)
        assertNull(partial.trackingChapterIndex)
        val loaded = tracker.observation(terminal, partial, initial, true, true, false)!!
        assertTrue(loaded.reachedEnd)
        assertEquals(1, loaded.trackingChapterIndex)
        assertEquals(47, loaded.scrollOffsetPx)
        assertSame(loaded, tracker.observation(terminal.copy(viewportSizePx = 0), loaded, initial, true, true, false))
        val incomplete = tracker.observation(terminal.copy(viewportSizePx = 0), loaded, initial, false, false, false)!!
        assertFalse(incomplete.reachedEnd)
        assertNull(incomplete.trackingChapterIndex)
    }

    @Test fun contentsCollapsesNestedDivisionsWithoutChangingOccurrenceTargets() {
        val navigation = ReaderNavigation(detail())
        fun visible(expanded: Set<String>) = visibleReaderContents(navigation.entries, expanded).map { it.occurrenceKey }
        assertEquals(listOf("part"), visible(emptySet()))
        assertEquals(listOf("part", "first", "act"), visible(setOf("part")))
        assertEquals(listOf("part", "first", "act", "second"), visible(setOf("part", "act")))
        assertEquals(listOf("part"), visible(setOf("act")))
    }

    @Test fun contentsOpensActiveAncestorsAndKeepsUserExpansion() {
        val navigation = ReaderNavigation(detail())
        val expanded = expandedReaderContentsForActive(navigation.entries, setOf("other"), navigation.activeKeys("second"))
        assertEquals(setOf("other", "part", "act"), expanded)
        assertEquals(listOf("part", "first", "act", "second"),
            visibleReaderContents(navigation.entries, expanded).map { it.occurrenceKey })
    }

    @Test fun contentsExpandsRepeatedDivisionOccurrencesIndependentlyAndKeepsFlatEntriesVisible() {
        val book = detail()
        val original = book.outline
        val firstDivision = original[0]
        val secondDivision = firstDivision.copy(occurrenceKey = "part-again")
        val outline = listOf(
            firstDivision,
            original[1],
            secondDivision,
            original[3].copy(parentKey = "part-again", depth = 1),
            original[1].copy(occurrenceKey = "flat", parentKey = null, depth = 0),
        )
        val entries = ReaderNavigation(book.copy(outline = outline)).entries
        assertEquals(firstDivision.reference.coordinate, secondDivision.reference.coordinate)
        assertEquals(listOf("part", "first", "part-again", "flat"),
            visibleReaderContents(entries, setOf("part")).map { it.occurrenceKey })
        assertEquals(listOf("part", "part-again", "second", "flat"),
            visibleReaderContents(entries, setOf("part-again")).map { it.occurrenceKey })
    }

    private fun detail(): BookDetail {
        val reference = ChapterReference("30041:author:shared", "author", "shared", null, null)
        val chapters = listOf("first", "second").mapIndexed { i, key ->
            BookChapter(reference, i, true, "Chapter", null, "body", null, null, occurrenceKey = key)
        }
        val summary = BookSummary("id", "30040:author:root", "author", "root", "Root", null,
            emptyList(), null, null, null, null, null, "book", emptyList(), null, 1, 2, chapters.map { it.reference })
        fun division(key: String, parent: String? = null, depth: Int = 0) = PublicationOutlineNode(
            key, parent, PublicationChildReference(30040, "30040:author:$key", "author", key), depth, key,
        )
        return BookDetail(summary, chapters, 2, 0, false, listOf(
            division("part"),
            PublicationOutlineNode("first", "part", PublicationChildReference.fromChapter(reference), 1, "Chapter", chapterIndex = 0),
            division("act", "part", 1),
            PublicationOutlineNode("second", "act", PublicationChildReference.fromChapter(reference), 2, "Chapter", chapterIndex = 1),
        ))
    }
}
