package eu.decentnewsroom.bookshelf.ui.library

import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.domain.BookSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class MyBooksProjectionTest {
    private fun book(id: String, title: String, author: String) = BookSummary(
        id = id, coordinate = id, pubkey = "author", identifier = id, title = title,
        summary = null, authors = listOf(author), coverImageUrl = null, sourceUrl = null,
        language = null, releaseDate = null, version = null, type = "book", topics = emptyList(),
        relay = null, createdAt = 0, chapterCount = 0, chapterRefs = emptyList(),
    )

    @Test fun `combines categories while matching any selection in each category`() {
        val books = listOf(book("a", "First", "Alice"), book("b", "Second", "Bob"), book("c", "Third", "Alice"))
        val options = LibraryOptions(query = "i", authors = setOf("Alice", "Bob"), labels = setOf("Favorites"), hideRead = true)
        val result = projectMyBooks(books, options, mapOf("a" to setOf("Favorites"), "c" to setOf("Favorites")),
            mapOf("c" to BookReadingPresentation(true, 1f, true)), emptyMap())
        assertEquals(listOf("a"), result.map { it.coordinate })
    }

    @Test fun `unknown progress stays last in both directions`() {
        val books = listOf(book("a", "A", "Alice"), book("b", "B", "Bob"), book("c", "C", "Cora"))
        val progress = mapOf("a" to BookReadingPresentation(true, 0.1f, false), "b" to BookReadingPresentation(true, 0.8f, false))
        assertEquals(listOf("a", "b", "c"), projectMyBooks(books, LibraryOptions(sort = LibrarySort.PROGRESS), emptyMap(), progress, emptyMap()).map { it.coordinate })
        assertEquals(listOf("b", "a", "c"), projectMyBooks(books, LibraryOptions(sort = LibrarySort.PROGRESS, descending = true), emptyMap(), progress, emptyMap()).map { it.coordinate })
    }

    @Test fun `clear filters preserves sort and grouping`() {
        val result = LibraryOptions(query = "a", sort = LibrarySort.OPENED, descending = true, authors = setOf("A"), labels = setOf("L"), hideRead = true, groupLabels = true).clearFilters()
        assertEquals(LibraryOptions(sort = LibrarySort.OPENED, descending = true, groupLabels = true), result)
    }
}
