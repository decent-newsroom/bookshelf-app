package eu.decentnewsroom.bookshelf.ui.shell

import eu.decentnewsroom.bookshelf.data.labels.LabelEventDraft
import eu.decentnewsroom.bookshelf.data.nostr.NostrAuthEventDraft
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.PendingNostrAuthSignRequest
import eu.decentnewsroom.bookshelf.ui.PendingDirectorySignRequest
import eu.decentnewsroom.bookshelf.ui.PendingLabelSignRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundSignerQueueTest {
    @Test
    fun simultaneousRequestsLaunchOneAtATimeInDeclaredPriority() {
        val auth = ForegroundSignerRequest(ForegroundSignerType.AUTH, "auth")
        val reading = ForegroundSignerRequest(ForegroundSignerType.READING, "reading")
        val requests = listOf(auth, reading)
        assertEquals(auth, nextForegroundSignerRequest(requests, emptySet(), null))
        assertNull(nextForegroundSignerRequest(requests, setOf(auth.key), auth.key))
        assertEquals(reading, nextForegroundSignerRequest(requests, setOf(auth.key), null))
    }

    @Test
    fun returnedRequestCannotLaunchAgainWhileAsyncStateCompletionIsPending() {
        val request = ForegroundSignerRequest(ForegroundSignerType.READING, "original")
        assertNull(nextForegroundSignerRequest(listOf(request), setOf(request.key), null))
        val replacement = request.copy(id = "replacement")
        assertEquals(replacement, nextForegroundSignerRequest(listOf(replacement), setOf(request.key), null))
    }

    @Test
    fun loginSharesTheSameExclusiveActivitySlot() {
        val login = ForegroundSignerRequest(ForegroundSignerType.LOGIN, "login")
        val review = ForegroundSignerRequest(ForegroundSignerType.RATING, "review")
        assertNull(nextForegroundSignerRequest(listOf(review), emptySet(), login.key))
    }

    @Test
    fun idsFromDifferentRequestTypesDoNotCollide() {
        val directory = ForegroundSignerRequest(ForegroundSignerType.DIRECTORY, "same-id")
        val reading = ForegroundSignerRequest(ForegroundSignerType.READING, "same-id")
        assertEquals(reading, nextForegroundSignerRequest(listOf(directory, reading), setOf(directory.key), null))
    }

    private val session = NostrSignerSession("a".repeat(64), "signer")
    private val directory = PendingDirectorySignRequest("directory", session, "payload", 1, 30045, "", emptyList())

    @Test
    fun onlyEligibleSignaturesAreOfferedAndAuthenticationComesFirst() {
        val auth = PendingNostrAuthSignRequest(
            "auth", session, NostrAuthEventDraft(session.pubkey, "wss://relay.example", "challenge", 1), "challenge",
        )
        val label = PendingLabelSignRequest("label", session, "new label", LabelEventDraft(session.pubkey, 1, 1985, emptyList()), 1)
        val state = SignerUiState(
            signerSession = session,
            pendingDirectorySignRequest = directory,
            pendingNostrAuthSignRequest = auth,
            pendingLabelSignRequest = label,
        )
        assertEquals(listOf("auth", "directory"), state.pendingSignatures().map { it.request.id })
        val eligible = state.copy(canPublishLabels = true).pendingSignatures()
        assertEquals(listOf("auth", "directory", "label"), eligible.map { it.request.id })
        assertEquals("new label", eligible.last().unsignedEventJson())
        assertEquals(emptyList<String>(), state.copy(signerSession = null).pendingSignatures().map { it.request.id })
    }

    @Test
    fun restoredKeyMustStillMatchTheCurrentRequestAndAccount() {
        val state = SignerUiState(signerSession = session, pendingDirectorySignRequest = directory)
        val request = state.pendingSignatures().single().request
        assertEquals(request, returnedSignerRequest(request.key, state.pendingSignatures()))
        val replaced = state.copy(pendingDirectorySignRequest = directory.copy(id = "new"))
        assertNull(returnedSignerRequest(request.key, replaced.pendingSignatures()))
        val switched = state.copy(signerSession = session.copy(packageName = "another.signer"))
        assertNull(returnedSignerRequest(request.key, switched.pendingSignatures()))
        assertNull(returnedSignerRequest(null, state.pendingSignatures()))
        assertEquals(ForegroundSignerType.LOGIN, returnedSignerRequest("LOGIN:login", emptyList())?.type)
    }
}
