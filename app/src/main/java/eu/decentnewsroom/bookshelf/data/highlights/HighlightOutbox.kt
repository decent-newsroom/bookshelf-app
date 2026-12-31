package eu.decentnewsroom.bookshelf.data.highlights

import android.content.Context
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventContext
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.data.nostr.PublicationQueue
import eu.decentnewsroom.bookshelf.data.nostr.PublishReport
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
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

/**
 * Durable app-private queue for signed NIP-84 highlights. A Nostr citation also carries the
 * exact signed chapter. An EPUB citation publishes only the highlight.
 *
 * Events are written before any relay work. Per-relay acknowledgement is retained separately for
 * each event, so retrying never changes a signed event ID. Explicit user completion is persisted
 * separately from relay acknowledgements.
 */
class HighlightOutbox internal constructor(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(File(File(context.applicationContext.filesDir, "bookshelf"), FILE_NAME))

    private val mutex = Mutex()
    private val revision = MutableStateFlow(0L)
    /** Emitted only after durable writes, so observers can reread the authoritative queue. */
    val changes = revision.asStateFlow()

    suspend fun enqueue(
        highlight: NostrEvent,
        chapter: NostrEvent,
        localHighlightId: String = "",
    ): HighlightOutboxEntry = enqueueSigned(highlight, chapter, localHighlightId)

    suspend fun enqueueEpub(
        highlight: NostrEvent,
        localHighlightId: String,
    ): HighlightOutboxEntry = enqueueSigned(highlight, null, localHighlightId)

    private suspend fun enqueueSigned(
        highlight: NostrEvent,
        chapter: NostrEvent?,
        localHighlightId: String,
    ): HighlightOutboxEntry = withContext(Dispatchers.IO) {
        validate(highlight, chapter, localHighlightId)
        mutex.withLock {
            val state = read()
            val existing = state.entries.firstOrNull { it.event.id == highlight.id }
            when {
                existing == null -> HighlightOutboxEntry(
                    event = highlight,
                    chapterEvent = chapter,
                    localHighlightId = localHighlightId,
                    queuedAtMillis = now(),
                    nextRetryAtMillis = now(),
                ).also { write(state.copy(entries = state.entries + it)) }
                existing.chapterEvent?.id != chapter?.id ->
                    throw IllegalArgumentException("A highlight event ID cannot be paired with a different chapter event.")
                existing.localHighlightId.isBlank() && localHighlightId.isNotBlank() ->
                    existing.copy(localHighlightId = localHighlightId).also { replacement ->
                        write(state.copy(entries = state.entries.map { if (it.event.id == highlight.id) replacement else it }))
                    }
                existing.localHighlightId.isNotBlank() && localHighlightId.isNotBlank() && existing.localHighlightId != localHighlightId ->
                    throw IllegalArgumentException("A highlight event ID is already linked to another local highlight.")
                else -> existing
            }
        }
    }

    suspend fun pending(): List<HighlightOutboxEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { read().entries.filterNot(HighlightOutboxEntry::isComplete) }
    }

    /** Includes completed entries so private highlight records can recover their delivery state. */
    suspend fun entries(): List<HighlightOutboxEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { read().entries }
    }

    /** Explicit user completion, retained separately from actual relay acknowledgements. */
    internal suspend fun markPendingDelivered() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = read()
            val completedAt = now()
            write(state.copy(entries = state.entries.map { entry ->
                if (entry.isComplete) entry else entry.copy(
                    completedByUserAtMillis = completedAt,
                    lastFailure = null,
                    local = entry.local.mapValues { (_, pair) -> pair.copy(highlightFailure = null, chapterFailure = null) },
                    remote = entry.remote.mapValues { (_, pair) -> pair.copy(highlightFailure = null, chapterFailure = null) },
                )
            }))
        }
    }

    internal suspend fun update(eventId: String, transform: (HighlightOutboxEntry) -> HighlightOutboxEntry): HighlightOutboxEntry? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = read()
                val old = state.entries.firstOrNull { it.event.id == eventId } ?: return@withLock null
                if (old.completedByUserAtMillis != null) return@withLock old
                val next = transform(old)
                write(state.copy(entries = state.entries.map { if (it.event.id == eventId) next else it }))
                next
            }
        }

    internal fun validate(entry: HighlightOutboxEntry) =
        validate(entry.event, entry.chapterEvent, entry.localHighlightId, retry = true)

    private fun validate(highlight: NostrEvent, chapter: NostrEvent?, localHighlightId: String, retry: Boolean = false) {
        NostrEventVerifier.requireVerified(highlight, context = NostrEventContext(expectedKind = BookKinds.HIGHLIGHT))
        if (chapter == null) {
            require(localHighlightId.isNotBlank()) { "An EPUB highlight must be linked to a local highlight." }
            HighlightEventFactory.requireEpubHighlight(highlight, retry)
            return
        }
        require(EPUB_MIME_LABEL !in highlight.tags && listOf("m", EPUB_MEDIA_TYPE) !in highlight.tags) {
            "An EPUB highlight cannot include a signed chapter."
        }
        NostrEventVerifier.requireVerified(chapter, context = NostrEventContext(expectedKind = BookKinds.PUBLICATION_CONTENT))
        val chapterIdentifier = chapter.tags.firstOrNull { it.getOrNull(0) == "d" }?.getOrNull(1)
            ?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("The cited chapter must have a d tag.")
        val coordinate = "${BookKinds.PUBLICATION_CONTENT}:${chapter.pubkey.lowercase()}:$chapterIdentifier"
        require(highlight.tags.any { it.getOrNull(0) == "e" && it.getOrNull(1) == chapter.id }) {
            "The highlight must cite its exact chapter event with an e tag."
        }
        require(highlight.tags.any { it.getOrNull(0) == "a" && it.getOrNull(1) == coordinate }) {
            "The highlight must cite its chapter coordinate with an a tag."
        }
    }

    private fun read(): PersistedOutbox {
        if (!file.exists()) return PersistedOutbox()
        if (!file.isFile) throw IllegalStateException("Highlight outbox path is not a file.")
        return try {
            json.decodeFromString(PersistedOutbox.serializer(), file.readText(Charsets.UTF_8))
        } catch (failure: Exception) {
            throw IllegalStateException("Could not read highlight outbox; the queued signed events were left untouched.", failure)
        }
    }

    private fun write(value: PersistedOutbox) {
        file.parentFile?.mkdirs()
        val temporary = File(requireNotNull(file.parentFile), "$FILE_NAME.tmp")
        temporary.writeText(json.encodeToString(PersistedOutbox.serializer(), value), Charsets.UTF_8)
        runCatching { Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) }
            .recoverCatching { Files.move(temporary.toPath(), file.toPath(), REPLACE_EXISTING) }
            .getOrElse { failure -> temporary.delete(); throw IllegalStateException("Could not update highlight outbox.", failure) }
        revision.value += 1
    }

    @Serializable private data class PersistedOutbox(val entries: List<HighlightOutboxEntry> = emptyList())

    private companion object {
        const val FILE_NAME = "highlight-outbox-v1.json"
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    }
}

