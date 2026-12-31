package eu.decentnewsroom.bookshelf.data.labels

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.PublicationQueue
import eu.decentnewsroom.bookshelf.data.nostr.PublishReport
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Deliver durable signed labels without changing their IDs. The caller owns retry scheduling. */
class LabelOutboxDispatcher(
    private val outbox: LabelOutbox,
    private val relaySync: BookshelfRelaySync,
    private val localRelayUrl: () -> String?,
    private val isOnline: () -> Boolean,
    private val canPublish: (String) -> Boolean,
    private val canDeliverEvent: (NostrEvent) -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val mutex = Mutex()
    private val publications = PublicationQueue(scope, mutex)

    suspend fun deliverSaved(entry: LabelOutboxEntry, owner: String): LabelOutboxEntry = mutex.withLock {
        val current = outbox.entry(entry.event.id) ?: return@withLock entry
        if (!eligible(current, owner)) return@withLock current
        deliver(current, owner)
    }

    suspend fun syncPending(owner: String, force: Boolean = false): Int = mutex.withLock {
        if (!canPublish(owner)) return@withLock 0
        val due = outbox.pending().filter { it.event.pubkey == owner && (force || it.nextRetryAtMillis <= now()) }
        // Record label attempts before selecting destinations for their deletions.
        for (entry in due.sortedBy { if (it.event.kind == 5) 1 else 0 }) {
            if (!canPublish(owner)) break
            deliver(outbox.entry(entry.event.id) ?: continue, owner)
        }
        due.size
    }

    private fun eligible(entry: LabelOutboxEntry, owner: String) =
        !entry.isComplete && entry.event.pubkey == owner && canPublish(owner)

    private suspend fun parents(entry: LabelOutboxEntry): List<LabelOutboxEntry>? {
        if (entry.event.kind != 5) return emptyList()
        val ids = entry.event.tags.filter { it.firstOrNull() == "e" }.mapNotNull { it.getOrNull(1) }.distinct()
        if (ids.isEmpty()) return null
        val result = ids.map { outbox.entry(it) ?: return null }
        return result.takeIf { entries -> entries.all { it.event.kind == 1985 && it.event.pubkey == entry.event.pubkey } }
    }

    private suspend fun deliver(entry: LabelOutboxEntry, owner: String): LabelOutboxEntry {
        if (!eligible(entry, owner)) return entry
        if (entry.event.kind == 1985 && !canDeliverEvent(entry.event)) {
            return outbox.update(entry.event.id) { it.copy(superseded = true) } ?: entry
        }
        try { outbox.validateEvent(entry.event) }
        catch (cause: Exception) { return failure(entry, cause.message ?: "The queued label event is invalid.") }
        val targets = parents(entry) ?: return failure(entry, "The label being removed is unavailable.")
        try { targets.forEach { if (it.imported) outbox.validateImportedEvent(it.event) else outbox.validateEvent(it.event) } }
        catch (cause: Exception) { return failure(entry, cause.message ?: "A queued label event is invalid.") }
        var current = entry
        val local = localRelayUrl()
        if (current.citrineRelayUrl != local) {
            current = outbox.update(current.event.id) {
                it.copy(citrineRelayUrl = local, citrine = if (local == null) LabelDeliveryState.NOT_CONFIGURED else LabelDeliveryState.PENDING)
            } ?: current
        }
        // Never newly publish a removed label merely to deliver its deletion.
        val localEligible = local != null && targets.all { localState(it, local) in attempted || remoteState(it, local) in attempted }
        if (current.event.kind == 5 && !localEligible && current.citrine != LabelDeliveryState.NOT_CONFIGURED) {
            current = outbox.update(current.event.id) { it.copy(citrine = LabelDeliveryState.NOT_CONFIGURED) } ?: current
        }
        if (localEligible && current.citrine == LabelDeliveryState.NOT_CONFIGURED) {
            current = outbox.update(current.event.id) { it.copy(citrine = LabelDeliveryState.PENDING) } ?: current
        }
        if (local != null && localEligible && current.citrine != LabelDeliveryState.ACCEPTED &&
            !publications.isPending(entry.event.id, local) && canPublish(owner) && canDeliverEvent(current.event)) {
            current = try {
                current = outbox.update(current.event.id) { it.copy(citrine = LabelDeliveryState.IN_FLIGHT, localHistory = it.localHistory + (local to LabelDeliveryState.IN_FLIGHT)) } ?: current
                if (!canPublish(owner) || !canDeliverEvent(current.event)) return current
                val report = publications.submit(entry.event.id, local,
                    send = { relaySync.publishToRelay(entry.event, local) },
                    onReply = { saveLocal(entry, local, it) },
                )
                if (report != null) saveLocal(current, local, report) else current
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (cause: Exception) { failure(current, cause.message ?: "Could not reach the local relay.", local = true) }
        }
        if (current.event.kind == 1985 && !canDeliverEvent(current.event)) {
            return outbox.update(current.event.id) { it.copy(superseded = true) } ?: current
        }
        if (!isOnline() || !canPublish(owner)) return current

        val resolved = try {
            if (current.event.kind == 5) {
                targets.flatMap { target ->
                    target.remote.filterValues { it in attempted }.keys + target.localHistory.filterValues { it in attempted }.keys +
                        listOfNotNull(target.citrineRelayUrl?.takeIf { target.citrine in attempted })
                }.distinct()
            } else {
                val coordinate = current.event.tags.firstOrNull { it.firstOrNull() == "a" }?.getOrNull(1)
                val publisher = coordinate?.split(':', limit = 3)?.getOrNull(1) ?: current.event.pubkey
                relaySync.ratingRelayUrls(current.event, publisher)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (cause: Exception) { return failure(current, cause.message ?: "Could not resolve label relay routes.") }
        if (!isOnline() || !canPublish(owner)) return current
        val localNormalized = local?.let(RelayUrlNormalizer::normalizeOrNull)?.url
        val routes = resolved.filter { route ->
            val normalized = RelayUrlNormalizer.normalizeOrNull(route)?.url
            normalized != null && normalized != localNormalized
        }
        if (routes.isEmpty()) {
            if (current.event.kind != 5) return failure(current, "No remote relay routes are available.")
            return outbox.update(current.event.id) { previous ->
                previous.copy(remoteRoutesResolved = true, superseded = !localEligible)
            } ?: current
        }
        current = outbox.update(current.event.id) { previous ->
            previous.copy(remoteRoutesResolved = true, remote = previous.remote + routes.associateWith { previous.remote[it] ?: LabelDeliveryState.PENDING })
        } ?: return current
        val pending = routes.filter { route ->
            current.remote[route] != LabelDeliveryState.ACCEPTED && targets.all { it.remote[route] in attempted || localState(it, route) in attempted }
        }
        for (route in pending) {
            if (publications.isPending(entry.event.id, route)) continue
            if (!canDeliverEvent(current.event)) {
                if (current.event.kind == 1985) current = outbox.update(current.event.id) { it.copy(superseded = true) } ?: current
                break
            }
            if (!isOnline() || !canPublish(owner)) break
            current = try {
                current = outbox.update(current.event.id) { it.copy(remote = it.remote + (route to LabelDeliveryState.IN_FLIGHT)) } ?: current
                if (!isOnline() || !canPublish(owner) || !canDeliverEvent(current.event)) break
                val report = publications.submit(entry.event.id, route,
                    send = { relaySync.publishRatingToRelays(entry.event, listOf(route)) },
                    onReply = { saveRemote(entry, it) },
                )
                if (report != null) saveRemote(current, report) else current
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (cause: Exception) { failure(current, cause.message ?: "Could not publish labels.") }
        }
        return current
    }

    private suspend fun saveLocal(entry: LabelOutboxEntry, relay: String, report: PublishReport): LabelOutboxEntry =
        outbox.update(entry.event.id) { previous ->
            val accepted = report.outcomes.any { it.isDurablyAccepted() }
            val state = if (accepted) LabelDeliveryState.ACCEPTED else LabelDeliveryState.FAILED
            val updated = previous.copy(localHistory = previous.localHistory + (relay to state))
            if (previous.citrineRelayUrl == relay) updated.withAttempt(citrine = state,
                failure = if (accepted) null else report.failureMessage()) else updated
        } ?: entry

    private suspend fun saveRemote(entry: LabelOutboxEntry, report: PublishReport): LabelOutboxEntry =
        outbox.update(entry.event.id) { previous ->
            val states = previous.remote.toMutableMap()
            report.outcomes.forEach { outcome ->
                if (states[outcome.relayUrl] != LabelDeliveryState.ACCEPTED) {
                    states[outcome.relayUrl] = if (outcome.isDurablyAccepted()) LabelDeliveryState.ACCEPTED else LabelDeliveryState.FAILED
                }
            }
            val failed = report.outcomes.isEmpty() || report.outcomes.any { !it.isDurablyAccepted() }
            previous.withAttempt(remote = states, failure = if (failed) report.failureMessage() else null)
        } ?: entry

    private suspend fun failure(entry: LabelOutboxEntry, message: String, local: Boolean = false): LabelOutboxEntry =
        outbox.update(entry.event.id) { previous ->
            val history = if (local && previous.citrineRelayUrl != null) previous.localHistory + (previous.citrineRelayUrl to LabelDeliveryState.FAILED) else previous.localHistory
            previous.copy(localHistory = history).withAttempt(citrine = if (local) LabelDeliveryState.FAILED else previous.citrine, failure = message)
        } ?: entry

    private fun localState(entry: LabelOutboxEntry, relay: String): LabelDeliveryState? =
        entry.localHistory[relay] ?: entry.citrine.takeIf { entry.citrineRelayUrl == relay }

    private fun remoteState(entry: LabelOutboxEntry, relay: String): LabelDeliveryState? {
        val normalized = RelayUrlNormalizer.normalizeOrNull(relay)?.url ?: return entry.remote[relay]
        return entry.remote.entries.firstOrNull { RelayUrlNormalizer.normalizeOrNull(it.key)?.url == normalized }?.value
    }

    private fun LabelOutboxEntry.withAttempt(
        citrine: LabelDeliveryState = this.citrine,
        remote: Map<String, LabelDeliveryState> = this.remote,
        failure: String?,
    ): LabelOutboxEntry {
        val count = attempts + 1
        val delay = (1_000L shl (count - 1).coerceIn(0, 10)).coerceAtMost(15 * 60 * 1_000L)
        return copy(citrine = citrine, remote = remote, attempts = count, nextRetryAtMillis = now() + delay, lastFailure = failure)
    }

    private companion object {
        val attempted = setOf(LabelDeliveryState.IN_FLIGHT, LabelDeliveryState.ACCEPTED, LabelDeliveryState.FAILED)
    }
}
