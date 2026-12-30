package eu.decentnewsroom.bookshelf.data.discovery

import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.data.mercury.MercuryApiClient
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.nostr.CommunityShelfRelaySource
import eu.decentnewsroom.bookshelf.data.nostr.normalizeSecureRelayUrl
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class CommunityShelfRepositoryTest {
    @Test
    fun explicitHintLookupHonorsPreferenceAndUsesOnlyTheRequestedSecureRelay() = runBlocking {
        val root = Files.createTempDirectory("community-hints").toFile()
        try {
            val author = "a".repeat(64)
            val coordinate = "30040:$author:book"
            val reference = BookReference("a", coordinate, "wss://hint.example", null, null)
            val hint = requireNotNull(normalizeSecureRelayUrl(reference.relay))
            val event = NostrEvent(
                id = "b".repeat(64), pubkey = author, kind = BookKinds.PUBLICATION_INDEX,
                tags = listOf(listOf("d", "book")),
            )
            var requests = 0
            val relay = object : CommunityShelfRelaySource {
                override val configuredRelayUrls = listOf("wss://bootstrap.example")

                override suspend fun fetchPublicationIndexes(
                    coordinates: List<String>, relayHints: List<String>, onlyHintedRelays: Boolean,
                ): List<NostrEvent> {
                    requests++
                    assertEquals(listOf(coordinate), coordinates)
                    assertEquals(listOf(hint), relayHints)
                    assertEquals(true, onlyHintedRelays)
                    return listOf(event.copy(tags = listOf(listOf("d", "other"))), event)
                }

                override suspend fun fetchPublicationEventsByIds(
                    ids: List<String>, relayHints: List<String>, onlyHintedRelays: Boolean,
                ): List<NostrEvent> = error("Unexpected ID request")

                override suspend fun fetchCommunityDirectories(since: Long?): List<NostrEvent> =
                    error("Unexpected directory request")

                override suspend fun fetchCommunityShelf(pubkey: String, identifier: String): List<NostrEvent> =
                    error("Unexpected shelf request")
            }
            val books = MercuryBookRepository(MercuryApiClient(OkHttpClient(), "https://mercury.example"))
            var followHints = false
            val repository = CommunityShelfRepository(relay, books, root) { followHints }

            assertNull(repository.loadFromHint(reference))
            followHints = true
            assertNull(repository.loadFromHint(reference.copy(relay = "ws://insecure.example")))
            val book = repository.loadFromHint(reference)
            assertEquals(coordinate, book?.coordinate)
            assertEquals(hint, book?.discoveryRelayHint)
            assertEquals(1, requests)
        } finally {
            root.deleteRecursively()
        }
    }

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
