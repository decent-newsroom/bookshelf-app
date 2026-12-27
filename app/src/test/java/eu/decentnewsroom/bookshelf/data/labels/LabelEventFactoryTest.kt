package eu.decentnewsroom.bookshelf.data.labels

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LabelEventFactoryTest {
    private val secret = ByteArray(32) { 9 }
    private val author = Secp256k1InstanceKotlin.compressedPubKeyFor(secret).copyOfRange(1, 33).hex()
    private val coordinate = "30040:$author:book"

    @Test fun labelMatchesSuppliedFormatAndRejectsSignerChanges() {
        val draft = LabelEventFactory.create(author, coordinate, "classics", 1788599331)
        assertEquals(1985, draft.kind)
        assertEquals("", draft.content)
        assertEquals(listOf(listOf("L", "ugc"), listOf("l", "classics", "ugc"), listOf("a", coordinate)), draft.tags)
        val event = sign(draft)
        assertEquals(event, LabelEventFactory.decodeSigned(Json.encodeToString(NostrEvent.serializer(), event), draft))
        assertTrue(runCatching { LabelEventFactory.decodeSigned(Json.encodeToString(NostrEvent.serializer(), event), draft.copy(content = "changed")) }.isFailure)
    }

    @Test fun signedEventsAndDeletionPersistWithTheirOriginalIds() = runBlocking {
        val directory = Files.createTempDirectory("label-outbox").toFile()
        try {
            val file = directory.resolve("outbox.json")
            val queue = LabelOutbox(file)
            val label = sign(LabelEventFactory.create(author, coordinate, "classics", 100))
            queue.enqueue(label)
            val deletion = sign(LabelEventFactory.deletion(author, listOf(label.id), 101))
            assertEquals(listOf(listOf("e", label.id), listOf("k", "1985")), deletion.tags)
            queue.enqueue(deletion)
            assertEquals(listOf(label.id, deletion.id), LabelOutbox(file).entries().map { it.event.id })
            assertTrue(runCatching { LabelOutbox(directory.resolve("empty.json")).enqueue(deletion) }.isFailure)
        } finally { directory.deleteRecursively() }
    }

    @Test fun importedParentsAndEarlyTombstonesAreRetainedWithoutPublishing() = runBlocking {
        val directory = Files.createTempDirectory("label-import-outbox").toFile()
        try {
            val queue = LabelOutbox(directory.resolve("outbox.json"))
            val raw = LabelEventFactory.create(author, coordinate, "classics", 100)
            val label = sign(raw.copy(tags = raw.tags + listOf(listOf("client", "Other"))))
            val deletion = sign(LabelEventFactory.deletion(author, listOf(label.id), 101))
            queue.recordImported(author, listOf(deletion to setOf("wss://relay.example")))
            queue.recordImported(author, listOf(label to setOf("wss://relay.example")))
            assertTrue(queue.pending().isEmpty())
            assertEquals(LabelDeliveryState.ACCEPTED, queue.entry(label.id)?.remote?.get("wss://relay.example"))
            assertEquals(listOf(deletion.id, label.id), LabelOutbox(directory.resolve("outbox.json")).entries().map { it.event.id })
            assertTrue(requireNotNull(queue.entry(label.id)).imported)
            val localDeletion = sign(LabelEventFactory.deletion(author, listOf(label.id), 102))
            queue.enqueue(localDeletion)
            assertEquals(listOf(localDeletion.id), queue.pending().map { it.event.id })
        } finally { directory.deleteRecursively() }
    }

    @Test fun importExcludesReadCompletionLabel() {
        val read = sign(LabelEventFactory.create(author, coordinate, "read", 100))
        assertNull(importedLabelAssignment(read))
    }

    @Test fun observingOwnQueuedEventDoesNotErasePendingDelivery() = runBlocking {
        val directory = Files.createTempDirectory("label-import-existing").toFile()
        try {
            val queue = LabelOutbox(directory.resolve("outbox.json"))
            val label = sign(LabelEventFactory.create(author, coordinate, "classics", 100))
            queue.enqueue(label)
            queue.recordImported(author, listOf(label to setOf("wss://relay.example")))
            val saved = requireNotNull(queue.entry(label.id))
            assertFalse(saved.imported)
            assertFalse(saved.isComplete)
            assertEquals(LabelDeliveryState.ACCEPTED, saved.remote["wss://relay.example"])
        } finally { directory.deleteRecursively() }
    }

    private fun sign(draft: LabelEventDraft): NostrEvent {
        val id = EventHasher.hashId(draft.pubkey, draft.createdAt, draft.kind, draft.tags.map { it.toTypedArray() }.toTypedArray(), draft.content)
        return NostrEvent(id, draft.pubkey, draft.createdAt, draft.kind, draft.tags, draft.content, Secp256k1InstanceKotlin.signSchnorr(id.bytes(), secret, ByteArray(32)).hex())
    }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
