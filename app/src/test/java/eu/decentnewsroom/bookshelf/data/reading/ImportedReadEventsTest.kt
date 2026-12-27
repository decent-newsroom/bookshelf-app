package eu.decentnewsroom.bookshelf.data.reading

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import eu.decentnewsroom.bookshelf.data.nostr.BackgroundSignerResult
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.PublishReport
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ImportedReadEventsTest {
    private val secret = ByteArray(32) { 12 }
    private val owner = Secp256k1InstanceKotlin.compressedPubKeyFor(secret).copyOfRange(1, 33).hex()
    private val session = NostrSignerSession(owner, "test.signer")
    private val coordinate = "30040:$owner:book"

    @Test fun importedReadIsVisibleOfflineAndDeletionOnlyRemovesImportedEvidence() = runBlocking {
        val directory = Files.createTempDirectory("imported-read").toFile()
        try {
            val store = ReadingStateStore(directory.resolve("reading.json"))
            val repository = repository(store)
            val read = sign(ReadingEvents.finishedDraft(owner, coordinate, 100))
            repository.importReadEvents(owner, listOf(read))
            assertTrue(repository.state.value.preferences.finishedDeviceOnly)
            assertEquals(coordinate, repository.state.value.finished.single().bookCoordinate)
            assertEquals(coordinate, repository(store).state.value.finished.single().bookCoordinate)
            val deletion = sign(NostrEvent(pubkey = owner, createdAt = 101, kind = 5, tags = listOf(listOf("e", read.id), listOf("k", "1985"))))
            repository.importReadEvents(owner, listOf(deletion))
            assertTrue(repository.state.value.finished.isEmpty())
            repository.importReadEvents(owner, listOf(read))
            assertTrue(repository.state.value.finished.isEmpty())
        } finally { directory.deleteRecursively() }
    }

    private fun repository(store: ReadingStateStore) = ReadingStateRepository(
        store, object : ReadingTransport {
            override suspend fun snapshot(pubkey: String): NostrEvent? = error("Unexpected relay read")
            override suspend fun finished(pubkey: String): List<NostrEvent> = error("Unexpected relay read")
            override suspend fun resolve(coordinates: List<String>): List<BookSummary> = error("Unexpected relay read")
            override suspend fun writeRelays(pubkey: String): List<String> = error("Unexpected relay read")
            override suspend fun publish(event: NostrEvent, relay: String): PublishReport = error("Unexpected relay publish")
        }, online = { false }, localRelay = { null }, backgroundSign = { _, _ -> BackgroundSignerResult.Unavailable }, initialSession = session,
    )

    private fun sign(draft: NostrEvent): NostrEvent {
        val id = EventHasher.hashId(draft.pubkey, draft.createdAt, draft.kind, draft.tags.map { it.toTypedArray() }.toTypedArray(), draft.content)
        val bytes = id.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return draft.copy(id = id, sig = Secp256k1InstanceKotlin.signSchnorr(bytes, secret, ByteArray(32)).hex())
    }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
