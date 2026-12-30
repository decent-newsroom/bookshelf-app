package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterSourcesTest {
    @Test
    fun relayUrlsAreTrimmedNormalizedAndDeduplicated() {
        val result = ChapterRelayUrls.parse(
            """
            WSS://MERCURY-RELAY.IMWALD.EU/
            wss://mercury-relay.imwald.eu
            wss://relay.example/nostr
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                "wss://mercury-relay.imwald.eu",
                "wss://relay.example/nostr",
            ),
            result,
        )
    }

    @Test
    fun onlyEnabledValidHintsExtendTheConfiguredSources() {
        val configured = listOf("wss://default.example")
        val hints = listOf("WSS://HINT.EXAMPLE/", "wss://default.example", "https://invalid.example", "ws://unsafe.example")
        assertEquals(configured, ChapterRelayUrls.mergeWithHints(configured, hints, followHints = false))
        assertEquals(configured + "wss://hint.example", ChapterRelayUrls.mergeWithHints(configured, hints))
    }

    @Test
    fun hintedRelaysNeverExceedTheConnectionLimit() {
        val result = ChapterRelayUrls.mergeWithHints(
            defaultRelayUrls = listOf("wss://default.example"),
            relayHints = (1..10).map { "wss://hint$it.example" },
        )

        assertEquals(8, result.size)
        assertEquals("wss://default.example", result.first())
    }

    @Test
    fun sourceRelayIsIncludedAtTheLimitOnlyWhenHintsAreEnabled() {
        val configured = (1..8).map { "wss://relay$it.example" }
        val enabled = ChapterRelayUrls.mergeWithHints(configured, listOf("wss://chapter.example"), sourceRelay = "wss://source.example")
        assertEquals(8, enabled.size)
        assertTrue("wss://source.example" in enabled)
        assertEquals(configured, ChapterRelayUrls.mergeWithHints(configured, emptyList(), followHints = false, sourceRelay = "wss://source.example"))
    }

    @Test
    fun emptyConfiguredRelayListUsesDefaultsBeforeAddingHints() {
        assertEquals(
            listOf(
                "wss://mercury-relay.imwald.eu", "wss://thecitadel.nostr1.com",
                "wss://njump.me", "wss://hint.example",
            ),
            ChapterRelayUrls.mergeWithHints(
                defaultRelayUrls = emptyList(),
                relayHints = listOf("wss://hint.example"),
            ),
        )
    }

    @Test
    fun rejectsNonSecureRelaysAndInputsAboveLimits() {
        val invalid = listOf(
            "https://mercury-relay.imwald.eu",
            "ws://relay.example",
            (1..9).joinToString("\n") { "wss://relay$it.example" },
            "wss://${"a".repeat(2_049)}.example",
        )
        for (urls in invalid) {
            assertThrows(urls.take(60), IllegalArgumentException::class.java) { ChapterRelayUrls.parse(urls) }
        }
    }

    @Test
    fun chapterRequestIncludesIdAndCoordinateFilters() {
        val pubkey = "a".repeat(64)
        val eventId = "b".repeat(64)
        val references =
            listOf(
                chapterReference(pubkey, "chapter-one", eventId),
                chapterReference(pubkey, "chapter-two", null),
            )

        val filters = chapterFilters(references)
        val idFilter = filters.single { it.ids != null }
        val coordinateFilter = filters.single { it.authors != null }

        assertEquals(listOf(eventId), idFilter.ids)
        assertEquals(listOf(BookKinds.PUBLICATION_CONTENT), idFilter.kinds)
        assertEquals(1, idFilter.limit)
        assertEquals(listOf(pubkey), coordinateFilter.authors)
        assertEquals(listOf(BookKinds.PUBLICATION_CONTENT), coordinateFilter.kinds)
        assertEquals(listOf("chapter-one", "chapter-two"), coordinateFilter.tags?.get("d"))
        assertEquals(2, coordinateFilter.limit)
    }

    private fun chapterReference(pubkey: String, identifier: String, eventId: String?): ChapterReference =
        ChapterReference(
            coordinate = "${BookKinds.PUBLICATION_CONTENT}:$pubkey:$identifier",
            pubkey = pubkey,
            identifier = identifier,
            relay = null,
            eventId = eventId,
        )
}
