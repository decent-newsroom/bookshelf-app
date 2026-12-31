package eu.decentnewsroom.bookshelf.data.highlights

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import eu.decentnewsroom.bookshelf.data.nostr.RelayPublishOutcome
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.PublishReport
import eu.decentnewsroom.bookshelf.data.nostr.RelayPublishOutcomeType
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy

class HighlightOutboxTest {
    @get:Rule val temporary = TemporaryFolder()
    private val file get() = File(temporary.root, "highlight-outbox-v1.json")
    private val createdAt = 1_700_000_000L
    private val privateKey = ByteArray(32) { 7 }
    private val pubkey = Secp256k1InstanceKotlin.compressedPubKeyFor(privateKey).copyOfRange(1, 33).toHex()

    @Test
    fun persistsBothSignedEventsAndThePrivateHighlightAssociation() = runBlocking {
        val chapter = chapter()
        val highlight = highlight(chapter)

        val queued = HighlightOutbox(file).enqueue(highlight, chapter, localHighlightId = "private-42")
        val restored = HighlightOutbox(file).entries().single()

        assertEquals(highlight, queued.event)
        assertEquals(chapter, restored.chapterEvent)
        assertEquals("private-42", restored.localHighlightId)
        assertTrue(file.isFile)
    }

    @Test
    fun epubHighlightSurvivesRestartAndRetriesOnlyMissingDestinationsWithoutSendingAChapter() = runBlocking {
        val highlight = epubHighlight("9780306406157", language = "en")
        HighlightOutbox(file).enqueueEpub(highlight, "epub-42")
        val restored = HighlightOutbox(file)
        val queued = restored.pending().single()
        assertEquals(highlight, queued.event)
        assertEquals("epub-42", queued.localHighlightId)
        assertEquals(null, queued.chapterEvent)

        val local = requireNotNull(RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:4869")).url
        val remote = listOf("wss://first.example", "wss://second.example").map { requireNotNull(RelayUrlNormalizer.normalizeOrNull(it)).url }
        val publishers = mutableListOf<String?>()
        val sent = mutableListOf<Pair<NostrEvent, List<String>>>()
        var online = false
        var rejectSecond = true
        val dispatcher = dispatcher(
            restored, remote + local, localRelay = local, isOnline = { online },
            onResolve = { publishers += it },
        ) { event, destinations ->
            sent += event to destinations.toList()
            val outcomes = destinations.map { relay ->
                if (relay == remote.last() && rejectSecond) {
                    RelayPublishOutcome(relay, RelayPublishOutcomeType.REJECTED, "blocked")
                } else RelayPublishOutcome(relay, RelayPublishOutcomeType.ACCEPTED)
            }
            PublishReport(outcomes.count { it.type == RelayPublishOutcomeType.ACCEPTED }, outcomes.size, event.id, outcomes)
        }

        dispatcher.syncPending(force = true)
        assertEquals(listOf(highlight to listOf(local)), sent)
        assertTrue(publishers.isEmpty())
        assertTrue(!restored.pending().single().remoteRoutesResolved)

        online = true
        dispatcher.syncPending(force = true)
        assertEquals("blocked", restored.pending().single().remote.getValue(remote.last()).highlightFailure)
        rejectSecond = false
        dispatcher.syncPending(force = true)

        assertEquals(listOf<String?>(null), publishers)
        assertEquals(listOf(highlight to listOf(local), highlight to listOf(remote.first()), highlight to listOf(remote.last()), highlight to listOf(remote.last())), sent)
        val completed = HighlightOutbox(file).entries().single()
        assertTrue(completed.isComplete)
        assertTrue((completed.local.values + completed.remote.values).all {
            it.highlight == HighlightDeliveryState.ACCEPTED && it.chapter == HighlightDeliveryState.PENDING
        })
        assertEquals(0, dispatcher.syncPending(force = true))
    }

    @Test
    fun epubAndNostrHighlightsUseOneQueueAndOnlyTheNostrCitationSendsItsChapter() = runBlocking {
        val outbox = HighlightOutbox(file)
        val chapter = chapter()
        val nostr = highlight(chapter)
        val epub = epubHighlight()
        outbox.enqueue(nostr, chapter, "private-42")
        outbox.enqueueEpub(epub, "epub-42")

        val publishers = mutableListOf<String?>()
        val sent = mutableListOf<NostrEvent>()
        val dispatcher = dispatcher(
            HighlightOutbox(file), listOf("wss://relay.example"), onResolve = { publishers += it },
        ) { event, routes ->
            sent += event
            PublishReport(routes.size, routes.size, event.id, routes.map {
                RelayPublishOutcome(it, RelayPublishOutcomeType.ACCEPTED)
            })
        }

        assertEquals(2, dispatcher.syncPending(force = true))
        assertEquals(listOf(chapter.pubkey, null), publishers)
        assertEquals(listOf(nostr, chapter, epub), sent)
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun epubQueueRejectsInvalidIsbnAndMismatchedReferenceKind() = runBlocking {
        val outbox = HighlightOutbox(file)
        val epub = epubHighlight("9780306406157")
        val badChecksum = epubHighlight("9780306406158")
        val wrongKind = signed(epub.kind, epub.tags.map {
            if (it.first() == "k") listOf("k", "web") else it
        }, epub.content)
        for (invalid in listOf(badChecksum, wrongKind)) {
            assertTrue(runCatching { outbox.enqueueEpub(invalid, "epub-42") }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(outbox.entries().isEmpty())
    }

    @Test
    fun epubQueueRejectsNewLegacyCitationsAndMixedReferences() = runBlocking {
        val outbox = HighlightOutbox(file)
        val epub = epubHighlight("9780306406157")
        val legacy = legacyEpubHighlight()
        val chapter = chapter()
        val chapterTags = highlight(chapter).tags
        val missingMime = signed(epub.kind, epub.tags.filterNot { it.last() == "MIME" }, epub.content)
        val mixedChapter = signed(epub.kind, epub.tags + chapterTags, epub.content)
        val legacyChapter = signed(epub.kind, legacy.tags + chapterTags, epub.content)
        val mixedLegacy = signed(epub.kind, epub.tags + legacy.tags, epub.content)
        for (invalid in listOf(legacy, missingMime, mixedChapter, mixedLegacy)) {
            assertTrue(runCatching { outbox.enqueueEpub(invalid, "epub-42") }.exceptionOrNull() is IllegalArgumentException)
        }
        for (invalid in listOf(mixedChapter, legacyChapter)) {
            assertTrue(runCatching { outbox.enqueue(invalid, chapter) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(outbox.entries().isEmpty())
    }

    @Test
    fun retriesPreviouslyQueuedEpubCitationWithTheOriginalTagsAndSignature() = runBlocking {
        val legacy = legacyEpubHighlight()
        // Simulate the v1 file from before text citations. No new enqueue may use this format.
        val eventJson = Json.encodeToString(NostrEvent.serializer(), legacy)
        file.writeText("""
            {"entries":[{
                "event":$eventJson,"localHighlightId":"epub-old",
                "queuedAtMillis":1,"nextRetryAtMillis":2,"attempts":1
            }]}
        """.trimIndent())

        val sent = mutableListOf<NostrEvent>()
        val dispatcher = dispatcher(HighlightOutbox(file), listOf("wss://relay.example")) { event, routes ->
            sent += event
            PublishReport(routes.size, routes.size, event.id, routes.map {
                RelayPublishOutcome(it, RelayPublishOutcomeType.ACCEPTED)
            })
        }

        assertEquals(1, dispatcher.syncPending(force = true))
        assertEquals(listOf(legacy), sent)
        val restored = HighlightOutbox(file).entries().single()
        assertEquals(legacy, restored.event)
        assertEquals("epub-old", restored.localHighlightId)
        assertTrue(restored.isComplete)
    }

    @Test
    fun epubQueueRejectsWrongKindTamperingAndMissingChapterOnANostrCitation() = runBlocking {
        val outbox = HighlightOutbox(file)
        val epub = epubHighlight()
        val nostr = highlight(chapter())
        val wrongKind = signed(BookKinds.RATING, epub.tags, epub.content)
        for (invalid in listOf(wrongKind, epub.copy(content = "Altered passage"), nostr)) {
            assertTrue(runCatching { outbox.enqueueEpub(invalid, "epub-42") }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { outbox.enqueueEpub(epub, "") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(outbox.entries().isEmpty())

        // A missing chapter on disk must not let a Nostr citation use the single-event path.
        outbox.enqueue(nostr, chapter(), "private-42")
        outbox.update(nostr.id) { it.copy(chapterEvent = null) }
        val dispatcher = dispatcher(outbox, emptyList(), localRelay = "ws://127.0.0.1:4869") { _, _ ->
            throw AssertionError("Invalid citation reached the relay")
        }
        assertTrue(runCatching { dispatcher.syncPending(force = true) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun userCompletionRetiresAnEpubHighlightWithoutInventingAnAcknowledgement() = runBlocking {
        val outbox = HighlightOutbox(file) { 123L }
        val highlight = epubHighlight()
        outbox.enqueueEpub(highlight, "epub-42")
        val dispatcher = dispatcher(outbox, emptyList()) { _, _ -> throw AssertionError("Cleared event was sent") }
        dispatcher.clearPending()

        val restored = HighlightOutbox(file).enqueueEpub(highlight, "epub-42")
        assertEquals(123L, restored.completedByUserAtMillis)
        assertTrue(restored.local.isEmpty() && restored.remote.isEmpty())
        assertEquals(0, dispatcher.syncPending(force = true))
    }

    @Test
    fun rejectsAHighlightWhoseTagsDoNotLinkToTheExactChapter() = runBlocking {
        val chapter = chapter()
        val unlinked = signed(
            kind = 9802,
            tags = listOf(listOf("a", "${BookKinds.PUBLICATION_CONTENT}:$pubkey:chapter-one")),
            content = "Quoted passage",
        )

        val failure = runCatching { HighlightOutbox(file).enqueue(unlinked, chapter) }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun corruptQueueIsSurfacedWithoutReplacingTheFile() = runBlocking {
        file.writeText("not json")

        val failure = runCatching { HighlightOutbox(file).entries() }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals("not json", file.readText())
    }

    @Test
    fun duplicateAcknowledgementCountsAsDeliveredForImmutableEvents() {
        assertTrue(
            RelayPublishOutcome("wss://relay.example", RelayPublishOutcomeType.REJECTED, "duplicate: already have this event")
                .isDurablyAccepted(),
        )
        assertTrue(
            RelayPublishOutcome("wss://relay.example", RelayPublishOutcomeType.REJECTED, "already have this event")
                .isDurablyAccepted(),
        )
        assertTrue(
            !RelayPublishOutcome("wss://relay.example", RelayPublishOutcomeType.REJECTED, "invalid: duplicate tag")
                .isDurablyAccepted(),
        )
    }

    @Test
    fun publishedHighlightRemainsPendingForOtherRelaysAndRetryKeepsSignedIds() = runBlocking {
        val outbox = HighlightOutbox(file)
        val chapter = chapter()
        val highlight = highlight(chapter)
        val routes = listOf("wss://first.example", "wss://second.example").map { requireNotNull(RelayUrlNormalizer.normalizeOrNull(it)).url }
        var rejectHighlight = true
        val sent = mutableListOf<Pair<String, List<String>>>()
        val dispatcher = dispatcher(outbox, routes) { event, destinations ->
            sent += event.id to destinations.toList()
            val outcomes = destinations.map { relay ->
                if (rejectHighlight && event.id == highlight.id && relay == routes.last()) {
                    RelayPublishOutcome(relay, RelayPublishOutcomeType.REJECTED, "blocked: writes disabled")
                } else {
                    RelayPublishOutcome(relay, RelayPublishOutcomeType.REJECTED, "duplicate: already have this event")
                }
            }
            PublishReport(0, outcomes.size, event.id, outcomes)
        }

        dispatcher.enqueueAndTryDeliver(highlight, chapter)
        val pending = HighlightOutbox(file).pending().single()
        assertTrue(pending.remote.getValue(routes.first()).isComplete)
        assertEquals(HighlightDeliveryState.ACCEPTED, pending.remote.getValue(routes.last()).chapter)
        assertEquals("blocked: writes disabled", pending.remote.getValue(routes.last()).highlightFailure)
        assertEquals("blocked: writes disabled", pending.lastFailure)

        rejectHighlight = false
        sent.clear()
        val revision = outbox.changes.value
        dispatcher.syncPending(force = true)

        assertEquals(listOf(highlight.id to listOf(routes.last())), sent)
        assertTrue(outbox.changes.value > revision)
        assertTrue(HighlightOutbox(file).pending().isEmpty())
        assertEquals(null, HighlightOutbox(file).entries().single().remote.getValue(routes.last()).highlightFailure)
    }

    @Test
    fun interruptedBatchRetainsAcknowledgedHighlightWithoutCreditingItsChapter() = runBlocking {
        val chapter = chapter()
        val event = highlight(chapter)
        val routes = listOf("wss://first.example", "wss://second.example").map {
            requireNotNull(RelayUrlNormalizer.normalizeOrNull(it)).url
        }
        val outbox = HighlightOutbox(file)
        outbox.enqueue(event, chapter)
        val interrupted = HighlightOutboxDispatcher(
            outbox, unusedRelaySync(), { null }, { true },
            resolveRemoteRoutes = { _, _ -> routes },
            publishToRoutes = { signed, destinations ->
                val relay = destinations.single()
                if (relay == routes.last()) throw CancellationException("Delivery interrupted before the second reply")
                PublishReport(1, 1, signed.id, listOf(RelayPublishOutcome(relay, RelayPublishOutcomeType.ACCEPTED)))
            },
        )
        val failure = runCatching { interrupted.syncPending(force = true) }.exceptionOrNull()
        assertTrue(failure is CancellationException)

        val sent = mutableListOf<Pair<String, List<String>>>()
        val resumed = dispatcher(HighlightOutbox(file), routes) { signed, destinations ->
            sent += signed.id to destinations.toList()
            PublishReport(destinations.size, destinations.size, signed.id, destinations.map {
                RelayPublishOutcome(it, RelayPublishOutcomeType.ACCEPTED)
            })
        }
        resumed.syncPending(force = true)
        assertEquals(listOf(event.id to listOf(routes.last()), chapter.id to listOf(routes.first()), chapter.id to listOf(routes.last())), sent)
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun resolvedRemoteRouteMovedToLocalDoesNotRemainPendingForever() = runBlocking {
        val outbox = HighlightOutbox(file)
        val chapter = chapter()
        val highlight = highlight(chapter)
        val relay = requireNotNull(RelayUrlNormalizer.normalizeOrNull("wss://only.example")).url
        outbox.enqueue(highlight, chapter)
        outbox.update(highlight.id) {
            it.copy(remoteRoutesResolved = true, remote = mapOf(relay to HighlightPairDelivery()))
        }
        val dispatcher = dispatcher(outbox, listOf(relay), localRelay = relay) { event, routes ->
            PublishReport(routes.size, routes.size, event.id, routes.map {
                RelayPublishOutcome(it, RelayPublishOutcomeType.ACCEPTED)
            })
        }

        dispatcher.syncPending(force = true)

        val restored = HighlightOutbox(file).entries().single()
        assertTrue(restored.remote.isEmpty())
        assertTrue(restored.local.getValue(relay).isComplete)
        assertTrue(restored.isComplete)
        assertTrue(HighlightOutbox(file).pending().isEmpty())
        // Local-only delivery must still wait for initial remote route discovery.
        assertTrue(!restored.copy(remoteRoutesResolved = false).isComplete)
        assertTrue(!restored.copy(local = emptyMap()).isComplete)
    }

    @Test
    fun completionNotificationAllowsObserversToReadTheDurablyClearedPendingCount() = runBlocking {
        val outbox = HighlightOutbox(file)
        val chapter = chapter()
        val highlight = highlight(chapter)
        outbox.enqueue(highlight, chapter)
        val initialRevision = outbox.changes.value
        val observer = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) {
                outbox.changes.first { it > initialRevision }
                HighlightOutbox(file).pending().size
            }
        }

        outbox.update(highlight.id) {
            it.copy(remoteRoutesResolved = true, remote = mapOf(
                "wss://relay.example" to HighlightPairDelivery(
                    highlight = HighlightDeliveryState.ACCEPTED, chapter = HighlightDeliveryState.ACCEPTED,
                ),
            ))
        }

        assertEquals(0, observer.await())
    }

    @Test
    fun userCompletionPersistsWithoutRoutesAndStopsRetriesOfTheSameSignedPair() = runBlocking {
        val outbox = HighlightOutbox(file) { 123L }
        val chapter = chapter()
        val highlight = highlight(chapter)
        outbox.enqueue(highlight, chapter, "private-42")
        val dispatcher = dispatcher(outbox, listOf("wss://relay.example")) { _, _ ->
            error("Cleared events must not be sent again")
        }

        dispatcher.clearPending()
        val restored = HighlightOutbox(file).entries().single()
        assertTrue(restored.isComplete)
        assertEquals(123L, restored.completedByUserAtMillis)
        assertEquals(highlight, restored.event)
        assertEquals(chapter, restored.chapterEvent)
        assertEquals("private-42", restored.localHighlightId)
        assertTrue(restored.remote.isEmpty())
        assertEquals(0, dispatcher.syncPending(force = true))
        assertTrue(dispatcher.enqueueAndTryDeliver(highlight, chapter).isComplete)
        assertTrue(HighlightOutbox(file).pending().isEmpty())
    }

    @Test
    fun userCompletionClearsPairErrorsAndCannotBeUndoneByStaleUpdates() = runBlocking {
        val outbox = HighlightOutbox(file)
        val chapter = chapter()
        val highlight = highlight(chapter)
        outbox.enqueue(highlight, chapter)
        val failed = HighlightPairDelivery(
            highlight = HighlightDeliveryState.FAILED, chapter = HighlightDeliveryState.FAILED,
            highlightFailure = "highlight failed", chapterFailure = "chapter failed",
        )
        outbox.update(highlight.id) { it.copy(
            local = mapOf("ws://local.example" to failed),
            remote = mapOf("wss://relay.example" to failed),
            remoteRoutesResolved = true, lastFailure = "delivery failed",
        ) }
        outbox.markPendingDelivered()
        outbox.update(highlight.id) { it.copy(completedByUserAtMillis = null, lastFailure = "late failure") }

        val restored = HighlightOutbox(file).entries().single()
        assertTrue(restored.isComplete)
        assertEquals(null, restored.lastFailure)
        assertTrue((restored.local.values + restored.remote.values).all {
            it.highlightFailure == null && it.chapterFailure == null
        })
        // Keep the actual acknowledgement history separate from explicit user completion.
        assertEquals(HighlightDeliveryState.FAILED, restored.remote.values.single().highlight)
    }

    @Test
    fun silentRelayDoesNotHoldOtherEventsOrForcedRetriesAndLateRepliesAreSaved() = runBlocking {
        val outbox = HighlightOutbox(file)
        val chapter = chapter()
        val first = highlight(chapter)
        val later = epubHighlight()
        outbox.enqueue(first, chapter)
        val routes = listOf("wss://first.example", "wss://second.example").map {
            requireNotNull(RelayUrlNormalizer.normalizeOrNull(it)).url
        }
        val release = CompletableDeferred<Unit>()
        val sent = mutableListOf<Pair<String, String>>()
        val dispatcher = dispatcher(outbox, routes) { event, destinations ->
            val relay = destinations.single()
            sent += event.id to relay
            if (event.id == first.id && relay == routes.first()) release.await()
            PublishReport(1, 1, event.id, listOf(RelayPublishOutcome(relay, RelayPublishOutcomeType.ACCEPTED)))
        }
        withTimeout(5_000) {
            dispatcher.syncPending(force = true)
            outbox.enqueueEpub(later, "later")
            dispatcher.syncPending(force = true)
            val pending = outbox.pending().single()
            assertEquals(first.id, pending.event.id)
            assertTrue(pending.remote.getValue(routes.last()).isComplete)
            assertEquals(HighlightDeliveryState.ACCEPTED, pending.remote.getValue(routes.first()).chapter)
            assertEquals(6, sent.size)
            assertEquals(sent.size, sent.distinct().size)
            release.complete(Unit)
            outbox.changes.first { outbox.pending().isEmpty() }
        }
        assertEquals(0, dispatcher.syncPending(force = true))
    }

    @Test
    fun clearPendingRetiresSilentDeliveryWithoutWaitingForAReply() = runBlocking {
        val outbox = HighlightOutbox(file)
        val event = epubHighlight()
        outbox.enqueueEpub(event, "cleared")
        val release = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val dispatcher = dispatcher(outbox, listOf("wss://relay.example")) { signed, routes ->
            try {
                release.await()
                PublishReport(0, 1, signed.id, listOf(RelayPublishOutcome(routes.single(), RelayPublishOutcomeType.REJECTED)))
            } finally { stopped.complete(Unit) }
        }
        withTimeout(5_000) {
            dispatcher.syncPending(force = true)
            dispatcher.clearPending()
            stopped.await()
        }
        val completed = outbox.entries().single()
        assertTrue(completed.completedByUserAtMillis != null)
        assertEquals(null, completed.lastFailure)
        assertEquals(0, dispatcher.syncPending(force = true))
    }

    private fun dispatcher(
        outbox: HighlightOutbox,
        routes: List<String>,
        localRelay: String? = null,
        isOnline: () -> Boolean = { true },
        onResolve: (String?) -> Unit = {},
        publish: suspend (NostrEvent, Collection<String>) -> PublishReport,
    ): HighlightOutboxDispatcher = HighlightOutboxDispatcher(
        outbox = outbox,
        relaySync = unusedRelaySync(),
        localRelayUrl = { localRelay },
        isOnline = isOnline,
        resolveRemoteRoutes = { _, publisher ->
            onResolve(publisher)
            routes
        },
        publishToRoutes = publish,
    )

    private fun unusedRelaySync() = Proxy.newProxyInstance(
        BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java),
    ) { _, method, _ -> error("Unexpected relay call: ${method.name}") } as BookshelfRelaySync

    private fun epubHighlight(isbn: String? = null, language: String? = null): NostrEvent = signed(
        kind = BookKinds.HIGHLIGHT,
        tags = buildList {
            add(listOf("r", "Test book · Chapter one", "source"))
            if (isbn != null) {
                add(listOf("i", "isbn:$isbn"))
                add(listOf("k", "isbn"))
            }
            add(listOf("L", "MIME"))
            add(listOf("l", "application/epub+zip", "MIME"))
            if (language != null) {
                add(listOf("L", "ISO-639-1"))
                add(listOf("l", language, "ISO-639-1"))
            }
        },
        content = "A passage in an EPUB",
    )

    private fun legacyEpubHighlight(): NostrEvent = signed(
        kind = BookKinds.HIGHLIGHT,
        tags = listOf(
            listOf("m", "application/epub+zip"),
            listOf("title", "Test book"),
            listOf("chapter", "Chapter one"),
            listOf("I", "isbn:9780306406157"),
            listOf("K", "isbn"),
            listOf("i", "isbn:9780306406157"),
            listOf("k", "isbn"),
        ),
        content = "A passage in an EPUB",
    )

    private fun chapter(): NostrEvent = signed(
        kind = BookKinds.PUBLICATION_CONTENT,
        tags = listOf(listOf("d", "chapter-one")),
        content = "A chapter passage",
    )

    private fun highlight(chapter: NostrEvent): NostrEvent = signed(
        kind = 9802,
        tags = listOf(
            listOf("a", "${BookKinds.PUBLICATION_CONTENT}:${chapter.pubkey}:chapter-one"),
            listOf("e", chapter.id),
        ),
        content = "A chapter passage",
    )

    private fun signed(kind: Int, tags: List<List<String>>, content: String): NostrEvent {
        val quartzTags = tags.map { it.toTypedArray() }.toTypedArray()
        val hash = EventHasher.hashId(pubkey, createdAt, kind, quartzTags, content)
        return NostrEvent(
            id = hash,
            pubkey = pubkey,
            createdAt = createdAt,
            kind = kind,
            tags = tags,
            content = content,
            sig = Secp256k1InstanceKotlin.signSchnorr(hash.hexBytes(), privateKey, ByteArray(32)).toHex(),
        )
    }

    private fun ByteArray.toHex(): String = joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
    private fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
