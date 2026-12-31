package eu.decentnewsroom.bookshelf.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.data.bookshelf.LocalBookshelfStore
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState
import eu.decentnewsroom.bookshelf.data.nostr.LocalRelaySettingsStore
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfile
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfileSource
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.PendingNostrAuthSignRequest
import eu.decentnewsroom.bookshelf.data.reader.ReaderContentCoordinator
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.NoticeMessage
import eu.decentnewsroom.bookshelf.ui.PendingDirectorySignRequest
import eu.decentnewsroom.bookshelf.ui.hasExpectedEditableDirectoryTags
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AccountUiState(
    val savedBooks: List<BookSummary> = emptyList(),
    val savedCoordinates: Set<String> = emptySet(),
    val error: String? = null,
    val syncState: BookshelfSyncState = BookshelfSyncState.NotConfigured,
    val signerSession: NostrSignerSession? = null,
    val nostrProfile: NostrProfile? = null,
    val syncMessage: NoticeMessage? = null,
    val isSyncingDirectory: Boolean = false,
    val isPublishingDirectory: Boolean = false,
    val pendingDirectorySignRequest: PendingDirectorySignRequest? = null,
    val pendingNostrAuthSignRequest: PendingNostrAuthSignRequest? = null,
    val localRelayUrl: String? = null,
    val isBroadcastingBook: Boolean = false,
)

