package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Transport-independent tests for the publication/section join. */
class SearchRankingTest {
    private val author = "a".repeat(64)
    private val ranking = SearchRanking(PublicationMapper("wss://source.example"))

    @Test
    fun newestEditionCanRetargetTheMatchToAnotherSection() {
        val older = book("book", 1, "old")
        val newer = book("book", 2, "second")
        val result = rank(
            metadata = listOf(newer),
            sections = listOf(section("old"), section("second")),
            parents = listOf(older),
        ).single()

        assertEquals(newer.id, result.book.id)
        assertEquals("30041:$author:second", result.matchedChapterCoordinate)
        assertEquals("second", result.matchedChapterTitle)
        assertEquals("needle in second", result.excerpt)
        assertEquals(setOf(MatchProvenance.TITLE, MatchProvenance.CHAPTER_BODY), result.provenance)
    }

    @Test
    fun newestEditionCannotKeepADroppedChapterMatchFromEitherChannel() {
        val older = book("book", 1, "old")
        val newer = book("book", 2, "other")
        val channels = listOf(older to listOf(older, newer), newer to listOf(older))
        for ((metadata, parents) in channels) {
            val result = rank(listOf(metadata), listOf(section("old")), parents).single()
            assertEquals(newer.id, result.book.id)
            assertEquals(setOf(MatchProvenance.TITLE), result.provenance)
            assertNull(result.matchedChapterCoordinate)
            assertNull(result.excerpt)
        }
    }

    @Test
    fun sectionRevisionUsesTheFirstRankAndTheNewestMatchingText() {
        val first = section("first")
        val update = first.copy(id = "f", createdAt = 2L, content = "needle in revision f")
        val preferred = update.copy(id = "b", content = "needle in revision b")
        val results = rank(
            metadata = emptyList(),
            sections = listOf(first, section("second"), update, preferred),
            parents = listOf(book("other", 1, "second"), book("book", 1, "first")),
        )

        assertEquals(listOf("book", "other"), results.map { it.book.identifier })
        assertEquals("needle in revision b", results.first().excerpt)
    }

    @Test
    fun equalScoresKeepChannelOrderAndDeduplicateEachEdition() {
        val metadata = book("metadata", 1, "unrelated")
        val parent = book("parent", 2, "chapter")
        val results = rank(
            metadata = listOf(metadata, metadata),
            sections = listOf(section("chapter")),
            parents = listOf(parent, parent),
        )

        assertEquals(listOf("metadata", "parent"), results.map { it.book.identifier })
        assertEquals(listOf(0, 1), results.map { it.rank })
    }

    @Test
    fun exactLookupKeepsWhitespaceAndColonAndChoosesLowerIdOnSearchTie() {
        val exact = book(" volume:1 ", 4, "chapter")
        val wrong = book("volume:1", 5, "chapter")
        val query = BookSearchQuery(coordinate = "30040:$author: volume:1 ", naddrRelayHints = emptyList())
        val result = ranking.rank(
            query = query,
            plan = SearchPlan.from(query),
            exactEvents = emptyList(),
            coordinateEvents = listOf(exact.copy(id = "f".repeat(64))),
            naddrRelayEvents = listOf(wrong, exact.copy(id = "b".repeat(64))),
            publicationEvents = emptyList(),
            sections = SectionMatches(emptyList(), emptyList(), emptyList()),
            parents = emptyList(),
        ).single()

        assertEquals("b".repeat(64), result.book.id)
        assertEquals(query.coordinate, result.book.coordinate)
        assertEquals("wss://source.example", result.book.relay)
        assertEquals(setOf(MatchProvenance.EXACT_COORDINATE), result.provenance)
    }

    private fun rank(
        metadata: List<NostrEvent>,
        sections: List<NostrEvent>,
        parents: List<NostrEvent>,
    ): List<BookSearchResult> {
        val query = BookSearchQuery("needle")
        return ranking.rank(
            query = query,
            plan = SearchPlan.from(query),
            exactEvents = emptyList(),
            coordinateEvents = emptyList(),
            naddrRelayEvents = emptyList(),
            publicationEvents = metadata,
            sections = SectionMatches(emptyList(), emptyList(), sections),
            parents = parents,
        )
    }

    private fun book(name: String, revision: Long, chapter: String) = NostrEvent(
        id = "$name-$revision",
        pubkey = author,
        kind = BookKinds.PUBLICATION_INDEX,
        createdAt = revision,
        tags = listOf(listOf("d", name), listOf("title", "Needle"), listOf("a", "30041:$author:$chapter")),
    )

    private fun section(name: String) = NostrEvent(
        id = name,
        pubkey = author,
        kind = BookKinds.PUBLICATION_CONTENT,
        tags = listOf(listOf("d", name), listOf("T", " $name ")),
        content = "needle in $name",
    )
}
