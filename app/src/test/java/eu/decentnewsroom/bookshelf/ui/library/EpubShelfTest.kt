package eu.decentnewsroom.bookshelf.ui.library

import androidx.lifecycle.SavedStateHandle
import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubShelfTest {
    private val owner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val state = MutableStateFlow(MyBooksUiState(LibraryOptions()))
    private val saved = SavedStateHandle()
    private val installed = linkedMapOf<String, EpubBook>()
    private var reads = 0

    private fun install(name: String): EpubBook =
        installed.getOrPut(name) { EpubBook(id = name, title = name, author = "Author") }

    private fun readRows(): List<ShelfRow.Local> {
        reads++
        return installed.values.map { ShelfRow.Local(it) }
    }

    private val shelf = EpubShelf(owner, state, saved) { readRows() }

    @After fun close() = owner.cancel()

    @Test fun failedFilesAreNumberedWithoutSkippingLaterFilesAndRetryClearsTheNotice() {
        shelf.importFiles(listOf("first", "broken", "third", "missing")) { file ->
            if (file == "broken") throw IOException("Invalid EPUB")
            if (file == "missing") throw IOException()
            install(file)
        }
        assertEquals(listOf("first", "third"), state.value.epubs.map { it.title })
        assertEquals("EPUB 2  -  Invalid EPUB\nEPUB 4  -  Could not import this file.", state.value.epubError)
        assertFalse(state.value.importing)
        shelf.importFiles(listOf("broken", "third")) { install(it) }
        assertEquals(listOf("first", "third", "broken"), state.value.epubs.map { it.title })
        assertNull(state.value.epubError)
        assertEquals(2, reads)
    }

    @Test fun cancellingRouteRefreshDoesNotCancelConfirmedImportOrClearEditedLink() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val submitted = "https://example.test/first.epub"
        val edited = "https://example.test/second.epub"
        shelf.updateLink(submitted)
        shelf.importLink(submitted) {
            gate.await()
            install(it)
        }
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) { shelf.refresh() }
        assertTrue(state.value.importing)
        assertEquals(0, reads)
        refresh.cancelAndJoin()
        shelf.updateLink(edited)
        gate.complete(Unit)
        assertEquals(submitted, state.value.epubs.single().title)
        assertEquals(edited, shelf.link.value)
        assertFalse(state.value.importing)
        assertEquals(1, reads)
    }

    @Test fun interruptedBatchStopsAtTheCurrentFileAndReentryReadsOnlyCommittedImports() = runBlocking {
        val attempts = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        shelf.importFiles(listOf("first", "second", "third")) {
            attempts.add(it)
            if (it == "second") gate.await()
            install(it)
        }
        assertTrue(state.value.importing)
        owner.cancel()
        assertFalse(state.value.importing)
        assertNull(state.value.epubError)
        assertEquals(listOf("first", "second"), attempts)
        assertTrue(saved.keys().all { it == "epubLink" })

        val restored = MutableStateFlow(MyBooksUiState(LibraryOptions()))
        val reopened = EpubShelf(this, restored, SavedStateHandle()) { readRows() }
        reopened.refresh()
        assertEquals(listOf("first"), restored.value.epubs.map { it.title })
        assertEquals(listOf("first", "second"), attempts)
    }

    @Test fun interruptedLinkRestoresOnlyTheDraftAndRequiresExplicitRetry() {
        val submitted = "https://example.test/book.epub"
        val gate = CompletableDeferred<Unit>()
        var attempts = 0
        shelf.updateLink(submitted)
        shelf.importLink(submitted) {
            attempts++
            gate.await()
            install(it)
        }
        owner.cancel()
        assertFalse(state.value.importing)
        assertTrue(installed.isEmpty())
        assertEquals(setOf("epubLink"), saved.keys())

        val nextOwner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val restored = SavedStateHandle(mapOf("epubLink" to saved.get<String>("epubLink")))
            val nextState = MutableStateFlow(MyBooksUiState(LibraryOptions()))
            val reopened = EpubShelf(nextOwner, nextState, restored) { readRows() }
            assertEquals(submitted, reopened.link.value)
            assertEquals(1, attempts)
            reopened.importLink(reopened.link.value) { throw IOException("Offline") }
            assertEquals(submitted, reopened.link.value)
            assertEquals("Offline", nextState.value.epubError)
            reopened.importLink(reopened.link.value) { install(it) }
            assertEquals("", reopened.link.value)
            assertNull(nextState.value.epubError)
            assertEquals(submitted, nextState.value.epubs.single().title)
        } finally {
            nextOwner.cancel()
        }
    }
}
