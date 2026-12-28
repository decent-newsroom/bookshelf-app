package eu.decentnewsroom.bookshelf.data.discovery

import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import org.junit.Assert.assertEquals
import org.junit.Test

class CommunityShelfRepositoryTest {
    @Test fun selectsLatestRevisionForEachAuthorAndIdentifier() {
        fun event(id: String, author: String, time: Long, vararg tags: List<String>) =
            NostrEvent(id = id, pubkey = author, createdAt = time, kind = 30045, tags = tags.toList())
        val events = listOf(
            event("old", "abc", 1, listOf("d", "classics")),
            event("new", "abc", 2, listOf("d", "classics")),
            event("other", "def", 1, listOf("d", "classics")),
            event("bad", "abc", 3, listOf("d"), listOf("d", "classics")),
        )
        assertEquals(listOf("new", "other"), latestCommunityDirectories(events).map { it.id })
    }
    @Test fun excludesPersonalDirectoriesWithoutExcludingTheirAuthorsOtherShelves() {
        fun event(id: String, author: String, identifier: String, time: Long) =
            NostrEvent(id = id, pubkey = author, createdAt = time, kind = 30045, tags = listOf(listOf("d", identifier)))
        val events = listOf(
            event("personal", "alice", BookshelfDirectoryRules.IDENTIFIER, 10),
            event("shelf", "alice", "favorite-books", 5),
            event("other-personal", "bob", BookshelfDirectoryRules.IDENTIFIER, 9),
        )
        assertEquals(listOf("shelf"), latestCommunityDirectories(events).map { it.id })
    }
    @Test fun shelfReferencesKeepMoreThanTheHomePreviewInOrder() {
        val author = "a".repeat(64)
        val tags = (1..40).map { listOf("a", "30040:$author:book-$it") }
        val references = BookshelfDirectoryRules.extractBookReferences(tags)
        assertEquals(40, references.size)
        assertEquals("30040:$author:book-25", references[24].coordinate)
        assertEquals("30040:$author:book-40", references.last().coordinate)
    }
    @Test fun hintPreferenceControlsShelfRelayCandidates() {
        val hinted = BookReference("a", "30040:${"a".repeat(64)}:book", "wss://hint.example", null, null)
        val withoutHint = hinted.copy(relay = null)
        assertEquals(emptyList<BookReference>(), communityHintCandidates(listOf(hinted, withoutHint), false))
        assertEquals(listOf(hinted), communityHintCandidates(listOf(hinted, withoutHint), true))
    }
}
