package eu.decentnewsroom.bookshelf.ui.library

import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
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

    @Test fun `local epubs follow saved books in default order and participate in title sort`() {
        val saved = listOf(book("nostr-1", "Zulu", "Alice"), book("nostr-2", "Middle", "Bob"))
        val epubs = listOf(EpubBook("first", "Alpha", "Cora"), EpubBook("second", "Beta", "Dana"))
        val all = saved.map { ShelfRow.Saved(it, emptySet(), null, false, null) } + epubs.map { ShelfRow.Local(it) }
        val first = ShelfRow.Local(epubs[0]).id
        val second = ShelfRow.Local(epubs[1]).id
        val nostrFirst = ShelfRow.Saved(saved[0], emptySet(), null, false, null).id
        val nostrSecond = ShelfRow.Saved(saved[1], emptySet(), null, false, null).id
        assertEquals(listOf(nostrFirst, nostrSecond, first, second), projectShelf(all, LibraryOptions()).map { it.id })
        assertEquals(listOf(first, second, nostrSecond, nostrFirst),
            projectShelf(all, LibraryOptions(sort = LibrarySort.TITLE)).map { it.id })
    }

    @Test fun `cached content matches participate in other filters`() {
        val books = listOf(book("a", "First", "Alice"), book("b", "Second", "Bob"))
        val options = LibraryOptions(query = "needle", authors = setOf("Alice"))
        assertEquals(listOf("a"), projectMyBooks(books, options, emptyMap(), emptyMap(), emptyMap(), setOf("a", "b")).map { it.coordinate })
    }

    @Test fun `default preserves bookshelf order through filtering and can reverse it`() {
        val books = listOf(book("c", "Third", "Alice"), book("a", "First", "Bob"), book("b", "Second", "Alice"))
        val options = LibraryOptions(authors = setOf("Alice"))
        assertEquals(listOf("c", "b"), projectMyBooks(books, options, emptyMap(), emptyMap(), emptyMap()).map { it.coordinate })
        assertEquals(listOf("b", "c"), projectMyBooks(books, options.copy(descending = true), emptyMap(), emptyMap(), emptyMap()).map { it.coordinate })
    }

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

    @Test fun `last opened defaults to most recent known reader activity`() {
        val books = listOf(book("a", "A", "Alice"), book("b", "B", "Bob"), book("c", "C", "Cora"))
        val progress = mapOf("a" to ReadingProgress("a", 0, 1, 100), "b" to ReadingProgress("b", 0, 1, 200))
        val options = LibraryOptions().selectSort(LibrarySort.OPENED)
        assertEquals(listOf("b", "a", "c"), projectMyBooks(books, options, emptyMap(), emptyMap(), progress).map { it.coordinate })
        assertEquals(listOf("a", "b", "c"), projectMyBooks(books, options.copy(descending = false), emptyMap(), emptyMap(), progress).map { it.coordinate })
        assertEquals(options, options.copy(descending = false).selectSort(LibrarySort.OPENED))
    }

    @Test fun `last opened sorts audiobook openings alongside text reader activity`() {
        val text = book("text", "Text", "Alice")
        val audio = book("audio", "Audio", "Bob").copy(type = "audiobook")
        val unknown = book("unknown", "Unknown", "Cora").copy(type = "audiobook")
        val progress = mapOf("text" to ReadingProgress("text", 0, 1, 100))
        val books = listOf(text, unknown, audio)
        val options = LibraryOptions().selectSort(LibrarySort.OPENED)
        val opened = mapOf("audio" to 200L)
        assertEquals(listOf("audio", "text", "unknown"), projectMyBooks(books, options, emptyMap(), emptyMap(), progress, audiobookOpenedAt = opened).map { it.coordinate })
        assertEquals(listOf("text", "audio", "unknown"), projectMyBooks(books, options.copy(descending = false), emptyMap(), emptyMap(), progress, audiobookOpenedAt = opened).map { it.coordinate })
    }

    @Test fun `clear filters preserves sort and grouping`() {
        val result = LibraryOptions(query = "a", sort = LibrarySort.OPENED, descending = true, authors = setOf("A"), labels = setOf("L"), hideRead = true, groupLabels = true).clearFilters()
        assertEquals(LibraryOptions(sort = LibrarySort.OPENED, descending = true, groupLabels = true), result)
    }

    @Test fun `grouped shelves use current labels and leave local EPUBs unlabelled`() {
        val saved = listOf(book("a", "One", "Alice"))
        val local = ShelfRow.Local(EpubBook("b", "Two", "Bob"))
        val state = MyBooksUiState(LibraryOptions(groupLabels = true), epubs = listOf(local))
        val active = state.project(saved, mapOf("a" to setOf("Z", "A")), emptyMap(), emptyMap(), emptyMap())
        assertEquals(2, active.size)
        assertEquals(listOf("A", "Z", "Unlabeled"), active.groups.map { it.first })
        assertEquals(listOf(local), active.groups.last().second)
        val signedOut = state.project(saved, emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(listOf("Unlabeled"), signedOut.groups.map { it.first })
        assertEquals(2, signedOut.groups.single().second.size)
        assertEquals(emptyList<String>(), signedOut.labels)
    }
}
