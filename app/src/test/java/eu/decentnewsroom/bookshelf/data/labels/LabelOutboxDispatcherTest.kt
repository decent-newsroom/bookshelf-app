package eu.decentnewsroom.bookshelf.data.labels

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.PublishReport
import eu.decentnewsroom.bookshelf.data.nostr.RelayPublishOutcome
import eu.decentnewsroom.bookshelf.data.nostr.RelayPublishOutcomeType
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume

class LabelOutboxDispatcherTest {
    private val secret = ByteArray(32) { 9 }
    private val owner = Secp256k1InstanceKotlin.compressedPubKeyFor(secret).copyOfRange(1, 33).hex()
    private val coordinate get() = "30040:$owner:book"

    @Test
    @Suppress("UNCHECKED_CAST")
    fun silentLabelDoesNotStopTheNextLabelOrRepeatOnForcedSync() = runBlocking {
        val queue = LabelOutbox(File(Files.createTempDirectory("labels").toFile(), "outbox.json"))
        val slow = sign(LabelEventFactory.create(owner, coordinate, "classics", 100))
        val later = sign(LabelEventFactory.create(owner, coordinate, "novels", 101))
        queue.enqueue(slow)
        queue.enqueue(later)
        val local = "ws://localhost"
        val sent = mutableListOf<String>()
        lateinit var late: Continuation<PublishReport>
        fun accepted(id: String) = PublishReport(1, 1, id, listOf(RelayPublishOutcome(local, RelayPublishOutcomeType.ACCEPTED)))
        val relay = Proxy.newProxyInstance(
            BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java),
        ) { _, method, args ->
            check(method.name == "publishToRelay")
            val id = (args[0] as NostrEvent).id
            sent += id
            if (id == slow.id) {
                late = args.last() as Continuation<PublishReport>
                COROUTINE_SUSPENDED
            } else accepted(id)
        } as BookshelfRelaySync
        val dispatcher = LabelOutboxDispatcher(queue, relay, { local }, { false }, { true })
        withTimeout(5_000) {
            repeat(2) { dispatcher.syncPending(owner, force = true) }
            assertEquals(listOf(slow.id, later.id), sent)
            assertEquals(LabelDeliveryState.IN_FLIGHT, queue.entry(slow.id)?.citrine)
            assertEquals(LabelDeliveryState.ACCEPTED, queue.entry(later.id)?.citrine)
            late.resume(accepted(slow.id))
            queue.changes.first { queue.entry(slow.id)?.citrine == LabelDeliveryState.ACCEPTED }
        }
        assertEquals(2, sent.size)
    }

    @Test fun offlineDeliveryStaysLocalAndPrivacyStopsRetries() = runBlocking {
        val file = File(Files.createTempDirectory("label-dispatch").toFile(), "outbox.json")
        val event = sign(LabelEventFactory.create(owner, coordinate, "classics", 100))
        val entry = LabelOutboxEntry(event = event, queuedAtMillis = 0, nextRetryAtMillis = 0)
        file.writeText("{\"entries\":[${Json.encodeToString(LabelOutboxEntry.serializer(), entry)}]}")
        val calls = mutableListOf<String>()
        val relay = Proxy.newProxyInstance(BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java)) { _, method, _ ->
            calls += method.name
            when (method.name) {
                "publishToRelay" -> PublishReport(1, 1, event.id, listOf(RelayPublishOutcome("ws://local", RelayPublishOutcomeType.ACCEPTED)))
                else -> error("Unexpected relay call: ${method.name}")
            }
        } as BookshelfRelaySync
        var allowed = true
        val dispatcher = LabelOutboxDispatcher(LabelOutbox(file), relay, { "ws://local" }, { false }, { allowed }, now = { 1_000 })
        dispatcher.syncPending(owner, force = true)
        assertEquals(listOf("publishToRelay"), calls)
        allowed = false
        dispatcher.syncPending(owner, force = true)
        dispatcher.syncPending("another-account", force = true)
        assertEquals(listOf("publishToRelay"), calls)
        assertEquals(LabelDeliveryState.ACCEPTED, LabelOutbox(file).entry(event.id)?.citrine)
    }

    @Test fun deletionTargetsRelayWhereOriginalOutcomeIsUnknown() = runBlocking {
        val file = File(Files.createTempDirectory("label-delete").toFile(), "outbox.json")
        val label = sign(LabelEventFactory.create(owner, coordinate, "classics", 100))
        val deletion = sign(LabelEventFactory.deletion(owner, listOf(label.id), 101))
        val entries = listOf(
            LabelOutboxEntry(event = label, queuedAtMillis = 0, nextRetryAtMillis = 0, citrine = LabelDeliveryState.IN_FLIGHT, citrineRelayUrl = "ws://local", superseded = true),
            LabelOutboxEntry(event = deletion, queuedAtMillis = 0, nextRetryAtMillis = 0),
        )
        file.writeText("{\"entries\":[${entries.joinToString(",") { Json.encodeToString(LabelOutboxEntry.serializer(), it) }}]}")
        val sent = mutableListOf<String>()
        val relay = Proxy.newProxyInstance(BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java)) { _, method, args ->
            check(method.name == "publishToRelay")
            val event = args[0] as NostrEvent
            sent += event.id
            PublishReport(1, 1, event.id, listOf(RelayPublishOutcome("ws://local", RelayPublishOutcomeType.ACCEPTED)))
        } as BookshelfRelaySync
        val dispatcher = LabelOutboxDispatcher(LabelOutbox(file), relay, { "ws://local" }, { false }, { true }, now = { 1_000 })
        dispatcher.syncPending(owner, force = true)
        assertEquals(listOf(deletion.id), sent)
    }

    @Test fun removedLabelIsNotSentToNewDestinations() = runBlocking {
        val file = File(Files.createTempDirectory("label-obsolete").toFile(), "outbox.json")
        val label = sign(LabelEventFactory.create(owner, coordinate, "classics", 100))
        val deletion = sign(LabelEventFactory.deletion(owner, listOf(label.id), 101))
        val entries = listOf(label, deletion).map { LabelOutboxEntry(event = it, queuedAtMillis = 0, nextRetryAtMillis = 0) }
        file.writeText("{\"entries\":[${entries.joinToString(",") { Json.encodeToString(LabelOutboxEntry.serializer(), it) }}]}")
        val relay = Proxy.newProxyInstance(BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java)) { _, method, _ ->
            error("Unexpected relay call: ${method.name}")
        } as BookshelfRelaySync
        val queue = LabelOutbox(file)
        val dispatcher = LabelOutboxDispatcher(queue, relay, { null }, { true }, { true }, canDeliverEvent = { it.kind != 1985 }, now = { 1_000 })
        dispatcher.syncPending(owner, force = true)
        assertEquals(true, queue.entry(label.id)?.superseded)
        assertEquals(true, queue.entry(deletion.id)?.isComplete)
    }

    @Test fun oldLocalAttemptIsRetainedAndDeletionWaitsForValidatedInternet() = runBlocking {
        val file = File(Files.createTempDirectory("label-old-local").toFile(), "outbox.json")
        val label = sign(LabelEventFactory.create(owner, coordinate, "classics", 100))
        val deletion = sign(LabelEventFactory.deletion(owner, listOf(label.id), 101))
        val entries = listOf(
            LabelOutboxEntry(event = label, queuedAtMillis = 0, nextRetryAtMillis = 0, localHistory = mapOf("ws://old.example" to LabelDeliveryState.IN_FLIGHT), superseded = true),
            LabelOutboxEntry(event = deletion, queuedAtMillis = 0, nextRetryAtMillis = 0),
        )
        file.writeText("{\"entries\":[${entries.joinToString(",") { Json.encodeToString(LabelOutboxEntry.serializer(), it) }}]}")
        val calls = mutableListOf<String>()
        val relay = Proxy.newProxyInstance(BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java)) { _, method, _ ->
            calls += method.name
            when (method.name) {
                "publishRatingToRelays" -> PublishReport(1, 1, deletion.id, listOf(RelayPublishOutcome("ws://old.example", RelayPublishOutcomeType.ACCEPTED)))
                else -> error("Unexpected relay call: ${method.name}")
            }
        } as BookshelfRelaySync
        var online = false
        val queue = LabelOutbox(file)
        val dispatcher = LabelOutboxDispatcher(queue, relay, { "ws://new.example" }, { online }, { true }, now = { 1_000 })
        dispatcher.syncPending(owner, force = true)
        assertEquals(emptyList<String>(), calls)
        online = true
        dispatcher.syncPending(owner, force = true)
        assertEquals(listOf("publishRatingToRelays"), calls)
        assertEquals(LabelDeliveryState.ACCEPTED, queue.entry(deletion.id)?.remote?.get("ws://old.example"))
    }

    @Test fun importedLocalParentAllowsOfflineDeletionWithoutRepublishingIt() = runBlocking {
        val directory = Files.createTempDirectory("label-import-local").toFile()
        try {
            val queue = LabelOutbox(File(directory, "outbox.json"))
            val base = LabelEventFactory.create(owner, coordinate, "classics", 100)
            val label = sign(base.copy(tags = base.tags + listOf(listOf("client", "Other"))))
            queue.recordImported(owner, listOf(label to setOf("ws://local")))
            val deletion = sign(LabelEventFactory.deletion(owner, listOf(label.id), 101))
            queue.enqueue(deletion)
            val sent = mutableListOf<String>()
            val relay = Proxy.newProxyInstance(BookshelfRelaySync::class.java.classLoader, arrayOf(BookshelfRelaySync::class.java)) { _, method, args ->
                check(method.name == "publishToRelay")
                val event = args[0] as NostrEvent
                sent += event.id
                PublishReport(1, 1, event.id, listOf(RelayPublishOutcome("ws://local", RelayPublishOutcomeType.ACCEPTED)))
            } as BookshelfRelaySync
            LabelOutboxDispatcher(queue, relay, { "ws://local" }, { false }, { true }, now = { 1_000 }).syncPending(owner, force = true)
            assertEquals(listOf(deletion.id), sent)
        } finally { directory.deleteRecursively() }
    }

    private fun sign(draft: LabelEventDraft): NostrEvent {
        val id = EventHasher.hashId(draft.pubkey, draft.createdAt, draft.kind, draft.tags.map { it.toTypedArray() }.toTypedArray(), draft.content)
        return NostrEvent(id, draft.pubkey, draft.createdAt, draft.kind, draft.tags, draft.content, Secp256k1InstanceKotlin.signSchnorr(id.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), secret, ByteArray(32)).hex())
    }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
