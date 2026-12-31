package eu.decentnewsroom.bookshelf.data.ratings

import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.PublishReport
import eu.decentnewsroom.bookshelf.data.nostr.RelayPublishOutcome
import eu.decentnewsroom.bookshelf.data.nostr.RelayPublishOutcomeType
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume

class ReviewOutboxTest {
    @Test
    @Suppress("UNCHECKED_CAST")
    fun silentLocalReviewAllowsRemoteAndLaterReviewsAndDoesNotResendOnRetry() = runBlocking {
        val file = File(Files.createTempDirectory("review-outbox-test").toFile(), "outbox.json")
        val local = "ws://localhost"
        val remote = "wss://remote.example"
        val sent = mutableListOf<Pair<String, String>>()
        lateinit var late: Continuation<PublishReport>
        fun accepted(id: String, url: String) = PublishReport(1, 1, id, listOf(RelayPublishOutcome(url, RelayPublishOutcomeType.ACCEPTED)))
        val relay = Proxy.newProxyInstance(
            BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java),
        ) { _, method, args ->
            val id = (args[0] as NostrEvent).id
            when (method.name) {
                "ratingRelayUrls" -> listOf(remote)
                "publishToRelay" -> {
                    sent += id to local
                    if (id == "first") {
                        late = args.last() as Continuation<PublishReport>
                        COROUTINE_SUSPENDED
                    } else accepted(id, local)
                }
                "publishRatingToRelays" -> {
                    sent += id to remote
                    accepted(id, remote)
                }
                else -> error("Unexpected relay call: ${method.name}")
            }
        } as BookshelfRelaySync
        val queue = ReviewOutbox(file)
        val dispatcher = ReviewOutboxDispatcher(queue, relay, { local }, { true })
        withTimeout(5_000) {
            dispatcher.enqueueAndTryCitrine(NostrEvent(id = "first"), "author")
            dispatcher.enqueue(NostrEvent(id = "next"), "author")
            dispatcher.syncPending(force = true)
            assertEquals(listOf("first" to local, "first" to remote, "next" to local, "next" to remote), sent)
            val pending = queue.pending().single()
            assertEquals(ReviewDeliveryState.PENDING, pending.citrine)
            assertEquals(ReviewDeliveryState.ACCEPTED, pending.remote[remote])
            late.resume(accepted("first", local))
            queue.changes.first { queue.pending().isEmpty() }
        }
        assertEquals(0, dispatcher.syncPending(force = true))
    }

    @Test
    fun duplicateRepliesRetireLocalAndRemoteRetriesButRejectionsStayPending() = runBlocking {
        val file = File(Files.createTempDirectory("review-outbox-test").toFile(), "outbox.json")
        val event = NostrEvent(id = "signed-review", sig = "original-signature")
        val local = "ws://localhost"
        val remote = listOf("wss://first.example", "wss://second.example")
        val sent = mutableListOf<List<String>>()
        val relay = Proxy.newProxyInstance(
            BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java),
        ) { _, method, args ->
            assertEquals(event, args[0])
            when (method.name) {
                "ratingRelayUrls" -> remote
                "publishToRelay" -> {
                    sent += listOf(local)
                    PublishReport(0, 1, event.id, listOf(RelayPublishOutcome(local, RelayPublishOutcomeType.REJECTED, "duplicate: stored")))
                }
                "publishRatingToRelays" -> {
                    val routes = (args[1] as Collection<*>).map { it as String }
                    sent += routes
                    PublishReport(0, routes.size, event.id, routes.map {
                        val reason = if (it == remote.last() && sent.count { route -> route == routes } == 1) "blocked: writes disabled" else "already have this event"
                        RelayPublishOutcome(it, RelayPublishOutcomeType.REJECTED, reason)
                    })
                }
                else -> error("Unexpected relay call: ${method.name}")
            }
        } as BookshelfRelaySync

        val first = ReviewOutboxDispatcher(ReviewOutbox(file), relay, { local }, { true })
            .enqueueAndTryCitrine(event, "author")
        assertEquals(ReviewDeliveryState.ACCEPTED, first.citrine)
        assertEquals(ReviewDeliveryState.ACCEPTED, first.remote[remote.first()])
        assertEquals(ReviewDeliveryState.FAILED, first.remote[remote.last()])
        assertEquals("blocked: writes disabled", first.lastFailure)

        val resumed = ReviewOutboxDispatcher(ReviewOutbox(file), relay, { local }, { true })
        assertEquals(1, resumed.syncPending(force = true))
        assertEquals(0, resumed.syncPending(force = true))
        assertEquals(listOf(listOf(local), listOf(remote.first()), listOf(remote.last()), listOf(remote.last())), sent)
        assertEquals(null, ReviewOutbox(file).entry(event.id)?.lastFailure)
    }

    @Test
    fun userCompletionPersistsClearsErrorsAndSkipsDeliveryEvenWithoutResolvedRoutes() = runBlocking {
        val file = File(Files.createTempDirectory("review-outbox-test").toFile(), "outbox.json")
        val outbox = ReviewOutbox(file, now = { 123L })
        val event = NostrEvent(id = "signed-review", content = "A review", sig = "original-signature")
        val saved = outbox.enqueue(event, "author")
        outbox.update(event.id) { it.copy(
            citrine = ReviewDeliveryState.FAILED,
            remote = mapOf("wss://relay.example" to ReviewDeliveryState.FAILED),
            lastFailure = "delivery failed",
        ) }
        val relay = Proxy.newProxyInstance(
            BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java),
        ) { _, method, _ -> error("Unexpected relay call: ${method.name}") } as BookshelfRelaySync
        val dispatcher = ReviewOutboxDispatcher(outbox, relay, { "ws://local.example" }, { true })

        dispatcher.clearPending()
        outbox.update(event.id) { it.copy(completedByUserAtMillis = null, lastFailure = "late failure") }
        val restored = requireNotNull(ReviewOutbox(file).entry(event.id))
        assertTrue(restored.isComplete)
        assertEquals(123L, restored.completedByUserAtMillis)
        assertEquals(null, restored.lastFailure)
        assertEquals(event, restored.event)
        assertEquals(ReviewDeliveryState.FAILED, restored.citrine)
        assertEquals(0, dispatcher.syncPending(force = true))
        assertTrue(dispatcher.deliverSaved(saved).isComplete)
        assertEquals(0, ReviewOutbox(file).pendingCount())

        outbox.enqueue(event.copy(id = "new-review"), "author")
        assertEquals(1, outbox.pendingCount())
    }

    @Test
    fun clearingCorruptQueueFailsWithoutOverwritingSignedEvents() = runBlocking {
        val file = File(Files.createTempDirectory("review-outbox-test").toFile(), "outbox.json")
            .apply { writeText("not json") }
        val failure = runCatching { ReviewOutbox(file).markPendingDelivered() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("not json", file.readText())
    }
}
