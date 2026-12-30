package eu.decentnewsroom.bookshelf.data.reading

import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingOwnerTest {
    private val first = NostrSignerSession("alice", "signer.one")
    private val second = NostrSignerSession("bob", "signer.two")

    @Test fun guestAndSwitchingHaveDifferentVisibility() {
        val guest = ReadingOwner.Ready(null)
        val history = ReadingState(finished = listOf(FinishedBook("local", finishedAt = 1)))
        assertEquals(history, guest.visibleState(null, history))
        assertTrue(ReadingOwner.Switching.visibleState(null, history).finished.isEmpty())
        assertFalse(ReadingOwner.Ready(first).matches(first.copy(packageName = "another.signer")))
    }

    @Test fun replacementDuringReadingLoadSkipsObsoleteLabels() = runBlocking {
        val sessions = MutableStateFlow<NostrSignerSession?>(first)
        val resume = CompletableDeferred<Unit>()
        val states = mutableListOf<ReadingOwner>()
        val labels = mutableListOf<String?>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            readingOwners(
                sessions,
                switchReading = { if (it == first) resume.await() },
                switchLabels = { labels += it },
            ).collect { states += it }
        }
        try {
            sessions.value = second
            assertEquals(ReadingOwner.Switching, states.last())
            resume.complete(Unit)
            yield()
            assertEquals(listOf(second.pubkey), labels)
            assertEquals(ReadingOwner.Ready(second), states.last())
            assertFalse(ReadingOwner.Ready(first) in states)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun signOutWhileLoadingLabelsBecomesReadyOnlyAfterBothStoresSwitch() = runBlocking {
        val sessions = MutableStateFlow<NostrSignerSession?>(first)
        val resume = CompletableDeferred<Unit>()
        val states = mutableListOf<ReadingOwner>()
        val events = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            readingOwners(
                sessions,
                switchReading = { events += "reading ${it?.pubkey}" },
                switchLabels = {
                    events += "labels $it"
                    if (it == first.pubkey) resume.await()
                },
            ).collect { states += it }
        }
        try {
            sessions.value = null
            assertFalse(states.last().matches(null))
            resume.complete(Unit)
            yield()
            assertEquals(listOf("reading alice", "labels alice", "reading null", "labels null"), events)
            assertEquals(listOf(ReadingOwner.Ready(null)), states.filterIsInstance<ReadingOwner.Ready>())
        } finally {
            job.cancelAndJoin()
        }
    }
}
