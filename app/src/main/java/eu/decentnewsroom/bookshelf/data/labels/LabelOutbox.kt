package eu.decentnewsroom.bookshelf.data.labels

import android.content.Context
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventContext
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Durable immutable signed events and their independent relay acknowledgements. */
class LabelOutbox internal constructor(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    constructor(context: Context) : this(File(File(context.applicationContext.filesDir, "bookshelf"), "label-outbox-v1.json"))
    private val mutex = Mutex()
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()

    suspend fun enqueue(event: NostrEvent): LabelOutboxEntry = withContext(Dispatchers.IO) {
        validateEvent(event)
        mutex.withLock {
            val saved = read()
            val existing = saved.entries.firstOrNull { it.event.id == event.id }
            if (existing != null) {
                require(existing.event == event) { "A signed event ID already belongs to a different event." }
                existing
            } else {
                if (event.kind == 5) {
                    val parents = event.tags.filter { it.firstOrNull() == "e" }.map { it[1] }
                    require(parents.all { id -> saved.entries.any { it.event.id == id && it.event.kind == 1985 && it.event.pubkey == event.pubkey } }) { "Label deletion must reference this account's queued label events." }
                }
                LabelOutboxEntry(event = event, queuedAtMillis = now(), nextRetryAtMillis = now()).also { write(saved.copy(entries = saved.entries + it)) }
            }
        }
    }

    /** Records observed, verified events as facts, never as work to publish.
     * Provenance is retained so a later local removal can target the relays that held the event.
     * Deletions can be observed before their target; neither is inferred from absence.
     */
    suspend fun recordImported(pubkey: String, observed: List<Pair<NostrEvent, Set<String>>>) = withContext(Dispatchers.IO) {
        val owner = pubkey.lowercase()
        val supported = observed.filter { (event, _) ->
            when (event.kind) {
                1985 -> importedLabelAssignment(event) != null
                5 -> event.tags.any { it.firstOrNull() == "e" && it.getOrNull(1)?.matches(Regex("^[a-f0-9]{64}$")) == true }
                else -> false
            }
        }
        supported.forEach { (event, _) ->
            require(event.pubkey == owner && event.kind in setOf(1985, 5)) { "Invalid imported label author or kind." }
            validateImportedEvent(event, owner)
        }
        mutex.withLock {
            val saved = read()
            var entries = saved.entries
            supported.groupBy { it.first.id }.values.forEach { group ->
                val event = group.first().first
                require(group.all { it.first == event }) { "Conflicting events have the same ID." }
                val relays = group.flatMap { it.second }.filter(String::isNotBlank).toSet()
                val prior = entries.firstOrNull { it.event.id == event.id }
                require(prior == null || prior.event == event) { "A signed event ID already belongs to a different event." }
                val updated = if (prior == null) {
                    LabelOutboxEntry(event = event, queuedAtMillis = now(), nextRetryAtMillis = now(),
                        remote = relays.associateWith { LabelDeliveryState.ACCEPTED }, remoteRoutesResolved = true, imported = true)
                } else {
                    prior.copy(remote = prior.remote + relays.associateWith { LabelDeliveryState.ACCEPTED })
                }
                entries = if (prior == null) entries + updated else entries.map { if (it.event.id == event.id) updated else it }
            }
            if (entries != saved.entries) write(saved.copy(entries = entries))
        }
    }

    internal fun validateImportedEvent(event: NostrEvent, owner: String = event.pubkey) {
        require(event.kind in setOf(1985, 5)) { "Invalid imported event kind." }
        if (event.kind == 1985) require(importedLabelAssignment(event) != null) { "Unsupported imported label." }
        NostrEventVerifier.requireVerified(event, context = NostrEventContext(expectedKind = event.kind, expectedPubkey = owner))
    }

    internal fun validateEvent(event: NostrEvent) {
        require(event.kind == 1985 || event.kind == 5) { "Unexpected label event kind." }
        LabelEventFactory.unsignedJson(LabelEventDraft(event.pubkey, event.createdAt, event.kind, event.tags, event.content))
        NostrEventVerifier.requireVerified(event, context = NostrEventContext(expectedKind = event.kind, expectedPubkey = event.pubkey))
    }

    suspend fun entries(): List<LabelOutboxEntry> = withContext(Dispatchers.IO) { mutex.withLock { read().entries } }
    suspend fun pending(): List<LabelOutboxEntry> = entries().filterNot(LabelOutboxEntry::isComplete)
    suspend fun entry(eventId: String): LabelOutboxEntry? = entries().firstOrNull { it.event.id == eventId }

    suspend fun update(eventId: String, transform: (LabelOutboxEntry) -> LabelOutboxEntry): LabelOutboxEntry? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val saved = read()
            val previous = saved.entries.firstOrNull { it.event.id == eventId } ?: return@withLock null
            val next = transform(previous)
            require(next.event == previous.event && next.queuedAtMillis == previous.queuedAtMillis) { "A queued signed event cannot be replaced." }
            write(saved.copy(entries = saved.entries.map { if (it.event.id == eventId) next else it }))
            next
        }
    }

    private fun read(): Disk {
        if (!file.exists()) return Disk()
        check(file.isFile) { "Label outbox path is not a file." }
        return try { json.decodeFromString(Disk.serializer(), file.readText(Charsets.UTF_8)) }
        catch (failure: Exception) { throw IllegalStateException("Could not read label outbox; queued events were left untouched.", failure) }
    }

    private fun write(value: Disk) {
        val directory = requireNotNull(file.parentFile)
        check(directory.exists() || directory.mkdirs()) { "Could not create label outbox directory." }
        val temporary = File(directory, "${file.name}.tmp")
        try {
            java.io.FileOutputStream(temporary).use { stream ->
                stream.write(json.encodeToString(Disk.serializer(), value).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            runCatching { Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) }
                .recoverCatching { Files.move(temporary.toPath(), file.toPath(), REPLACE_EXISTING) }.getOrThrow()
            revision.value += 1
        } catch (failure: Exception) {
            temporary.delete()
            throw IllegalStateException("Could not update label outbox.", failure)
        }
    }

    @Serializable private data class Disk(val entries: List<LabelOutboxEntry> = emptyList())
    private companion object { val json = Json { ignoreUnknownKeys = true; explicitNulls = false } }
}

@Serializable enum class LabelDeliveryState { NOT_CONFIGURED, PENDING, IN_FLIGHT, ACCEPTED, FAILED }

@Serializable data class LabelOutboxEntry(
    val event: NostrEvent,
    val queuedAtMillis: Long,
    val citrine: LabelDeliveryState = LabelDeliveryState.NOT_CONFIGURED,
    val citrineRelayUrl: String? = null,
    val localHistory: Map<String, LabelDeliveryState> = emptyMap(),
    val remote: Map<String, LabelDeliveryState> = emptyMap(),
    val remoteRoutesResolved: Boolean = false,
    val attempts: Int = 0,
    val nextRetryAtMillis: Long,
    val lastFailure: String? = null,
    val superseded: Boolean = false,
    val imported: Boolean = false,
) {
    val isComplete: Boolean get() = imported || superseded || (remoteRoutesResolved && (citrine == LabelDeliveryState.ACCEPTED || remote.isNotEmpty()) &&
        citrine !in setOf(LabelDeliveryState.PENDING, LabelDeliveryState.IN_FLIGHT, LabelDeliveryState.FAILED) && remote.values.all { it == LabelDeliveryState.ACCEPTED })
}
