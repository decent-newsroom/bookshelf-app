package eu.decentnewsroom.bookshelf.data.nostr

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.client.INostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.PublishResult
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.OkMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toRelay.Command
import com.vitorpamplona.quartz.nip01Core.relay.commands.toRelay.EventCmd
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap

/** One Quartz writer per destination. Different signed IDs can await OK on the same connection. */
internal class QuartzEventPublisher(
    private val client: INostrClient,
    private val destination: NormalizedRelayUrl,
) : RelayConnectionListener, AutoCloseable {
    private class Attempt {
        val reply = CompletableDeferred<RelayPublishOutcome>()
        var observers = 0
    }

    private val pending = ConcurrentHashMap<String, Attempt>()
    private var closed = false

    init {
        client.addConnectionListener(this)
    }

    suspend fun publish(event: Event): RelayPublishOutcome {
        currentCoroutineContext().ensureActive()
        val attempt = register(event)
        try {
            return attempt.reply.await()
        } finally {
            synchronized(this) {
                attempt.observers--
                if (attempt.observers == 0) pending.remove(event.id, attempt)
            }
        }
    }

    /** Serialize only the handoff to Quartz. A second observer shares the first send. */
    @Synchronized private fun register(event: Event): Attempt {
        if (closed) throw CancellationException("Relay client closed.")
        pending[event.id]?.let {
            it.observers++
            return it
        }
        val attempt = Attempt()
        attempt.observers++
        pending[event.id] = attempt
        try {
            client.publish(event, setOf(destination))
        } catch (cancelled: CancellationException) {
            pending.remove(event.id, attempt)
            throw cancelled
        } catch (failure: Exception) {
            pending.remove(event.id, attempt)
            attempt.reply.complete(transportFailure(destination, failure.message))
        }
        return attempt
    }

    override fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
        if (msg !is OkMessage || pending.isEmpty()) return
        val reason = safePublishReason(msg.message)
        val type = when {
            msg.success -> RelayPublishOutcomeType.ACCEPTED
            reason.contains("auth-required", ignoreCase = true) || reason.contains("auth required", ignoreCase = true) ->
                RelayPublishOutcomeType.AUTHENTICATION_REQUIRED
            else -> RelayPublishOutcomeType.REJECTED
        }
        complete(relay.url, msg.eventId, RelayPublishOutcome(relay.url.url, type, reason.ifBlank { null }))
    }

    override fun onSent(relay: IRelayClient, cmdStr: String, cmd: Command, success: Boolean) {
        if (!success && cmd is EventCmd) {
            complete(relay.url, cmd.event.id, transportFailure(relay.url, "Could not send event."))
        }
    }

    override fun onEventGaveUp(relay: IRelayClient, event: Event) =
        complete(relay.url, event.id, transportFailure(relay.url, "Relay delivery attempts exhausted."))

    override fun onDisconnected(relay: IRelayClient) =
        complete(relay.url, null, transportFailure(relay.url, PublishResult.DISCONNECTED))

    override fun onCannotConnect(relay: IRelayClient, errorMessage: String) =
        complete(relay.url, null, transportFailure(relay.url, PublishResult.CANNOT_CONNECT_PREFIX + errorMessage))

    private fun complete(relay: NormalizedRelayUrl, eventId: String?, outcome: RelayPublishOutcome) {
        if (relay != destination) return
        if (eventId != null) {
            pending.remove(eventId)?.reply?.complete(outcome)
        } else {
            pending.entries.toList().forEach { (id, attempt) ->
                if (pending.remove(id, attempt)) attempt.reply.complete(outcome)
            }
        }
    }

    private fun transportFailure(relay: NormalizedRelayUrl, reason: String?) =
        RelayPublishOutcome(relay.url, RelayPublishOutcomeType.TRANSPORT_FAILURE, safePublishReason(reason).ifBlank { null })

    @Synchronized override fun close() {
        closed = true
        client.removeConnectionListener(this)
        pending.values.toList().forEach { it.reply.cancel() }
        pending.clear()
    }
}

private const val MAX_REASON_LENGTH = 240

internal fun safePublishReason(reason: String?) =
    reason.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_REASON_LENGTH)
