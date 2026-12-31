package eu.decentnewsroom.bookshelf.data.nostr

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.client.EmptyNostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.INostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.OkMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toRelay.EventCmd
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class QuartzEventPublisherTest {
    private val client = RecordingClient()
    private val event = Event("a".repeat(64), "b".repeat(64), 1L, 1, emptyArray(), "", "c".repeat(128))
    private val first = relay("wss://first.example")
    private val publisher = QuartzEventPublisher(client, first.url)

    @Test
    fun laterEventFinishesWhileFirstKeepsWaitingForItsOwnOk() = runTest {
        val other = Event("d".repeat(64), event.pubKey, 2L, 1, emptyArray(), "", event.sig)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        val duplicate = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        val later = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(other) }
        client.listener!!.onIncomingMessage(first, "", OkMessage.accepted(other.id))
        client.listener!!.onIncomingMessage(relay("wss://unrelated.example"), "", OkMessage.accepted(event.id))
        client.listener!!.onSent(first, "", EventCmd(event), true)

        delay(60_000) // Virtual time, well beyond the old 15-second deadline.
        assertFalse(waiting.isCompleted)
        assertFalse(duplicate.isCompleted)
        assertEquals(RelayPublishOutcomeType.ACCEPTED, later.await().type)
        client.listener!!.onIncomingMessage(first, "", OkMessage.accepted(event.id))
        client.listener!!.onDisconnected(first)
        assertEquals(RelayPublishOutcomeType.ACCEPTED, waiting.await().type)
        assertEquals(waiting.await(), duplicate.await())
        assertEquals(listOf(event.id, other.id), client.sent.map { it.first })
    }

    @Test
    fun rejectionAndConnectionFailureAreTerminalForTheirOwnTargets() = runTest {
        val second = relay("wss://second.example")
        val peer = RecordingClient()
        val secondPublisher = QuartzEventPublisher(peer, second.url)
        val failed = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        val rejected = async(start = CoroutineStart.UNDISPATCHED) { secondPublisher.publish(event) }
        client.listener!!.onCannotConnect(first, "unreachable")
        client.listener!!.onDisconnected(first)
        peer.listener!!.onIncomingMessage(second, "", OkMessage(event.id, false, "  blocked:  writes disabled  "))

        assertEquals(RelayPublishOutcome(first.url.url, RelayPublishOutcomeType.TRANSPORT_FAILURE, "cannot connect: unreachable"), failed.await())
        assertEquals(RelayPublishOutcome(second.url.url, RelayPublishOutcomeType.REJECTED, "blocked: writes disabled"), rejected.await())
    }

    @Test
    fun sendFailuresAreScopedToTheEventAndRelay() = runTest {
        val other = Event("d".repeat(64), event.pubKey, 2L, 1, emptyArray(), "", event.sig)
        val failed = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        val exhausted = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(other) }
        client.listener!!.onSent(first, "", EventCmd(event), false)
        assertEquals(RelayPublishOutcomeType.TRANSPORT_FAILURE, failed.await().type)
        assertFalse(exhausted.isCompleted)
        client.listener!!.onEventGaveUp(first, other)
        assertEquals(RelayPublishOutcomeType.TRANSPORT_FAILURE, exhausted.await().type)
    }

    @Test
    fun newAttemptForSameEventWaitsForItsOwnReply() = runTest {
        val initial = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        client.listener!!.onIncomingMessage(first, "", OkMessage(event.id, false, "auth-required: sign in"))
        assertEquals(RelayPublishOutcomeType.AUTHENTICATION_REQUIRED, initial.await().type)

        val retry = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        delay(45_000)
        assertFalse(retry.isCompleted)
        client.listener!!.onIncomingMessage(first, "", OkMessage.accepted(event.id))
        assertEquals(RelayPublishOutcomeType.ACCEPTED, retry.await().type)
        assertEquals(List(2) { event.id to setOf(first.url) }, client.sent)
    }

    @Test
    fun callerCancellationAndClientShutdownReleaseSilentPublications() = runTest {
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        cancelled.cancelAndJoin()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { publisher.publish(event) }
        publisher.close()
        waiting.join()

        assertTrue(cancelled.isCancelled)
        assertTrue(waiting.isCancelled)
        assertNull(client.listener)
    }

    private class RecordingClient : INostrClient by EmptyNostrClient() {
        val sent = mutableListOf<Pair<String, Set<NormalizedRelayUrl>>>()
        var listener: RelayConnectionListener? = null

        override fun addConnectionListener(listener: RelayConnectionListener) { this.listener = listener }
        override fun removeConnectionListener(listener: RelayConnectionListener) {
            if (this.listener === listener) this.listener = null
        }

        override fun publish(event: Event, relayList: Set<NormalizedRelayUrl>) {
            sent += event.id to relayList
        }
    }

    private fun relay(url: String) = Proxy.newProxyInstance(
        IRelayClient::class.java.classLoader, arrayOf(IRelayClient::class.java),
    ) { _, method, _ ->
        check(method.name == "getUrl")
        NormalizedRelayUrl(url)
    } as IRelayClient
}
