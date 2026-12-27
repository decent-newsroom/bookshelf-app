package eu.decentnewsroom.bookshelf.data.bookshelf

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PersonalLabelStoreTest {
    @Test fun assignmentsPersistAndAccountsStaySeparate() = runBlocking {
        val root = Files.createTempDirectory("personal-labels").toFile()
        try {
            val store = PersonalLabelStore(root)
            store.setLabels("book-1", listOf(" Favourites ", "favourites", "History"))
            store.setOwner("USER")
            assertTrue(store.state.value.labelsByBook.isEmpty())
            store.setLabels("book-1", listOf("Work"))
            val reopened = PersonalLabelStore(root)
            assertEquals(listOf("Favourites", "History"), reopened.state.value.labelsByBook["book-1"])
            reopened.setOwner("user")
            assertEquals(listOf("Work"), reopened.state.value.labelsByBook["book-1"])
            reopened.setLabels("book-1", emptyList())
            assertTrue(PersonalLabelStore(root).also { it.setOwner("user") }.state.value.labelsByBook.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun corruptFileIsPreservedAndCannotBeOverwritten() = runBlocking {
        val root = Files.createTempDirectory("personal-labels-corrupt").toFile()
        try {
            val file = File(root, "bookshelf/personal-labels-v1.json")
            requireNotNull(file.parentFile).mkdirs()
            file.writeText("invalid")
            val store = PersonalLabelStore(root)
            assertNotNull(store.state.value.error)
            assertTrue(runCatching { store.setLabels("book", listOf("x")) }.isFailure)
            assertEquals("invalid", file.readText())
        } finally { root.deleteRecursively() }
    }
}
