package eu.decentnewsroom.bookshelf.data.bookshelf

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import eu.decentnewsroom.bookshelf.data.labels.LabelEventDraft
import eu.decentnewsroom.bookshelf.data.labels.LabelEventFactory
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class PersonalLabelImportTest {
    private val secret = ByteArray(32) { 11 }
    private val author = Secp256k1InstanceKotlin.compressedPubKeyFor(secret).copyOfRange(1, 33).hex()
    private val coordinate = "30040:$author:book"

    @Test fun deletionBeforeLabelAndOfflineRemovalSurviveRestart() = runBlocking {
        val root = Files.createTempDirectory("personal-label-import").toFile()
        try {
            val store = PersonalLabelStore(root); store.setOwner(author)
            val first = sign(LabelEventFactory.create(author, coordinate, "History", 100))
            val second = sign(LabelEventFactory.create(author, coordinate, "History", 101))
            store.mergeRemoteEvents(author, listOf(first), 0)
            val beforeRead = store.state.value.revision
            store.setLabels(coordinate, emptyList(), author)
            store.mergeRemoteEvents(author, listOf(second), beforeRead)
            assertTrue(store.state.value.labelsByBook.isEmpty())
            assertEquals(setOf(first.id, second.id), store.state.value.removedRemoteIds)
            val reopened = PersonalLabelStore(root); reopened.setOwner(author)
            assertTrue(reopened.state.value.labelsByBook.isEmpty())
            assertEquals(setOf(first.id, second.id), reopened.state.value.removedRemoteIds)
            val third = sign(LabelEventFactory.create(author, coordinate, "Poetry", 102))
            val deletion = sign(LabelEventFactory.deletion(author, listOf(third.id), 103))
            reopened.mergeRemoteEvents(author, listOf(deletion), reopened.state.value.revision)
            reopened.mergeRemoteEvents(author, listOf(third), reopened.state.value.revision)
            assertTrue(reopened.state.value.labelsByBook.isEmpty())
            val readded = sign(LabelEventFactory.create(author, coordinate, "History", System.currentTimeMillis() / 1000 + 1))
            reopened.mergeRemoteEvents(author, listOf(readded), reopened.state.value.revision)
            assertEquals(listOf("History"), reopened.state.value.labelsByBook[coordinate])
        } finally { root.deleteRecursively() }
    }

    @Test fun remoteDeletionRespectsUnchangedPublishedBaselineAndNewerLocalEdit() = runBlocking {
        val root = Files.createTempDirectory("personal-label-conflict").toFile()
        try {
            val store = PersonalLabelStore(root); store.setOwner(author)
            store.setLabels(coordinate, listOf("History"), author)
            val original = sign(LabelEventFactory.create(author, coordinate, "History", 100))
            store.markPublished(original, author, store.state.value.revision)
            val deletion = sign(LabelEventFactory.deletion(author, listOf(original.id), 101))
            val start = store.state.value.revision
            store.setLabels(coordinate, emptyList(), author)
            store.setLabels(coordinate, listOf("History"), author)
            store.mergeRemoteEvents(author, listOf(deletion), start, listOf(original))
            assertEquals(listOf("History"), store.state.value.labelsByBook[coordinate])
            store.setOwner(null)
            assertTrue(store.state.value.labelsByBook.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun remoteDeletionClearsUnchangedPublishedAssignment() = runBlocking {
        val root = Files.createTempDirectory("personal-label-deleted").toFile()
        try {
            val store = PersonalLabelStore(root); store.setOwner(author)
            store.setLabels(coordinate, listOf("History"), author)
            val original = sign(LabelEventFactory.create(author, coordinate, "History", 100))
            store.markPublished(original, author, store.state.value.revision)
            val deletion = sign(LabelEventFactory.deletion(author, listOf(original.id), 101))
            store.mergeRemoteEvents(author, listOf(deletion), store.state.value.revision, listOf(original))
            assertTrue(store.state.value.labelsByBook.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun importBarrierSurvivesRestartAndClearsWithSuccessfulMerge() = runBlocking {
        val root = Files.createTempDirectory("personal-label-barrier").toFile()
        try {
            val store = PersonalLabelStore(root); store.setOwner(author)
            store.beginRemoteImport(author)
            store.setLabels(coordinate, listOf("Local"), author)
            val reopened = PersonalLabelStore(root); reopened.setOwner(author)
            assertTrue(reopened.state.value.importPending)
            reopened.mergeRemoteEvents(author, emptyList(), reopened.state.value.revision)
            assertFalse(reopened.state.value.importPending)
            assertEquals(listOf("Local"), reopened.state.value.labelsByBook[coordinate])
        } finally { root.deleteRecursively() }
    }

    private fun sign(draft: LabelEventDraft): NostrEvent {
        val id = EventHasher.hashId(draft.pubkey, draft.createdAt, draft.kind, draft.tags.map { it.toTypedArray() }.toTypedArray(), draft.content)
        val bytes = id.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return NostrEvent(id, draft.pubkey, draft.createdAt, draft.kind, draft.tags, draft.content, Secp256k1InstanceKotlin.signSchnorr(bytes, secret, ByteArray(32)).hex())
    }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
