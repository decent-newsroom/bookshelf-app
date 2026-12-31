package eu.decentnewsroom.bookshelf.data.nostr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The dispatcher holds [lock] while selecting work and starting sends. Only recording a late
 * reply reacquires that lock. A retry can therefore visit other events while a relay is silent.
 */
internal class PublicationQueue(private val scope: CoroutineScope, private val lock: Mutex) {
    private class Attempt(val reply: Deferred<PublishReport>) {
        // Several highlight entries can cite the same signed chapter.
        val observers = mutableMapOf<String, suspend (PublishReport) -> Unit>()
    }

    private val pending = mutableMapOf<Pair<String, String>, Attempt>()

    fun isPending(eventId: String, relay: String) = (eventId to relay) in pending

    /** Return an immediate verdict when available. Otherwise the application owns the wait. */
    suspend fun submit(
        eventId: String,
        relay: String,
        ownerId: String = eventId,
        send: suspend () -> PublishReport,
        onReply: suspend (PublishReport) -> Unit,
    ): PublishReport? {
        currentCoroutineContext().ensureActive()
        scope.ensureActive()
        val key = eventId to relay
        pending[key]?.let {
            it.observers[ownerId] = onReply
            return null
        }
        // Start in queue order up to the first suspension, including parent before child.
        val reply = scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                send()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val outcome = RelayPublishOutcome(relay, RelayPublishOutcomeType.TRANSPORT_FAILURE, safePublishReason(failure.message))
                PublishReport(0, 1, eventId, listOf(outcome))
            }
        }
        if (reply.isCompleted) return reply.await()
        val attempt = Attempt(reply)
        attempt.observers[ownerId] = onReply
        pending[key] = attempt
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val report = reply.await()
                lock.withLock {
                    if (pending[key] !== attempt) return@withLock
                    pending.remove(key)
                    for (record in attempt.observers.values) {
                        try {
                            record(report)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // An unsuccessful write leaves the durable entry pending for retry.
                        }
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    lock.withLock { pending.remove(key, attempt) }
                }
            }
        }
        return null
    }

    /** Called under the dispatch lock after the user completion marker has been saved. */
    fun clear() {
        val retired = pending.values.toList()
        pending.clear()
        retired.forEach { it.reply.cancel() }
    }
}