@Serializable
enum class HighlightDeliveryState { PENDING, ACCEPTED, FAILED }

@Serializable
data class HighlightPairDelivery(
    val highlight: HighlightDeliveryState = HighlightDeliveryState.PENDING,
    val chapter: HighlightDeliveryState = HighlightDeliveryState.PENDING,
    val highlightFailure: String? = null,
    val chapterFailure: String? = null,
) {
    val isComplete: Boolean get() = highlight == HighlightDeliveryState.ACCEPTED && chapter == HighlightDeliveryState.ACCEPTED
}

@Serializable
data class HighlightOutboxEntry(
    val event: NostrEvent,
    /** Null only for EPUB highlights. Chapter acknowledgement fields are unused in that case. */
    val chapterEvent: NostrEvent? = null,
    val localHighlightId: String = "",
    val queuedAtMillis: Long,
    /** Acknowledgements for the current configured local Citrine URL(s). */
    val local: Map<String, HighlightPairDelivery> = emptyMap(),
    /** Acknowledgements for the immutable remote route set resolved on the first online attempt. */
    val remote: Map<String, HighlightPairDelivery> = emptyMap(),
    val remoteRoutesResolved: Boolean = false,
    val attempts: Int = 0,
    val nextRetryAtMillis: Long,
    val lastFailure: String? = null,
    val completedByUserAtMillis: Long? = null,
) {
    val isComplete: Boolean
        get() = completedByUserAtMillis != null ||
            (remoteRoutesResolved && (local.isNotEmpty() || remote.isNotEmpty()) &&
                (local.values + remote.values).all { pair ->
                    if (chapterEvent == null) pair.highlight == HighlightDeliveryState.ACCEPTED else pair.isComplete
                })

    val deliveryLabel: String
        get() = when {
            isComplete -> "Published"
            lastFailure != null -> "Retrying"
            else -> "Pending"
        }
}

