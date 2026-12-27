package eu.decentnewsroom.bookshelf.data.labels

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LabelPublicationCoordinatorTest {
    private val secret = ByteArray(32) { 7 }
    private val pubkey = Secp256k1InstanceKotlin.compressedPubKeyFor(secret).copyOfRange(1, 33).hex()
    private val coordinate = "30040:$pubkey:book"

    @Test fun onlySignsMissingAssignmentsAndRespectsPrivacy() = runBlocking {
        val directory = Files.createTempDirectory("label-coordinator").toFile()
        try {
            val outbox = LabelOutbox(directory.resolve("outbox.json"))
            val coordinator = LabelPublicationCoordinator(outbox)
            val desired = mapOf(coordinate to listOf("Classics", "History"))
            assertNull(coordinator.nextDraft(null, true, desired, 100))
            assertNull(coordinator.nextDraft(pubkey, false, desired, 100))
            val first = requireNotNull(coordinator.nextDraft(pubkey, true, desired, 100))
            assertEquals(listOf("l", "Classics", "ugc"), first.tags[1])
            outbox.enqueue(sign(first))
            val second = requireNotNull(coordinator.nextDraft(pubkey, true, desired, 101))
            assertEquals(listOf("l", "History", "ugc"), second.tags[1])
            outbox.enqueue(sign(second))
            assertNull(coordinator.nextDraft(pubkey, true, desired, 102))
            assertNull(coordinator.nextDraft(pubkey, true, mapOf(coordinate to listOf("classics", "history")), 102))
        } finally { directory.deleteRecursively() }
    }

    @Test fun removalSignsDeletionForExactOriginalAndReadditionMakesNewEvent() = runBlocking {
        val directory = Files.createTempDirectory("label-readdition").toFile()
        try {
            val outbox = LabelOutbox(directory.resolve("outbox.json"))
            val coordinator = LabelPublicationCoordinator(outbox)
            val desired = mapOf(coordinate to listOf("Classics"))
            val original = sign(requireNotNull(coordinator.nextDraft(pubkey, true, desired, 100)))
            outbox.enqueue(original)
            val deletion = requireNotNull(coordinator.nextDraft(pubkey, true, emptyMap(), 101))
            assertEquals(5, deletion.kind)
            assertEquals(listOf(listOf("e", original.id), listOf("k", "1985")), deletion.tags)
            outbox.enqueue(sign(deletion))
            assertNull(coordinator.nextDraft(pubkey, true, emptyMap(), 102))
            val replacement = sign(requireNotNull(coordinator.nextDraft(pubkey, true, desired, 102)))
            assertNotEquals(original.id, replacement.id)
            assertEquals(original.tags, replacement.tags)
        } finally { directory.deleteRecursively() }
    }

    @Test fun sameSecondReadditionReportsWhenToRetryWithoutFutureDating() = runBlocking {
        val directory = Files.createTempDirectory("label-same-second").toFile()
        try {
            val outbox = LabelOutbox(directory.resolve("outbox.json"))
            val coordinator = LabelPublicationCoordinator(outbox)
            val desired = mapOf(coordinate to listOf("Classics"))
            val original = sign(requireNotNull(coordinator.nextDraft(pubkey, true, desired, 100)))
            outbox.enqueue(original)
            outbox.enqueue(sign(requireNotNull(coordinator.nextDraft(pubkey, true, emptyMap(), 100))))
            val error = runCatching { coordinator.nextDraft(pubkey, true, desired, 100) }.exceptionOrNull()
            assertTrue(error is LabelPublicationWaitException)
            assertEquals(101L, (error as LabelPublicationWaitException).retryAtSeconds)
            assertEquals(101L, requireNotNull(coordinator.nextDraft(pubkey, true, desired, 101)).createdAt)
        } finally { directory.deleteRecursively() }
    }

    private fun sign(draft: LabelEventDraft): NostrEvent {
        val id = EventHasher.hashId(draft.pubkey, draft.createdAt, draft.kind, draft.tags.map { it.toTypedArray() }.toTypedArray(), draft.content)
        return NostrEvent(id, draft.pubkey, draft.createdAt, draft.kind, draft.tags, draft.content, Secp256k1InstanceKotlin.signSchnorr(id.bytes(), secret, ByteArray(32)).hex())
    }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