/** Directory membership commits locally before a signer or relay can participate. */
internal class AccountViewModel(
    private val relaySync: BookshelfRelaySync,
    localRelayUrls: StateFlow<String?>,
    private val localBookshelf: LocalBookshelfStore,
    private val nostrProfiles: NostrProfileSource,
    private val resolveBooks: suspend (List<BookReference>) -> List<BookSummary>,
    private val getBroadcast: suspend (BookSummary) -> MercuryBookRepository.BookBroadcastResult,
    private val cacheOpenedBook: suspend (BookDetail) -> Unit,
    scope: CoroutineScope,
) : ViewModel(scope) {
    constructor(
        relaySync: BookshelfRelaySync,
        localRelaySettings: LocalRelaySettingsStore,
        localBookshelf: LocalBookshelfStore,
        nostrProfiles: NostrProfileSource,
        repository: MercuryBookRepository,
        readerContent: ReaderContentCoordinator,
    ) : this(
        relaySync, localRelaySettings.relayUrl, localBookshelf, nostrProfiles,
        repository::getMyBooksForReferences, repository::getBookBroadcastResult, readerContent::cacheOpenedBook,
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    private val _uiState = MutableStateFlow(AccountUiState(signerSession = relaySync.activeSession.value))
    val uiState: StateFlow<AccountUiState> = _uiState.asStateFlow()
    private var sessionChange: Job? = null
    private var sessionScope = newSessionScope()
    private var broadcastGeneration = 0L
    private var directoryGeneration = 0L

    // A replacement session cancels network work immediately. Local membership commits have
    // activity lifetime and only their follow-up actions belong to the initiating session.
    private fun newSessionScope() = CoroutineScope(
        viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]),
    )

    private fun CoroutineScope.owns(session: NostrSignerSession?): Boolean =
        isActive && relaySync.activeSession.value == session && _uiState.value.signerSession == session

    private fun adoptSession(session: NostrSignerSession?) {
        if (_uiState.value.signerSession == session) return
        sessionScope.cancel()
        sessionScope = newSessionScope()
        _uiState.update { state ->
            state.copy(
                signerSession = session,
                nostrProfile = null,
                error = null,
                syncMessage = null,
                pendingNostrAuthSignRequest = relaySync.pendingNostrAuthSignRequest.value?.takeIf { it.session == session },
                pendingDirectorySignRequest = null,
                isPublishingDirectory = false,
                isSyncingDirectory = false,
            )
        }
    }

    init {
        viewModelScope.launch {
            localBookshelf.savedBooks.collect { savedBooks ->
                _uiState.update { it.copy(savedBooks = savedBooks) }
            }
        }
        viewModelScope.launch {
            localBookshelf.directoryTags.collect { tags ->
                val coordinates =
                    BookshelfDirectoryRules
                        .extractBookReferences(tags)
                        .mapNotNull { it.coordinate }
                        .toSet()
                _uiState.update { it.copy(savedCoordinates = coordinates) }
            }
        }
        viewModelScope.launch {
            relaySync.state.collect { syncState ->
                _uiState.update { it.copy(syncState = syncState) }
            }
        }
        viewModelScope.launch {
            localRelayUrls.collect { relayUrl ->
                relaySync.setLocalRelayUrl(relayUrl)
                _uiState.update { it.copy(localRelayUrl = relayUrl) }
            }
        }
        viewModelScope.launch {
            relaySync.activeSession.collect { session ->
                adoptSession(session)
                if (session != null) sessionScope.launch { loadNostrProfile(session) }
            }
        }
        viewModelScope.launch {
            relaySync.pendingNostrAuthSignRequest.collect { request ->
                _uiState.update { state ->
                    state.copy(pendingNostrAuthSignRequest = request?.takeIf { it.session == state.signerSession })
                }
            }
        }
        relaySync.activeSession.value?.let { syncRemoteDirectory(it, announceEmpty = false) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun broadcastBookToLocalRelay(book: BookSummary) {
        val relayUrl = _uiState.value.localRelayUrl
        if (relayUrl == null) {
            _uiState.update { it.copy(error = "Configure a local relay in Settings first.") }
            return
        }
        val generation = ++broadcastGeneration
        viewModelScope.launch {
            _uiState.update { it.copy(isBroadcastingBook = true, error = null) }
            try {
                val result = getBroadcast(book)
                val events = result.events
                val accepted = withContext(Dispatchers.IO) {
                    // Hand off parents before descendants, without waiting for each OK.
                    val replies = events.map { event ->
                        async(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                relaySync.publishToRelay(event, relayUrl).acceptedRelays > 0
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                false
                            }
                        }
                    }
                    _uiState.update { it.copy(isBroadcastingBook = false) }
                    replies.awaitAll().count { it }
                }
                if (generation != broadcastGeneration) return@launch
                val suffix = if (result.complete) "." else "; publication incomplete (${result.diagnosticCount} unavailable or limited branches/events)."
                _uiState.update {
                    it.copy(
                        isBroadcastingBook = false,
                        syncMessage = NoticeMessage("Broadcast $accepted of ${events.size} queued events to the local relay$suffix"),
                    )
                }
            } catch (failure: CancellationException) {
                if (generation == broadcastGeneration) _uiState.update { it.copy(isBroadcastingBook = false) }
                throw failure
            } catch (failure: Exception) {
                if (generation != broadcastGeneration) return@launch
                _uiState.update {
                    it.copy(
                        isBroadcastingBook = false,
                        error = failure.message ?: "Could not broadcast this book to the local relay.",
                    )
                }
            }
        }
    }

    fun dismissSyncMessage(message: NoticeMessage) {
        _uiState.update { state ->
            if (state.syncMessage === message) {
                state.copy(syncMessage = null)
            } else {
                state
            }
        }
    }

    fun completeExternalSignerLogin(session: NostrSignerSession) {
        sessionChange?.cancel()
        sessionChange = viewModelScope.launch {
            try {
                relaySync.signIn(session)
                if (!isActive || relaySync.activeSession.value != session) return@launch
                adoptSession(session)
                syncRemoteDirectory(session, announceEmpty = true)
            } catch (cancelled: CancellationException) {
                if (isActive) reportExternalSignerFailure(cancelled.message ?: "Sign-in cancelled.")
                throw cancelled
            } catch (failure: Exception) {
                if (isActive) reportExternalSignerFailure(failure.message ?: "Could not sign in with the Android signer.")
            }
        }
    }

    /** A login failure is independent of queued NIP-42 and directory requests. */
    fun reportExternalSignerFailure(message: String) {
        _uiState.update { it.copy(error = message) }
    }

    private fun isPendingAuth(requestId: String?): Boolean {
        val pending = relaySync.pendingNostrAuthSignRequest.value ?: return false
        return pending.id == requestId && pending.session == relaySync.activeSession.value
    }

    fun completeNostrAuthSignature(requestId: String?, signedEventJson: String) {
        if (isPendingAuth(requestId)) relaySync.completeNostrAuthSignature(requestId, signedEventJson)
    }

    fun failPendingNostrAuthSignature(requestId: String?, message: String) {
        if (isPendingAuth(requestId)) relaySync.failPendingNostrAuthSignature(requestId, message)
    }

    /** Pulls the newest shared directory without replacing any local books. */
    fun syncFromRelays() {
        val session = _uiState.value.signerSession
        if (session == null) {
            _uiState.update { it.copy(error = "Log in with an Android signer first.") }
            return
        }

        syncRemoteDirectory(session, announceEmpty = true)
    }

    /**
     * Signs and publishes the complete current local directory. This remains
     * available after a rejected signer request or a relay failure so the user
     * can retry without changing their saved books.
     */
    fun syncToRelays() {
        val state = _uiState.value
        val session = state.signerSession
        if (session == null) {
            _uiState.update { it.copy(error = "Log in with an Android signer first.") }
            return
        }
        if (
            state.isSyncingDirectory ||
                state.isPublishingDirectory ||
                state.pendingDirectorySignRequest != null ||
                state.pendingNostrAuthSignRequest != null
        ) {
            _uiState.update { it.copy(error = "Finish the current sync request first.") }
            return
        }

        if (!sessionScope.owns(session)) return
        try {
            requestDirectorySignature(session, localBookshelf.directoryTags.value)
        } catch (failure: Exception) {
            _uiState.update { it.copy(error = failure.message ?: "Could not prepare the local bookshelf for sync.") }
        }
    }

    private fun requestDirectorySignature(
        session: NostrSignerSession,
        tags: List<List<String>>,
        changedBook: BookSummary? = null,
    ) {
        directoryGeneration++
        val draft = relaySync.buildDirectoryDraft(pubkey = session.pubkey, tags = tags)
        val request = PendingDirectorySignRequest(
            id = UUID.randomUUID().toString(),
            session = session,
            unsignedEventJson = relaySync.unsignedDirectoryJson(draft),
            createdAt = draft.createdAt,
            kind = draft.kind,
            content = draft.content,
            tags = draft.tags,
        )
        _uiState.update {
            it.copy(
                pendingDirectorySignRequest = request,
                isPublishingDirectory = true,
                error = null,
                syncMessage = NoticeMessage(
                    if (changedBook == null) "Review the local bookshelf sync in your signer."
                    else "Saved locally. Review sharing in your signer.",
                ),
            )
        }
    }

    fun signOut() {
        sessionChange?.cancel()
        sessionChange = viewModelScope.launch {
            try {
                relaySync.signOut()
                if (!isActive || relaySync.activeSession.value != null) return@launch
                adoptSession(null)
                _uiState.update { it.copy(syncMessage = NoticeMessage("Signed out. My Books remains saved on this device."), error = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isActive) _uiState.update { it.copy(error = failure.message ?: "Could not sign out.") }
            }
        }
    }

    fun toggleSaved(book: BookSummary, openDetail: BookDetail?) =
        changeSaved(book, openDetail, null)

    fun saveAndOpenBook(book: BookSummary, onSaved: (BookSummary) -> Unit) =
        changeSaved(book, null, onSaved)

    private fun changeSaved(book: BookSummary, openDetail: BookDetail?, onSaved: ((BookSummary) -> Unit)?) {
        val state = _uiState.value
        val session = state.signerSession
        val owner = sessionScope
        if (!owner.owns(session)) return
        if (onSaved != null && localBookshelf.isSaved(book.coordinate)) {
            onSaved(book)
            return
        }
        if (
            session != null &&
            (state.pendingDirectorySignRequest != null || state.pendingNostrAuthSignRequest != null || state.isPublishingDirectory)
        ) {
            _uiState.update { it.copy(error = "Finish the current signer request first.") }
            return
        }

        directoryGeneration++
        _uiState.update { it.copy(isPublishingDirectory = session != null, error = null, syncMessage = null) }
        viewModelScope.launch {
            val change = try {
                if (onSaved != null) localBookshelf.ensureSaved(book) else localBookshelf.toggle(book)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (owner.owns(session)) _uiState.update {
                    it.copy(isPublishingDirectory = false, error = failure.message ?: "Could not update My Books.")
                }
                return@launch
            }
            if (!owner.owns(session)) return@launch
            // The import succeeded regardless of whether sharing is enabled or the signer accepts.
            // Let navigation clear any old notices before reporting errors preparing this draft.
            onSaved?.invoke(book)
            if (change?.isSaved == true && openDetail != null && openDetail.summary.coordinate == book.coordinate) {
                cacheOpenedBook(openDetail)
            }
            if (!owner.owns(session)) return@launch
            when {
                change == null -> _uiState.update { it.copy(isPublishingDirectory = false) }
                session == null -> {
                    val message = if (change.isSaved) "Saved to My Books on this device."
                        else "Removed from My Books on this device."
                    _uiState.update { it.copy(syncMessage = NoticeMessage(message)) }
                }
                else -> try {
                    requestDirectorySignature(session, change.tags, book)
                } catch (failure: Exception) {
                    directoryPublishFailed(failure.message ?: "Could not prepare the local bookshelf for sync.")
                }
            }
        }
    }

    fun completeDirectorySignature(requestId: String?, signedEventJson: String) {
        val pending = _uiState.value.pendingDirectorySignRequest ?: return
        if (!sessionScope.owns(pending.session) || requestId != pending.id) return
        val generation = directoryGeneration
        _uiState.update { it.copy(pendingDirectorySignRequest = null) }
        sessionScope.launch {
            try {
                val event = relaySync.decodeSignedDirectory(signedEventJson)
                require(event.pubkey.equals(pending.session.pubkey, ignoreCase = true)) {
                    "Signer returned an event for a different account."
                }
                require(hasExpectedEditableDirectoryTags(event.tags, pending.tags)) {
                    "Signer changed the collection tags."
                }

                check(event.kind == pending.kind && event.content == pending.content && event.createdAt == pending.createdAt)
                // Local edits are durable already. A late relay reply must never reapply an old directory.
                _uiState.update { it.copy(isPublishingDirectory = false, syncMessage = NoticeMessage("Sharing bookshelf with relays.")) }
                val report = relaySync.publishDirectory(event)
                if (!owns(pending.session) || generation != directoryGeneration) return@launch
                val referenceCount = BookshelfDirectoryRules.extractBookReferences(event.tags).size
                val publishMessage =
                    if (report.acceptedRelays > 0) {
                        val failedRelayDetail = report.failureMessage()
                            .takeIf { report.acceptedRelays < report.attemptedRelays }
                            ?.let { " Failed relays: $it" }
                            .orEmpty()
                        "Shared $referenceCount bookshelf items with ${report.acceptedRelays}/${report.attemptedRelays} relays.$failedRelayDetail"
                    } else {
                        "Bookshelf saved locally, but no relay accepted it yet."
                    }

                _uiState.update {
                    it.copy(
                        pendingDirectorySignRequest = null,
                        isPublishingDirectory = false,
                        syncMessage = NoticeMessage(publishMessage),
                        error = if (report.acceptedRelays > 0) null else report.failureMessage(),
                    )
                }
            } catch (cancelled: CancellationException) {
                // A declined NIP-42 challenge cancels the request, while the session stays active.
                if (owns(pending.session) && generation == directoryGeneration) directoryPublishFailed(cancelled.message ?: "Sharing cancelled.")
                throw cancelled
            } catch (failure: Exception) {
                if (owns(pending.session) && generation == directoryGeneration) directoryPublishFailed(failure.message ?: "Could not share bookshelf update.")
            }
        }
    }

    fun failPendingDirectorySignature(message: String, requestId: String? = _uiState.value.pendingDirectorySignRequest?.id) {
        val pending = _uiState.value.pendingDirectorySignRequest ?: return
        if (requestId == pending.id && sessionScope.owns(pending.session)) directoryPublishFailed(message)
    }

    private fun directoryPublishFailed(message: String) {
        _uiState.update {
            it.copy(
                pendingDirectorySignRequest = null,
                isPublishingDirectory = false,
                error = message,
                syncMessage = NoticeMessage("Local bookshelf remains saved on this device."),
            )
        }
    }

    private suspend fun CoroutineScope.loadNostrProfile(session: NostrSignerSession) {
        suspend fun load(read: suspend (String) -> NostrProfile?) {
            val profile = try {
                read(session.pubkey)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null // Optional profile metadata must not interrupt sign-in.
            }
            if (profile != null && owns(session) && profile.pubkey.equals(session.pubkey, ignoreCase = true)) {
                _uiState.update { it.copy(nostrProfile = profile) }
            }
        }
        load(nostrProfiles::cachedProfile)
        if (owns(session)) load(nostrProfiles::refreshProfile)
    }

    private fun syncRemoteDirectory(session: NostrSignerSession, announceEmpty: Boolean) {
        val state = _uiState.value
        if (!sessionScope.owns(session) || state.isSyncingDirectory || state.isPublishingDirectory) return
        directoryGeneration++
        _uiState.update { it.copy(isSyncingDirectory = true, error = null, syncMessage = null) }
        sessionScope.launch {
            try {
                val event = relaySync.fetchLatestDirectory(session.pubkey)
                if (!owns(session)) return@launch
                if (event != null) {
                    require(event.pubkey.equals(session.pubkey, ignoreCase = true)) {
                        "Shared bookshelf belongs to another account."
                    }
                }
                val applied = event?.let { applyDirectoryTags(it.tags, session) }
                if (!owns(session)) return@launch
                _uiState.update {
                    it.copy(
                        isSyncingDirectory = false,
                        error = applied?.warning,
                        syncMessage = when {
                            applied != null -> "Merged ${applied.referenceCount} bookshelf items with this device."
                            announceEmpty -> "No shared bookshelf found. Local books are unchanged."
                            else -> null
                        }?.let(::NoticeMessage),
                    )
                }
            } catch (cancelled: CancellationException) {
                if (owns(session)) _uiState.update { it.copy(isSyncingDirectory = false, error = cancelled.message) }
                throw cancelled
            } catch (failure: Exception) {
                if (owns(session)) _uiState.update {
                    it.copy(isSyncingDirectory = false, error = failure.message ?: "Could not sync bookshelf.", syncMessage = null)
                }
            }
        }
    }

    private suspend fun applyDirectoryTags(
        tags: List<List<String>>,
        owner: NostrSignerSession,
    ): DirectoryApplyResult {
        val normalizedTags = BookshelfDirectoryRules.normalizeEditableTags(tags)
        val references = BookshelfDirectoryRules.extractBookReferences(normalizedTags)
        val resolvedBooks =
            runCatching {
                resolveBooks(references)
            }.onFailure { if (it is CancellationException) throw it }

        val books =
            resolvedBooks.getOrDefault(emptyList())
                .distinctBy(BookSummary::coordinate)

        currentCoroutineContext().ensureActive()
        check(relaySync.activeSession.value == owner) { "Account changed during directory sync." }
        localBookshelf.merge(normalizedTags, books)

        return DirectoryApplyResult(
            referenceCount =
                BookshelfDirectoryRules
                    .extractBookReferences(localBookshelf.directoryTags.value)
                    .size,
            warning = resolvedBooks.exceptionOrNull()?.message,
        )
    }
}

private data class DirectoryApplyResult(
    val referenceCount: Int,
    val warning: String?,
)
