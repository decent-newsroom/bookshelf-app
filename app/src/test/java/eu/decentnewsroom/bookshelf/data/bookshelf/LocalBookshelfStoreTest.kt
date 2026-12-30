package eu.decentnewsroom.bookshelf.data.bookshelf

import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.testBook
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalBookshelfStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root

    @Test
    fun refreshedMetadataPreservesDirectoryAndDoesNotRestoreRemovedMembership() = runBlocking {
        val store = LocalBookshelfStore(root)
        val original = bookSummary("book", "1")
        val refreshed = original.copy(id = "2".repeat(64), title = "Updated title", createdAt = 2)
        store.toggle(original)
        val tags = store.directoryTags.value
        store.updateSavedSummary(refreshed)
        assertEquals(tags, store.directoryTags.value)
        assertEquals(listOf(refreshed), LocalBookshelfStore(root).savedBooks.value)
        store.toggle(refreshed)
        store.updateSavedSummary(refreshed)
        assertTrue(store.savedBooks.value.isEmpty())
    }

    @Test
    fun signedOutSaveAndRemovePersistAcrossStoreRecreation() = runBlocking {
        val book = bookSummary("local-book", "1")
        val firstStore = LocalBookshelfStore(root)

        val saved = firstStore.toggle(book)

        assertTrue(saved.isSaved)
        assertEquals(listOf(book), LocalBookshelfStore(root).savedBooks.value)
        assertFalse(File(root, "bookshelf/local-v1.json.tmp").exists())

        val removed = LocalBookshelfStore(root).toggle(book)

        assertFalse(removed.isSaved)
        assertTrue(LocalBookshelfStore(root).savedBooks.value.isEmpty())
    }

    @Test
    fun ensureSavedPersistsWithoutRemovingAnExistingBook() = runBlocking {
        val book = bookSummary("gutenberg", "1")
        val store = LocalBookshelfStore(root)
        assertTrue(store.ensureSaved(book)!!.isSaved)
        val tags = store.directoryTags.value
        assertNull(store.ensureSaved(book))
        assertEquals(tags, store.directoryTags.value)
        assertEquals(listOf(book), LocalBookshelfStore(root).savedBooks.value)
    }

    @Test
    fun remoteMergeKeepsExistingDeviceBooks() = runBlocking {
        val localBook = bookSummary("local-book", "1")
        val remoteBook = bookSummary("remote-book", "2")
        val store = LocalBookshelfStore(root)
        store.toggle(localBook)
        val remoteTags =
            BookshelfDirectoryRules.toggleBook(
                BookshelfDirectoryRules.emptyTags(),
                remoteBook,
            )

        store.merge(remoteTags, listOf(remoteBook))

        assertEquals(
            setOf(localBook.coordinate, remoteBook.coordinate),
            LocalBookshelfStore(root).savedBooks.value.map(BookSummary::coordinate).toSet(),
        )
    }

    @Test
    fun corruptStorageStartsWithAnEmptyUsableBookshelf() = runBlocking {
        val file = File(root, "bookshelf/local-v1.json")
        requireNotNull(file.parentFile).mkdirs()
        file.writeText("not json")

        val store = LocalBookshelfStore(root)

        assertTrue(store.savedBooks.value.isEmpty())
        assertEquals(BookshelfDirectoryRules.emptyTags(), store.directoryTags.value)
        assertTrue(store.toggle(bookSummary("recovered", "3")).isSaved)
    }

    private fun bookSummary(identifier: String, keyDigit: String): BookSummary {
        val pubkey = keyDigit.repeat(64)
        val eventId = identifier.first().code.toString(16).padStart(2, '0').repeat(32)

        return testBook(id = eventId, pubkey = pubkey, identifier = identifier).copy(
            title = identifier, authors = listOf("An Author"), relay = "wss://relay.example", chapterCount = 1,
        )
    }
}
