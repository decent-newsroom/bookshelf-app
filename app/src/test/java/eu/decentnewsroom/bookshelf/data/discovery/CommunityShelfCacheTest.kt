package eu.decentnewsroom.bookshelf.data.discovery

import eu.decentnewsroom.bookshelf.data.nostr.communityDirectoryFilter
import eu.decentnewsroom.bookshelf.data.nostr.communityShelfFilter
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommunityShelfCacheTest {
    private val author = "a".repeat(64)
    private val book = BookSummary(
        "1".repeat(64), "30040:$author:book", author, "book", "Book", null,
        emptyList(), null, null, null, null, null, "book", emptyList(), null, 0, 0, emptyList(),
    )
    private val event = NostrEvent("first", author, 900, 30045,
        listOf(listOf("d", "classics"), listOf("a", book.coordinate)))
    private val cached = CommunitySnapshot(emptyList(), true, 1000, 1100,
        listOf(event), mapOf(event.id to listOf(book)))

    @Test fun browsingTargetsOneAuthorAndIdentifier() {
        val filter = communityShelfFilter(author, "classics")
        assertEquals(listOf(30045), filter.kinds)
        assertEquals(listOf(author), filter.authors)
        assertEquals(mapOf("d" to listOf("classics")), filter.tags)
        assertEquals(1, filter.limit)
    }

    @Test fun expandedShelfSurvivesRestartWithoutExpandingHomePreview() {
        val books = (1..30).map { book.copy(coordinate = "30040:$author:book-$it") }
        val revised = event.copy(id = "expanded", createdAt = 1200,
            tags = event.tags.take(1) + books.map { listOf("a", it.coordinate) })
        val saved = cached.withDetail(revised, books.reversed() + book)
        val restored = Json.decodeFromString<CommunitySnapshot>(Json.encodeToString(saved))
        assertEquals(books, restored.details[revised.id])
        assertEquals(books.take(24), restored.shelves().single().books)
        assertEquals(cached.checkedAt, restored.checkedAt)
        assertEquals(restored, restored.withDetail(event, listOf(book)))
    }

    @Test fun emptyRevisionClearsBothPreviewAndExpandedBooks() {
        val emptied = event.copy(id = "empty", createdAt = 1200, tags = event.tags.take(1))
        val saved = cached.withDetail(event, listOf(book)).withDetail(emptied, listOf(book))
        assertEquals(emptyList<CommunityShelf>(), saved.shelves())
        assertEquals(mapOf(emptied.id to emptyList<BookSummary>()), saved.details)
    }

    @Test fun weeklyRefreshDoesNotSlideWithTopUps() {
        val filter = communityDirectoryFilter(cached.since(1200))
        assertEquals(20, filter.limit)
        assertEquals(1040L, filter.since)
        val full = communityDirectoryFilter(cached.since(1000 + 604800L))
        assertEquals(100, full.limit)
        assertNull(full.since)
        assertNull(cached.since(1099))
    }

    @Test fun restoredPreviewNeedsNoLookupForDuplicateOrOlderRevisions() = runBlocking {
        val restored = Json.decodeFromString<CommunitySnapshot>(Json.encodeToString(cached))
        val result = refreshCommunitySnapshot(restored, emptyList(), true, 1200,
            listOf(event, event.copy(id = "older", createdAt = 899))) { error("Unexpected lookup") }
        assertEquals(listOf(book), result.shelves().single().books)
        assertEquals(1000L, result.fullAt)
        assertEquals(1200L, result.checkedAt)
    }

    @Test fun newShelfResolvesOnceAndEmptyRevisionRemovesOldPreview() = runBlocking {
        val added = event.copy(id = "other", pubkey = "b".repeat(64), createdAt = 1150)
        var calls = 0
        val updated = refreshCommunitySnapshot(cached, emptyList(), true, 1200, listOf(added)) {
            calls++
            listOf(book)
        }
        assertEquals(1, calls)
        assertEquals(listOf(added.pubkey, author), updated.shelves().map { it.pubkey })
        val emptied = event.copy(id = "empty", createdAt = 1250, tags = event.tags.take(1))
        val result = refreshCommunitySnapshot(updated, emptyList(), true, 1300, listOf(emptied)) {
            error("Unexpected lookup")
        }
        assertEquals(added.pubkey, result.shelves().single().pubkey)
    }

    @Test fun weeklyFetchResolvesEvenUnchangedDirectories() = runBlocking {
        val revised = book.copy(title = "Updated")
        val result = refreshCommunitySnapshot(cached, emptyList(), true, 605800, listOf(event)) { listOf(revised) }
        assertEquals(revised, result.shelves().single().books.single())
        assertEquals(605800L, result.fullAt)
    }
}
