package eu.decentnewsroom.bookshelf.ui.account

import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.data.bookshelf.LocalBookshelfStore
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState
import eu.decentnewsroom.bookshelf.data.nostr.DirectoryEventDraft
import eu.decentnewsroom.bookshelf.data.nostr.NostrAuthEventDraft
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfile
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfileSource
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.PendingNostrAuthSignRequest
import eu.decentnewsroom.bookshelf.data.nostr.PublishReport
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AccountViewModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val shelf by lazy { LocalBookshelfStore(folder.root) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val account = NostrSignerSession("a".repeat(64), "signer")
    private val session = MutableStateFlow<NostrSignerSession?>(account)
    private val auth = MutableStateFlow<PendingNostrAuthSignRequest?>(null)
    private val relayUrl = MutableStateFlow<String?>(null)
    private val configuredUrls = mutableListOf<String?>()
    private var remote: NostrEvent? = null
    private var signed: NostrEvent? = null
    private var published = 0
    private var delayPublication = false
    private lateinit var delayedPublish: Continuation<PublishReport>
    private var authFailed = 0
    private val book = BookSummary(
        id = "b".repeat(64), coordinate = "30040:${account.pubkey}:book", pubkey = account.pubkey,
        identifier = "book", title = "Book", summary = null, authors = emptyList(),
        coverImageUrl = null, sourceUrl = null, language = null, releaseDate = null, version = null,
        type = "book", topics = emptyList(), relay = null, createdAt = 1, chapterCount = 0,
        chapterRefs = emptyList(),
    )

    @Suppress("UNCHECKED_CAST")
    private val relay = Proxy.newProxyInstance(
        BookshelfRelaySync::class.java.classLoader,
        arrayOf(BookshelfRelaySync::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getState" -> MutableStateFlow(BookshelfSyncState.Ready(account.pubkey, 1))
            "getActiveSession" -> session
            "getPendingNostrAuthSignRequest" -> auth
            "setLocalRelayUrl" -> configuredUrls.add(args!![0] as String?)
            "fetchLatestDirectory" -> remote
            "buildDirectoryDraft" -> DirectoryEventDraft(
                args!![0] as String,
                args[2] as Long,
                BookshelfDirectoryRules.tagsForPublishing(args[1] as List<List<String>>),
            )
            "unsignedDirectoryJson" -> "unsigned"
            "decodeSignedDirectory" -> checkNotNull(signed)
            "publishDirectory" -> {
                published++
                if (delayPublication) {
                    delayedPublish = args!!.last() as Continuation<PublishReport>
                    COROUTINE_SUSPENDED
                } else PublishReport(acceptedRelays = 1, attemptedRelays = 1, eventId = "event")
            }
            "failPendingNostrAuthSignature" -> authFailed++
            "signOut" -> { session.value = null }
            else -> error("Unexpected relay call: ${method.name}")
        }
    } as BookshelfRelaySync

    private fun model(resolve: suspend () -> List<BookSummary> = { emptyList() }) = AccountViewModel(
        relaySync = relay,
        localRelayUrls = relayUrl,
        localBookshelf = shelf,
        nostrProfiles = object : NostrProfileSource {
            override suspend fun cachedProfile(pubkey: String): NostrProfile? = null
            override suspend fun refreshProfile(pubkey: String): NostrProfile? = null
        },
        resolveBooks = { resolve() },
        getBroadcast = { error("Unexpected broadcast") },
        cacheOpenedBook = {},
        scope = scope,
    )

    @After fun close() = scope.cancel()

    @Test fun changingSignerCancelsResolutionEvenIfOriginalAccountReturns() {
        val tags = BookshelfDirectoryRules.toggleBook(BookshelfDirectoryRules.emptyTags(), book)
        remote = NostrEvent(pubkey = account.pubkey, tags = tags, kind = BookKinds.DIRECTORY)
        lateinit var late: Continuation<List<BookSummary>>
        val model = model { suspendCoroutine { late = it } }
        assertTrue(model.uiState.value.isSyncingDirectory)
        session.value = account.copy(packageName = "another.signer")
        session.value = account
        model.syncToRelays()
        val replacement = checkNotNull(model.uiState.value.pendingDirectorySignRequest)
        late.resume(listOf(book))
        assertFalse(shelf.isSaved(book.coordinate))
        assertNull(model.uiState.value.error)
        assertFalse(model.uiState.value.isSyncingDirectory)
        assertEquals(replacement, model.uiState.value.pendingDirectorySignRequest)
    }

    @Test fun rejectedImportKeepsLocalBookAndCanRetryWithoutOpeningTwice() = runBlocking {
        val model = model()
        val opened = CompletableDeferred<BookSummary>()
        var openCount = 0
        model.saveAndOpenBook(book) {
            openCount++
            opened.complete(it)
        }
        assertEquals(book, withTimeout(5_000) { opened.await() })
        assertTrue(LocalBookshelfStore(folder.root).isSaved(book.coordinate))
        val first = withTimeout(5_000) {
            checkNotNull(model.uiState.first { it.pendingDirectorySignRequest != null }.pendingDirectorySignRequest)
        }
        model.failPendingDirectorySignature("declined", first.id)
        assertFalse(model.uiState.value.isPublishingDirectory)
        assertEquals("declined", model.uiState.value.error)
        assertEquals(0, published)
        model.syncToRelays()
        val retry = checkNotNull(model.uiState.value.pendingDirectorySignRequest)
        assertNotEquals(first.id, retry.id)
        assertEquals(first.tags, retry.tags)
        model.failPendingDirectorySignature("late", first.id)
        model.completeDirectorySignature(first.id, "late")
        assertEquals(retry, model.uiState.value.pendingDirectorySignRequest)
        signed = NostrEvent(pubkey = account.pubkey, tags = retry.tags, kind = retry.kind, createdAt = retry.createdAt)
        model.completeDirectorySignature(retry.id, "signed")
        model.completeDirectorySignature(retry.id, "signed twice")
        assertEquals(1, published)
        assertEquals(1, openCount)
        assertFalse(model.uiState.value.isPublishingDirectory)
        assertNull(model.uiState.value.pendingDirectorySignRequest)
        assertNull(model.uiState.value.error)
        model.signOut()
        assertTrue(shelf.isSaved(book.coordinate))
        assertNull(model.uiState.value.signerSession)
    }

    @Test fun latePublicationFailureCannotClearNewSignersDraft() {
        delayPublication = true
        val model = model()
        model.syncToRelays()
        val first = checkNotNull(model.uiState.value.pendingDirectorySignRequest)
        signed = NostrEvent(pubkey = account.pubkey, tags = first.tags, kind = first.kind, createdAt = first.createdAt)
        model.completeDirectorySignature(first.id, "signed")
        assertTrue(model.uiState.value.isPublishingDirectory)
        session.value = account.copy(packageName = "another.signer")
        model.syncToRelays()
        val replacement = checkNotNull(model.uiState.value.pendingDirectorySignRequest)
        delayedPublish.resumeWithException(IllegalStateException("obsolete"))
        assertEquals(replacement, model.uiState.value.pendingDirectorySignRequest)
        assertTrue(model.uiState.value.isPublishingDirectory)
        assertNull(model.uiState.value.error)
    }

    @Test fun failedLoginDoesNotRejectPendingDirectoryOrAuth() {
        val model = model()
        model.syncToRelays()
        val pending = checkNotNull(model.uiState.value.pendingDirectorySignRequest)
        auth.value = PendingNostrAuthSignRequest(
            "auth", account, NostrAuthEventDraft(account.pubkey, "wss://relay.example", "challenge", 1), "payload",
        )
        model.reportExternalSignerFailure("login cancelled")
        model.failPendingNostrAuthSignature("obsolete", "late")
        assertEquals(0, authFailed)
        assertEquals(pending, model.uiState.value.pendingDirectorySignRequest)
        assertEquals(auth.value, model.uiState.value.pendingNostrAuthSignRequest)
        model.failPendingNostrAuthSignature("auth", "declined")
        assertEquals(1, authFailed)
        session.value = account.copy(packageName = "new.signer")
        model.completeDirectorySignature(pending.id, "late")
        assertNull(model.uiState.value.pendingDirectorySignRequest)
        assertNull(model.uiState.value.pendingNostrAuthSignRequest)
        assertNull(model.uiState.value.error)
        assertEquals(0, published)
    }

    @Test fun applyingLocalRelayIsIndependentOfAccountChanges() {
        val model = model()
        relayUrl.value = "ws://localhost"
        session.value = null
        session.value = account
        assertEquals(listOf(null, "ws://localhost"), configuredUrls)
        assertEquals("ws://localhost", model.uiState.value.localRelayUrl)
    }

    @Test fun signedDirectoryWithWrongAuthorFailsWithoutPublishing() {
        val model = model()
        model.syncToRelays()
        val request = checkNotNull(model.uiState.value.pendingDirectorySignRequest)
        signed = NostrEvent(pubkey = "b".repeat(64), kind = request.kind, createdAt = request.createdAt, tags = request.tags)
        model.completeDirectorySignature(request.id, "signed")
        assertEquals(0, published)
        assertFalse(model.uiState.value.isPublishingDirectory)
        assertNull(model.uiState.value.pendingDirectorySignRequest)
        assertTrue(model.uiState.value.error.orEmpty().contains("different account"))
    }
}