/**
 * Submits each highlight before any cited chapter. Local delivery works while offline. Remote
 * route discovery and publication are strictly gated by validated internet connectivity.
 */
class HighlightOutboxDispatcher(
    private val outbox: HighlightOutbox,
    private val relaySync: BookshelfRelaySync,
    private val localRelayUrl: () -> String?,
    private val isOnline: () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
    private val resolveRemoteRoutes: suspend (NostrEvent, String?) -> List<String> = { event, publisher ->
        relaySync.highlightRelayUrls(event, publisher)
    },
    private val publishToRoutes: suspend (NostrEvent, Collection<String>) -> PublishReport = { event, routes ->
        relaySync.publishHighlightEventToRelays(event, routes)
    },
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val dispatchMutex = Mutex()
    private val publications = PublicationQueue(scope, dispatchMutex)

    suspend fun clearPending() = dispatchMutex.withLock {
        outbox.markPendingDelivered()
        publications.clear()
    }

    suspend fun enqueueAndTryDeliver(
        highlight: NostrEvent,
        chapter: NostrEvent,
        localHighlightId: String = "",
    ): HighlightOutboxEntry = dispatchMutex.withLock {
        deliver(outbox.enqueue(highlight, chapter, localHighlightId))
    }

    /** Processes due, incomplete entries. Returns the number of entries examined. */
    suspend fun syncPending(force: Boolean = false): Int = dispatchMutex.withLock {
        val due = outbox.pending().filter { force || it.nextRetryAtMillis <= now() }
        for (entry in due) {
            deliver(entry)
        }
        due.size
    }

    private suspend fun deliver(entry: HighlightOutboxEntry): HighlightOutboxEntry {
        if (entry.isComplete) return entry
        outbox.validate(entry)
        var current = deliverLocal(entry, normalizedRelay(localRelayUrl()))
        if (isOnline()) current = deliverRemote(current)
        return current
    }

    private suspend fun deliverLocal(entry: HighlightOutboxEntry, relayUrl: String?): HighlightOutboxEntry {
        val current = outbox.update(entry.event.id) { previous ->
            // Local relay configuration is mutable. Retire acknowledgements for old endpoints so
            // they neither conceal a new endpoint nor keep the pair pending forever.
            val delivery = relayUrl?.let { previous.local[it] ?: previous.remote[it] ?: HighlightPairDelivery() }
            previous.copy(
                local = relayUrl?.let { mapOf(it to requireNotNull(delivery)) }.orEmpty(),
                remote = if (relayUrl == null) previous.remote else previous.remote - relayUrl,
            )
        } ?: return entry
        if (relayUrl == null) return current
        return deliverToRoutes(current, setOf(relayUrl), local = true)
    }

    private suspend fun deliverRemote(entry: HighlightOutboxEntry): HighlightOutboxEntry {
        val current = if (entry.remoteRoutesResolved) entry else {
            val routes = try {
                resolveRemoteRoutes(entry.event, entry.chapterEvent?.pubkey)
                    .mapNotNull(::normalizedRelay)
                    .filter { it != normalizedRelay(localRelayUrl()) }
                    .toCollection(LinkedHashSet())
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                return persistFailure(entry, remoteFailure = failure.message ?: "Could not resolve highlight relay routes.")
            }
            if (routes.isEmpty()) {
                return persistFailure(entry, remoteFailure = "No remote highlight relay routes were resolved.")
            }
            outbox.update(entry.event.id) { previous ->
                previous.copy(
                    remoteRoutesResolved = true,
                    remote = previous.remote + routes.associateWith { previous.remote[it] ?: HighlightPairDelivery() },
                )
            } ?: return entry
        }
        if (!isOnline()) return current
        return deliverToRoutes(current, current.remote.keys, local = false)
    }

    private suspend fun deliverToRoutes(entry: HighlightOutboxEntry, routes: Collection<String>, local: Boolean): HighlightOutboxEntry {
        var current = entry
        for (event in listOfNotNull(entry.event, entry.chapterEvent)) {
            val highlight = event.id == entry.event.id
            for (relay in routes) {
                if (!local && !isOnline()) return current
                val pair = (if (local) current.local else current.remote)[relay] ?: continue
                if ((if (highlight) pair.highlight else pair.chapter) == HighlightDeliveryState.ACCEPTED) continue
                val report = publications.submit(event.id, relay, ownerId = entry.event.id,
                    send = { publishToRoutes(event, listOf(relay)) },
                    onReply = { persistReply(entry, relay, it, highlight) },
                ) ?: continue
                current = persistReply(current, relay, report, highlight)
            }
        }
        return current
    }

    private suspend fun persistReply(
        entry: HighlightOutboxEntry,
        relay: String,
        report: PublishReport,
        highlight: Boolean,
    ): HighlightOutboxEntry =
        outbox.update(entry.event.id) { previous ->
            // The same URL can move between local and remote while its reply is pending.
            val local = relay in previous.local
            val deliveries = if (local) previous.local else previous.remote
            val pair = deliveries[relay] ?: return@update previous
            val outcome = report.outcomes.singleOrNull()
            val accepted = outcome?.isDurablyAccepted() == true
            val state = if (accepted) HighlightDeliveryState.ACCEPTED else HighlightDeliveryState.FAILED
            val failure = if (accepted) null else outcome?.reason
                ?: outcome?.type?.name?.lowercase()?.replace('_', ' ') ?: "Missing publication result."
            val updated = if (highlight) pair.copy(highlight = state, highlightFailure = failure)
                else pair.copy(chapter = state, chapterFailure = failure)
            previous.withAttempt(local, deliveries + (relay to updated), failure)
        } ?: entry

    private suspend fun persistFailure(entry: HighlightOutboxEntry, remoteFailure: String): HighlightOutboxEntry =
        outbox.update(entry.event.id) { previous ->
            previous.withAttempt(local = false, deliveries = previous.remote, failure = remoteFailure)
        } ?: entry

    private fun HighlightOutboxEntry.withAttempt(local: Boolean, deliveries: Map<String, HighlightPairDelivery>, failure: String?): HighlightOutboxEntry {
        val attempts = attempts + 1
        val updated = if (local) {
            copy(local = deliveries, attempts = attempts, nextRetryAtMillis = now() + retryDelay(attempts), lastFailure = failure)
        } else {
            copy(remote = deliveries, attempts = attempts, nextRetryAtMillis = now() + retryDelay(attempts), lastFailure = failure)
        }
        // A successful chapter report must not hide an outstanding highlight failure (or vice versa).
        val outstandingFailure = (updated.local.values + updated.remote.values).firstNotNullOfOrNull {
            it.highlightFailure ?: it.chapterFailure
        }
        return updated.copy(lastFailure = if (updated.isComplete) null else outstandingFailure ?: failure ?: lastFailure)
    }

    private fun normalizedRelay(rawUrl: String?): String? = rawUrl?.let(RelayUrlNormalizer::normalizeOrNull)?.url

    private fun retryDelay(attempt: Int): Long = (1_000L shl (attempt - 1).coerceAtMost(10)).coerceAtMost(MAX_RETRY_DELAY_MILLIS)

    private companion object { const val MAX_RETRY_DELAY_MILLIS = 15 * 60 * 1_000L }
}
