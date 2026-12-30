package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.epub.EPUB_NORMALIZATION_VERSION
import eu.decentnewsroom.bookshelf.data.epub.EpubPosition
import eu.decentnewsroom.bookshelf.data.epub.EpubSpineOccurrence
import eu.decentnewsroom.bookshelf.data.epub.EpubTextAnchor
import eu.decentnewsroom.bookshelf.data.rendering.parseNormalizedChapter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class EpubSectionWindowTest {
    private val spine = List(4) { EpubSpineOccurrence(it, "Text/repeated.xhtml", true, "occurrence-$it") }
    private val note = EpubSpineOccurrence(4, "Text/note.xhtml", false, "note")
    private val document = parseNormalizedChapter(Jsoup.parseBodyFragment("<p>Example</p>").body())

    @Test fun focusUsesOccurrenceKeysAndAnAuxiliaryNoteAddsNoReadingProgress() = runBlocking {
        val window = EpubSectionWindow(spine, null) { document }
        window.focus(spine[1])
        assertEquals(setOf("occurrence-0", "occurrence-1", "occurrence-2"), window.sections.keys)
        window.focus(note)
        assertEquals(setOf("note"), window.sections.keys)
        assertEquals(listOf(0, 1, 2), window.verifiedOrdinals)
        window.focus(spine.last())
        assertEquals(setOf("occurrence-2", "occurrence-3"), window.sections.keys)
        assertEquals(listOf(0, 1, 2, 3), window.verifiedOrdinals)
    }

    @Test fun onlyCurrentLinearOrdinalsSurviveAndFailedSectionsNeedRetry() = runBlocking {
        val prior = EpubPosition(
            EpubTextAnchor(spine[0].key, "p", 0, "Example", 0), "layout", 10, 0.1f,
            normalizationVersion = EPUB_NORMALIZATION_VERSION, verifiedOrdinals = listOf(0, 1, 4),
        )
        val outdated = EpubSectionWindow(spine, prior.copy(normalizationVersion = -1)) { document }
        assertTrue(outdated.verifiedOrdinals.isEmpty())
        var failed = true
        val window = EpubSectionWindow(spine, prior) {
            if (failed) error("Unavailable")
            document
        }
        assertEquals(listOf(0, 1), window.verifiedOrdinals)
        assertTrue(window.load(spine[0]) is EpubSection.Unavailable)
        assertEquals(listOf(1), window.verifiedOrdinals)
        failed = false
        window.retry(spine[0])
        assertTrue(window.load(spine[0]) is EpubSection.Ready)
        assertEquals(listOf(0, 1), window.verifiedOrdinals)
    }

    @Test fun canceledLoadLeavesNoErrorOrVerificationRecord() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val window = EpubSectionWindow(spine, null) {
            started.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        val pending = launch { window.focus(spine.first()) }
        started.await()
        pending.cancelAndJoin()
        assertTrue(window.sections.isEmpty())
        assertTrue(window.verifiedOrdinals.isEmpty())
    }
}
