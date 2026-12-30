package eu.decentnewsroom.bookshelf.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.AppGraph.reviewOutbox
import eu.decentnewsroom.bookshelf.data.rendering.isReaderTextBoundary
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloads
import eu.decentnewsroom.bookshelf.data.highlights.HighlightAnchors
import eu.decentnewsroom.bookshelf.data.highlights.HighlightEventDraft
import eu.decentnewsroom.bookshelf.data.highlights.HighlightEventFactory
import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutbox
import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.highlights.HighlightStore
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.data.connectivity.ValidatedInternetConnectivity
import eu.decentnewsroom.bookshelf.data.discovery.CuratedShelf
import eu.decentnewsroom.bookshelf.data.discovery.PREVIEW_SIZE
import eu.decentnewsroom.bookshelf.data.discovery.orderedBooks
import eu.decentnewsroom.bookshelf.data.discovery.NostrBookLinkParser
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationRepository
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationResult
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationStatus
import eu.decentnewsroom.bookshelf.data.mercury.SearchScope
import eu.decentnewsroom.bookshelf.ui.reader.ReaderOpenTarget
import eu.decentnewsroom.bookshelf.ui.reader.resolveChapterIndex
import eu.decentnewsroom.bookshelf.ui.reader.readerNeedsTrackedFallback
import eu.decentnewsroom.bookshelf.ui.reader.resolveTrackedReaderChapterIndex
import eu.decentnewsroom.bookshelf.ui.reader.ReaderObservation
import eu.decentnewsroom.bookshelf.ui.reader.ReaderTrackingGate
import eu.decentnewsroom.bookshelf.ui.reader.localReadingCycleTime
import eu.decentnewsroom.bookshelf.ui.search.parseSearchInput
import eu.decentnewsroom.bookshelf.ui.search.searchOutcomeMessage
import eu.decentnewsroom.bookshelf.ui.search.withAudiobookKeyword
import eu.decentnewsroom.bookshelf.ui.search.withPreferredAudiobooks
import eu.decentnewsroom.bookshelf.ui.ratings.ratingComposerForBook
import eu.decentnewsroom.bookshelf.data.discovery.CuratedShelfRepository
import eu.decentnewsroom.bookshelf.data.bookshelf.LocalBookshelfStore
import eu.decentnewsroom.bookshelf.data.mercury.MercuryApiException
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.mercury.BOOK_CHAPTER_BATCH_SIZE
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchQuery
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchResult
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchStatus
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfile
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfileSource
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.LocalRelaySettingsStore
import eu.decentnewsroom.bookshelf.data.nostr.RatingEventDraft
import eu.decentnewsroom.bookshelf.data.nostr.PendingNostrAuthSignRequest
import eu.decentnewsroom.bookshelf.data.onboarding.OnboardingTip
import eu.decentnewsroom.bookshelf.data.onboarding.OnboardingTipStore
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.reader.ReaderContentCoordinator
import eu.decentnewsroom.bookshelf.data.reader.hasOlderChaptersThan
import eu.decentnewsroom.bookshelf.data.reader.hasReaderPublicationChanges
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookUnavailableException
import eu.decentnewsroom.bookshelf.data.reader.ParagraphAlignment
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.data.reader.ReaderTheme
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.data.ratings.BookRating
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingAggregator
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingEventParser
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingsRepository
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxEntry
import eu.decentnewsroom.bookshelf.data.ratings.ReviewDeliveryState
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.playback.AudiobookPlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.collections.emptyList
import kotlin.collections.sortedWith
import kotlin.math.roundToInt
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.data.reading.ReadingStateRepository
import eu.decentnewsroom.bookshelf.data.reading.ReadingSignRequest

class BookshelfViewModel(
    private val repository: MercuryBookRepository = AppGraph.mercuryBooks,
    private val readerContent: ReaderContentCoordinator = AppGraph.readerContent,
    private val localBookshelf: LocalBookshelfStore = AppGraph.localBookshelf,
    private val readerSettings: ReaderSettingsStore = AppGraph.readerSettings,
    private val onboardingTips: OnboardingTipStore = AppGraph.onboardingTips,
    private val localRelaySettings: LocalRelaySettingsStore = AppGraph.localRelaySettings,
    private val relaySync: BookshelfRelaySync = AppGraph.relaySync,
    private val nostrProfiles: NostrProfileSource = AppGraph.nostrProfiles,
    private val discoverySettingsStore: eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettingsStore = AppGraph.discoverySettings,
    private val curatedShelfRepository: CuratedShelfRepository = AppGraph.curatedShelves,
    private val communityShelfRepository: eu.decentnewsroom.bookshelf.data.discovery.CommunityShelfRepository = AppGraph.communityShelves,
    private val recommendations: BookRecommendationRepository = AppGraph.bookRecommendations,
    private val bookRatings: BookRatingsRepository = AppGraph.bookRatings,
    private val reviewOutboxDispatcher: ReviewOutboxDispatcher = AppGraph.reviewOutboxDispatcher,
    private val connectivity: ValidatedInternetConnectivity = AppGraph.connectivity,
    private val highlightStore: HighlightStore = AppGraph.highlights,
    private val highlightOutbox: HighlightOutbox = AppGraph.highlightOutbox,
    private val highlightDispatcher: HighlightOutboxDispatcher = AppGraph.highlightDispatcher,
    private val readingState: ReadingStateRepository = AppGraph.readingState,
    private val audiobookDownloads: AudiobookDownloads = AppGraph.audiobookDownloads,
    val audiobookPlayback: AudiobookPlayback = AppGraph.audiobookPlayback,
) : ViewModel() {
    val audiobookDownloadState = audiobookDownloads.state

    private val _uiState = MutableStateFlow(
        BookshelfUiState(
            readerPreferences = readerSettings.readerPreferences.value,
            discoverySettings = discoverySettingsStore.settings.value,
            seenOnboardingTips = onboardingTips.seenTips.value,
            isOnline = connectivity.isOnline,
        ),
    )
    val uiState: StateFlow<BookshelfUiState> = _uiState.asStateFlow()
    private var communityJob: Job? = null
    private var communityLoadingOnline = false
    private var communityGeneration = 0L
    private var communityDetailJob: Job? = null
    private var restoringOfflineShelf = false
    private var communityDetailGeneration = 0L
    private var searchJob: Job? = null
    private var searchGeneration = 0L
    private var recommendationJob: Job? = null
    private var recommendationGeneration = 0L
    private var bookOpenJob: Job? = null
    private var bookBackgroundRefreshJob: Job? = null
    private var bookBackgroundLoadJob: Job? = null
    private var bookLinkJob: Job? = null
    private var bookLinkGeneration = 0L
    private var initialBookLinkHandled = false
    private var bookDetailsJob: Job? = null
    private var ratingsJob: Job? = null
    private var ratingComposerJob: Job? = null
    private var latestSavedReviewId: String? = null
    private val readerTrackingGate = ReaderTrackingGate()
    private val readerTrackingActions = Mutex()
    private var labelPreparationJob: Job? = null
    private var labelDeliveryJob: Job? = null
    private var labelForeground = false
    private var labelImportJob: Job? = null
    private var labelImporting = false
    private var labelImportGeneration = 0L
    private var labelRecoveryOwner: String? = null

    fun refreshPersonalLabels() {
        val session = _uiState.value.signerSession ?: return
        val owner = session.pubkey.lowercase()
        val labels = AppGraph.personalLabels.state.value
        if (labels.owner != owner || labels.error != null || labelImportJob?.isActive == true) return
        val startedRevision = labels.revision
        val generation = ++labelImportGeneration
        labelImporting = true
        labelDeliveryJob?.cancel()
        labelDeliveryJob = null
        labelPreparationJob?.cancel()
        labelPreparationJob = null
        _uiState.update { it.copy(pendingLabelSignRequest = null) }
        labelImportJob = viewModelScope.launch {
            try {
                val stored = AppGraph.labelOutbox.entries().filter { it.event.pubkey == owner }
                val cached = stored.filter { it.imported }.map { it.event }
                if (cached.isNotEmpty() || AppGraph.personalLabels.state.value.importPending) {
                    AppGraph.personalLabels.mergeRemoteEvents(owner, cached, startedRevision, stored.filterNot { it.imported }.map { it.event })
                }
                if (!connectivity.isOnline || _uiState.value.signerSession != session || AppGraph.personalLabels.state.value.owner != owner) return@launch
                val history = AppGraph.personalLabelRelayClient.fetchPersonalLabelHistory(owner)
                if (!connectivity.isOnline || _uiState.value.signerSession != session || AppGraph.personalLabels.state.value.owner != owner) return@launch
                readingState.importReadEvents(owner, history.events.map { it.event }.distinctBy { it.id })
                if (!connectivity.isOnline || _uiState.value.signerSession != session || AppGraph.personalLabels.state.value.owner != owner) return@launch
                val supported = history.events.filter { item ->
                    val event = item.event
                    if (event.kind == 1985) eu.decentnewsroom.bookshelf.data.labels.importedLabelAssignment(event) != null
                    else event.kind == 5 && event.tags.any { tag -> tag.firstOrNull() == "e" && tag.getOrNull(1)?.matches(Regex("^[a-f0-9]{64}$")) == true }
                }
                val grouped = supported.groupBy { it.event.id }.values.map { group ->
                    group.first().event to group.map { it.relayUrl }.toSet()
                }
                val localEvents = AppGraph.labelOutbox.entries().filterNot { it.imported }.map { it.event }
                AppGraph.personalLabels.beginRemoteImport(owner)
                AppGraph.labelOutbox.recordImported(owner, grouped)
                if (_uiState.value.signerSession != session || AppGraph.personalLabels.state.value.owner != owner) return@launch
                AppGraph.personalLabels.mergeRemoteEvents(owner, grouped.map { it.first }, startedRevision, localEvents)
                if (history.failedRelays.isNotEmpty()) _uiState.update { it.copy(syncMessage = "Some relays could not refresh personal labels; saved labels were kept.") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _uiState.update { it.copy(syncMessage = "Could not refresh personal labels. Saved labels were kept.") } }
            finally {
                if (generation == labelImportGeneration) {
                    labelImporting = false
                    labelRecoveryOwner = owner
                }
                if (generation == labelImportGeneration && _uiState.value.signerSession == session) {
                    retryLabelDelivery()
                    requestLabelPublication()
                }
            }
        }
    }

    private fun retryLabelDelivery(force: Boolean = false) {
        val session = _uiState.value.signerSession ?: return
        if (!canPublishLabels(session) || labelDeliveryJob?.isActive == true) return
        labelDeliveryJob = viewModelScope.launch {
            try { AppGraph.labelDispatcher.syncPending(session.pubkey.lowercase(), force) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Durable entries remain queued for retry. */ }
        }
    }

    private fun canPublishLabels(session: NostrSignerSession): Boolean =
        !labelImporting && labelRecoveryOwner == session.pubkey.lowercase() && !AppGraph.personalLabels.state.value.importPending && _uiState.value.signerSession == session && readingState.activeAccountPubkey == session.pubkey &&
            readingState.state.value.preferences.publishLabels &&
            AppGraph.personalLabels.state.value.owner == session.pubkey.lowercase()

    fun onPersonalLabelsChanged() {
        labelDeliveryJob?.cancel()
        labelDeliveryJob = null
        retryLabelDelivery(force = true)
        requestLabelPublication()
    }

    fun requestLabelPublication() {
        if (!labelForeground) return
        if (labelPreparationJob?.isActive == true || _uiState.value.pendingLabelSignRequest != null) return
        val session = _uiState.value.signerSession ?: return
        if (!canPublishLabels(session)) return
        labelPreparationJob = viewModelScope.launch {
            try {
                val coordinator = eu.decentnewsroom.bookshelf.data.labels.LabelPublicationCoordinator(AppGraph.labelOutbox)
                var draft: eu.decentnewsroom.bookshelf.data.labels.LabelEventDraft? = null
                var draftRevision = 0L
                while (draft == null) {
                    val labels = AppGraph.personalLabels.state.value
                    if (labels.error != null || !canPublishLabels(session)) return@launch
                    try {
                        draft = coordinator.nextDraft(session.pubkey, true, labels.labelsByBook, removedRemoteIds = labels.removedRemoteIds) ?: return@launch
                        draftRevision = labels.revision
                    } catch (wait: eu.decentnewsroom.bookshelf.data.labels.LabelPublicationWaitException) {
                        delay((wait.retryAtSeconds * 1_000L - System.currentTimeMillis()).coerceAtLeast(1L))
                    }
                }
                if (!labelForeground || !canPublishLabels(session)) return@launch
                val readyDraft = requireNotNull(draft)
                _uiState.update { it.copy(pendingLabelSignRequest = PendingLabelSignRequest(
                    UUID.randomUUID().toString(), session,
                    eu.decentnewsroom.bookshelf.data.labels.LabelEventFactory.unsignedJson(readyDraft), readyDraft, draftRevision,
                )) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { _uiState.update { it.copy(error = failure.message ?: "Could not prepare label publication.") } }
        }
    }

    fun completeLabelSignature(requestId: String?, signedEventJson: String) {
        val request = _uiState.value.pendingLabelSignRequest ?: return
        if (request.id != requestId) return
        _uiState.update { it.copy(pendingLabelSignRequest = null) }
        viewModelScope.launch {
            try {
                if (!canPublishLabels(request.session)) return@launch
                val event = eu.decentnewsroom.bookshelf.data.labels.LabelEventFactory.decodeSigned(signedEventJson, request.draft)
                if (!canPublishLabels(request.session)) return@launch
                val latestLabels = AppGraph.personalLabels.state.value
                val latest = eu.decentnewsroom.bookshelf.data.labels.LabelPublicationCoordinator(AppGraph.labelOutbox)
                    .nextDraft(request.session.pubkey, true, latestLabels.labelsByBook, request.draft.createdAt, latestLabels.removedRemoteIds)
                if (!canPublishLabels(request.session)) return@launch
                if (latest == null || latest.kind != request.draft.kind || latest.tags != request.draft.tags) {
                    requestLabelPublication()
                    return@launch
                }
                AppGraph.labelOutbox.enqueue(event)
                AppGraph.personalLabels.markPublished(event, request.session.pubkey.lowercase(), request.labelRevision)
                retryLabelDelivery(force = true)
                requestLabelPublication()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { _uiState.update { it.copy(error = failure.message ?: "Could not queue label publication.") } }
        }
    }

    fun failPendingLabelSignature(requestId: String?, message: String) {
        if (_uiState.value.pendingLabelSignRequest?.id != requestId) return
        _uiState.update { it.copy(pendingLabelSignRequest = null, error = message) }
    }

    init {
        viewModelScope.launch {
            AppGraph.labelOutbox.changes.collect { requestLabelPublication() }
        }
        viewModelScope.launch {
            var previous = discoverySettingsStore.settings.value
            discoverySettingsStore.settings.collect { settings ->
                _uiState.update { it.copy(discoverySettings = settings) }
                if (!settings.loadCommunityShelves) {
                    communityGeneration++
                    communityJob?.cancel()
                    communityJob = null
                    closeCommunityShelf()
                    _uiState.update { it.copy(communityShelves = emptyList(), isLoadingCommunityShelves = false, communityShelfMessage = null) }
                } else if (!previous.loadCommunityShelves || previous.followRelayHints != settings.followRelayHints) {
                    communityGeneration++
                    communityJob?.cancel()
                    communityJob = null
                    communityDetailGeneration++
                    communityDetailJob?.cancel()
                    communityDetailJob = null
                    _uiState.update { it.copy(isLoadingCommunityShelves = false, communityDetailLoading = false) }
                    refreshCommunityShelves()
                    retryCommunityShelf()
                }
                if (settings.showDefaultShelves && !previous.showDefaultShelves) refreshCuratedShelves()
                previous = settings
            }
        }
        viewModelScope.launch {
            while (isActive) {
                retryLabelDelivery()
                delay(30_000)
            }
        }
        viewModelScope.launch {
            readingState.state.collect { reading ->
                _uiState.update { it.copy(readingState = reading, readingStateAccountPubkey = readingState.activeAccountPubkey) }
                if (!reading.preferences.publishLabels) {
                    labelDeliveryJob?.cancel()
                    labelPreparationJob?.cancel()
                    _uiState.update { it.copy(pendingLabelSignRequest = null) }
                } else retryLabelDelivery()
            }
        }
        viewModelScope.launch {
            readingState.signRequest.collect { request -> _uiState.update { it.copy(pendingReadingSignRequest = request) } }
        }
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
            readerSettings.readerPreferences.collect { preferences ->
                _uiState.update { it.copy(readerPreferences = preferences) }
            }
        }
        viewModelScope.launch {
            readerSettings.progress.collect { progress ->
                _uiState.update { it.copy(readingProgress = progress) }
            }
        }
        viewModelScope.launch {
            readerSettings.audiobookOpenedAt.collect { opened ->
                _uiState.update { it.copy(audiobookOpenedAt = opened) }
            }
        }
        viewModelScope.launch {
            onboardingTips.seenTips.collect { seenTips ->
                _uiState.update { it.copy(seenOnboardingTips = seenTips) }
            }
        }
        viewModelScope.launch {
            relaySync.state.collect { syncState ->
                _uiState.update { it.copy(syncState = syncState) }
            }
        }
        viewModelScope.launch {
            localRelaySettings.relayUrl.collect { relayUrl ->
                relaySync.setLocalRelayUrl(relayUrl)
                _uiState.update { it.copy(localRelayUrl = relayUrl) }
            }
        }
        viewModelScope.launch {
            relaySync.activeSession.collect { session ->
                if (_uiState.value.signerSession != session) {
                    labelImportGeneration++
                    labelImportJob?.cancel()
                    labelImportJob = null
                    labelImporting = false
                    labelRecoveryOwner = null
                    labelDeliveryJob?.cancel()
                    labelPreparationJob?.cancel()
                    labelPreparationJob = null
                }
                if (_uiState.value.signerSession != session) readerTrackingGate.invalidatePendingAdvances()
                if (_uiState.value.signerSession != session && _uiState.value.inlineRatingComposer) {
                    dismissRatingComposer()
                }
                if (_uiState.value.signerSession != session) ratingComposerJob?.cancel()
                _uiState.update {
                    it.copy(
                        signerSession = session,
                        pendingHighlightSignRequest = it.pendingHighlightSignRequest?.takeIf { request -> request.session == session },
                        pendingRatingSignRequest = it.pendingRatingSignRequest?.takeIf { request -> request.session == session },
                        pendingLabelSignRequest = it.pendingLabelSignRequest?.takeIf { request -> request.session == session },
                        ratingComposer = it.ratingComposer?.let { composer ->
                            when {
                                composer.isLoadingReview && it.signerSession != session -> null
                                composer.editingEventId != null && it.signerSession != session -> null
                                composer.isPublishing && it.signerSession != session ->
                                    composer.copy(isPublishing = false, requiresSignIn = session == null, error = "Account changed. Publish again with the selected account.")
                                else -> composer.copy(requiresSignIn = session == null)
                            }
                        },
                        highlightComposer = it.highlightComposer?.let { composer ->
                            if (it.pendingHighlightSignRequest != null && it.pendingHighlightSignRequest.session != session)
                                composer.copy(isPublishing = false, requiresSignIn = session == null, error = "Account changed. Publish again with the selected account.")
                            else composer.copy(requiresSignIn = session == null)
                        },
                        nostrProfile = it.nostrProfile?.takeIf { profile ->
                            session != null && profile.pubkey.equals(session.pubkey, ignoreCase = true)
                        },
                    )
                }
                if (session != null) {
                    loadNostrProfile(session.pubkey)
                }
            }
        }
        viewModelScope.launch {
            relaySync.pendingNostrAuthSignRequest.collect { request ->
                _uiState.update { it.copy(pendingNostrAuthSignRequest = request) }
            }
        }
        viewModelScope.launch {
            connectivity.online.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
                if (!online) {
                    labelImportGeneration++
                    labelImportJob?.cancel()
                    labelImportJob = null
                    labelImporting = false
                    labelRecoveryOwner = null
                    communityDetailGeneration++
                    communityDetailJob?.cancel()
                    communityDetailJob = null
                    _uiState.update { it.copy(communityDetailLoading = false) }
                    communityGeneration++
                    communityJob?.cancel()
                    communityJob = null
                    _uiState.update { it.copy(isLoadingCommunityShelves = false) }
                    if (bookLinkJob != null) {
                        cancelBookLinkResolution()
                        _uiState.update {
                            it.copy(isLoadingBook = false, loadingBook = null,
                                syncMessage = "Offline. Connect to the internet and open the book link again.")
                        }
                    }
                    cancelSearchWork()
                    cancelRecommendationWork()
                    _uiState.update { state ->
                        state.copy(
                            isSearching = false,
                            searchMessage = if (state.isSearchOpen) "Offline. Search needs internet; available results are from this session." else state.searchMessage,
                            recommendationPage = state.recommendationPage?.copy(
                                isLoading = false,
                                result = state.recommendationPage.result.copy(status = BookRecommendationStatus.OFFLINE),
                            ),
                        )
                    }
                }
                if (online || _uiState.value.communityShelves.isEmpty()) refreshCommunityShelves()
                if (online) retryCommunityShelf()
                // Reload from disk after cancellation, or refresh stale/offline results on reconnect.
                _uiState.value.bookDetails?.book?.let(::showRecommendations)
            }
        }
        // Discovery cancellation must not wait behind a potentially slow outbox sync.
        viewModelScope.launch {
            connectivity.online.collect { online ->
                if (online) runCatching { reviewOutboxDispatcher.syncPending() }
                retryPendingHighlights()
                retryLabelDelivery(force = true)
            }
        }
        relaySync.activeSession.value?.let { session ->
            viewModelScope.launch {
                syncRemoteDirectory(session.pubkey, announceEmpty = false)
            }
        }
        refreshCuratedShelves()
        viewModelScope.launch { highlightOutbox.changes.collect { refreshHighlights() } }
        viewModelScope.launch {
            reviewOutbox.changes.collect {
                val eventId = latestSavedReviewId ?: return@collect
                val entry = try {
                    reviewOutbox.entry(eventId) ?: return@collect
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    return@collect
                }
                if (entry.completedByUserAtMillis != null && latestSavedReviewId == eventId) {
                    _uiState.update { it.copy(latestReviewDelivery = entry.deliveryLabel(), syncMessage = null) }
                }
            }
        }
        viewModelScope.launch {
            refreshHighlights()
            while (isActive) {
                deliverPendingHighlights(force = false)
                delay(30_000)
            }
        }
    }

    fun selectTab(tab: BookshelfTab) {
        closeCommunityShelf()
        cancelBookLinkResolution()
        dismissRatingComposer()
        cancelSearchWork()
        bookOpenJob?.cancel()
        bookBackgroundRefreshJob?.cancel()
        bookBackgroundLoadJob?.cancel()
        dismissRecommendations()
        dismissBookDetails()
        dismissBookActions()
        _uiState.update {
            it.copy(tab = tab, selectedBook = null, readerInitialChapterIndex = null, isLoadingBook = false, loadingBook = null, error = null, isSearchOpen = false, isSearching = false)
        }
    }

    fun openSearch() {
        cancelBookLinkResolution()
        bookOpenJob?.cancel()
        bookBackgroundRefreshJob?.cancel()
        bookBackgroundLoadJob?.cancel()
        _uiState.update { it.copy(isSearchOpen = true, tab = BookshelfTab.Home,
            selectedBook = null, isLoadingBook = false, loadingBook = null) }
    }

    fun closeSearch() {
        cancelSearchWork()
        _uiState.update { it.copy(isSearchOpen = false, isSearching = false) }
    }

    fun returnHome() {
        closeCommunityShelf()
        cancelBookLinkResolution()
        dismissRatingComposer()
        cancelSearchWork()
        dismissRecommendations()
        dismissBookDetails()
        dismissBookActions()
        bookOpenJob?.cancel()
        bookBackgroundRefreshJob?.cancel()
        bookBackgroundLoadJob?.cancel()
        _uiState.update {
            it.copy(
                tab = BookshelfTab.Home,
                selectedBook = null,
                readerInitialChapterIndex = null,
                isLoadingBook = false, loadingBook = null,
                isSearchOpen = false,
                isSearching = false,
                ratingsPage = null,
                ratingComposer = null,
                highlightComposer = it.highlightComposer?.takeIf { composer -> composer.isPublishing },
                error = null,
            )
        }
    }

    fun openCommunityShelf(shelf: eu.decentnewsroom.bookshelf.data.discovery.CommunityShelf) {
        communityDetailGeneration++
        communityDetailJob?.cancel()
        communityDetailJob = null
        _uiState.update { it.copy(openCommunityShelf = shelf, communityDetailBooks = shelf.books, communityDetailLoading = false, communityHintMessage = null) }
        retryCommunityShelf()
    }

    fun closeCommunityShelf() {
        communityDetailGeneration++
        communityDetailJob?.cancel()
        communityDetailJob = null
        _uiState.update { it.copy(openCommunityShelf = null, communityDetailBooks = emptyList(), communityDetailLoading = false, communityHintMessage = null) }
    }

    fun retryCommunityShelf() {
        val shelf = _uiState.value.openCommunityShelf ?: return
        if (!discoverySettingsStore.settings.value.loadCommunityShelves) return
        val online = connectivity.isOnline
        if (communityDetailJob?.isActive == true) {
            if (!online || !restoringOfflineShelf) return
            communityDetailJob?.cancel()
        }
        restoringOfflineShelf = !online
        val generation = ++communityDetailGeneration
        communityDetailJob = viewModelScope.launch {
            _uiState.update { it.copy(communityDetailLoading = online) }
            try {
                val withKnownBooks = shelf.copy(books = _uiState.value.communityDetailBooks)
                communityShelfRepository.browse(withKnownBooks, online) { updated ->
                    val preview = updated.copy(books = updated.orderedBooks(updated.books, PREVIEW_SIZE))
                    withContext(Dispatchers.Main.immediate) {
                        _uiState.update { state ->
                            val open = state.openCommunityShelf
                            if (communityDetailGeneration != generation || open?.id != shelf.id) state
                            else state.copy(
                                openCommunityShelf = preview.copy(authorName = open.authorName),
                                communityDetailBooks = updated.books,
                                communityShelves = state.communityShelves.mapNotNull { item ->
                                    when {
                                        item.id != shelf.id -> item
                                        preview.references.isEmpty() -> null
                                        preview.books.isEmpty() -> item
                                        else -> preview.copy(authorName = item.authorName)
                                    }
                                },
                            )
                        }
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                // Leave unresolved entries visible for retry.
            } finally {
                _uiState.update { if (communityDetailGeneration == generation && it.openCommunityShelf?.id == shelf.id) it.copy(communityDetailLoading = false) else it }
            }
        }
    }

    fun loadCommunityBookFromHint(reference: BookReference) {
        val shelf = _uiState.value.openCommunityShelf ?: return
        if (reference !in shelf.references || !discoverySettingsStore.settings.value.followRelayHints ||
            !discoverySettingsStore.settings.value.loadCommunityShelves || !connectivity.isOnline || communityDetailJob?.isActive == true) return
        val generation = ++communityDetailGeneration
        communityDetailJob = viewModelScope.launch {
            _uiState.update { it.copy(communityDetailLoading = true, communityHintMessage = null) }
            try {
                val book = communityShelfRepository.loadFromHint(reference)
                _uiState.update { state ->
                    if (communityDetailGeneration != generation || state.openCommunityShelf?.id != shelf.id) state
                    else if (book == null) state.copy(communityHintMessage = "The book could not be loaded from the suggested relay.")
                    else state.copy(communityDetailBooks = (state.communityDetailBooks + book).distinctBy { it.coordinate })
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                _uiState.update { state -> if (communityDetailGeneration == generation && state.openCommunityShelf?.id == shelf.id) state.copy(communityHintMessage = "The book could not be loaded from the suggested relay.") else state }
            } finally {
                _uiState.update { state -> if (communityDetailGeneration == generation && state.openCommunityShelf?.id == shelf.id) state.copy(communityDetailLoading = false) else state }
            }
        }
    }

    fun retryShelves() {
        refreshCuratedShelves()
        refreshCommunityShelves()
    }

    private fun cancelSearchWork() {
        searchGeneration++
        searchJob?.cancel()
    }

    fun updateQuery(query: String) {
        cancelSearchWork()
        _uiState.update { it.copy(query = query, isSearching = false, searchMessage = null) }
    }

    fun setSearchBookContents(searchContents: Boolean) {
        // This is a draft option: only the next explicit submission changes the search.
        _uiState.update { it.copy(searchBookContents = searchContents) }
    }

    fun setPreferAudiobooks(preferAudiobooks: Boolean) {
        _uiState.update { it.copy(preferAudiobooks = preferAudiobooks) }
    }

    fun submitSearch() {
        cancelSearchWork()
        val generation = searchGeneration
        val searchState = _uiState.value
        val parsedQuery = parseSearchInput(searchState.query, searchState.searchBookContents)
        val preferAudiobooks = searchState.preferAudiobooks
        val query = if (preferAudiobooks) parsedQuery.withAudiobookKeyword() else parsedQuery
        val validation = query.validationMessage()
            ?: if (query.eventId == null && query.coordinate == null && query.language == null && query.normalizedText.length < 2)
                "Enter at least two characters to search." else null
        if (validation != null) {
            _uiState.update { it.copy(isSearching = false, searchMessage = validation, searchResults = emptyList(), error = null) }
            return
        }
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, searchMessage = null, error = null) }
            try {
                if (!connectivity.isOnline) {
                    val cached = repository.cachedSearchOutcome(query)
                    currentCoroutineContext().ensureActive()
                    if (generation == searchGeneration) _uiState.update {
                        it.copy(
                            isSearching = false,
                            searchResults = cached?.results.orEmpty().withPreferredAudiobooks(preferAudiobooks),
                            searchMessage = "Offline. Search needs internet; available results are from this session.",
                        )
                    }
                    return@launch
                }
                val outcome = repository.searchOutcome(query)
                currentCoroutineContext().ensureActive()
                if (generation == searchGeneration) _uiState.update {
                    it.copy(
                        isSearching = false,
                        searchResults = outcome.results.withPreferredAudiobooks(preferAudiobooks),
                        searchMessage = searchOutcomeMessage(outcome),
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                if (generation == searchGeneration) _uiState.update {
                    it.copy(isSearching = false, searchMessage = "Search is unavailable. Try again.")
                }
            }
        }
    }

    fun openMatchingChapter(result: BookSearchResult) {
        openBook(result.book, result.matchedChapterCoordinate?.let(::ReaderOpenTarget))
    }

    fun openBook(book: BookSummary) = openBook(book, null)

    /** The retained ViewModel consumes the launch URI once; process recreation resolves it afresh. */
    fun openInitialBookLink(uri: String?) {
        if (initialBookLinkHandled) return
        openBookLink(uri)
    }

    fun openBookLink(uri: String?) {
        initialBookLinkHandled = true
        val parsed = NostrBookLinkParser.parse(uri)
        val known = (parsed as? NostrBookLinkParser.Result.Accepted)?.let { link ->
            val state = _uiState.value
            (localBookshelf.savedBooks.value + state.curatedShelves.flatMap { it.books } +
                state.searchResults.map { it.book } +
                readingState.state.value.tracked.mapNotNull { it.book } +
                readingState.state.value.finished.mapNotNull { it.book } +
                state.recommendationPage?.result?.books.orEmpty() +
                listOfNotNull(state.selectedBook?.summary, state.bookDetails?.book, state.loadingBook,
                    audiobookPlayback.state.value.activeBook?.summary))
                .filter { it.coordinate == link.target.coordinate }
                .sortedWith(compareByDescending<BookSummary> { it.createdAt }.thenBy { it.id })
                .firstOrNull()
        }
        returnHome()
        when (parsed) {
            NostrBookLinkParser.Result.Invalid -> {
                _uiState.update { it.copy(syncMessage = "This book link is invalid.") }
                return
            }
            NostrBookLinkParser.Result.Unsupported -> {
                _uiState.update { it.copy(syncMessage = "Bookshelf opens nostr:naddr links to books (kind 30040).") }
                return
            }
            is NostrBookLinkParser.Result.Accepted -> Unit
        }
        val query = BookSearchQuery(
            coordinate = parsed.target.coordinate,
            naddrRelayHints = parsed.target.relayHints,
            scope = SearchScope.METADATA,
        )
        val generation = bookLinkGeneration
        _uiState.update { it.copy(isLoadingBook = true, loadingBook = known) }
        // Assign the job before it can finish a cache-only lookup without suspending.
        bookLinkJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val online = connectivity.isOnline
                val outcome = if (online) repository.searchOutcome(query) else repository.cachedSearchOutcome(query)
                currentCoroutineContext().ensureActive()
                if (generation != bookLinkGeneration) return@launch
                val book = outcome?.results?.firstOrNull { it.book.coordinate == parsed.target.coordinate }?.book
                    ?: known.takeIf { !online }
                    ?: if (!online) audiobookDownloads.snapshot(parsed.target.coordinate)?.summary else null
                currentCoroutineContext().ensureActive()
                if (generation != bookLinkGeneration) return@launch
                if (book == null) {
                    val message = when {
                        !online -> "Offline. This book is not available here. Connect and open the link again."
                        outcome?.status != BookSearchStatus.COMPLETE -> "Could not resolve this book right now. Try the link again."
                        else -> "This book could not be found on the available sources."
                    }
                    _uiState.update { it.copy(isLoadingBook = false, loadingBook = null, syncMessage = message) }
                    bookLinkJob = null
                    return@launch
                }
                bookLinkJob = null
                if (!book.canOpen) {
                    _uiState.update { it.copy(isLoadingBook = false, loadingBook = null) }
                    showBookDetails(book)
                } else openBook(book, null, reportFailure = true)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                if (generation == bookLinkGeneration) {
                    bookLinkJob = null
                    _uiState.update {
                        it.copy(isLoadingBook = false, loadingBook = null,
                            syncMessage = "Could not resolve this book right now. Try the link again.")
                    }
                }
            }
        }
        bookLinkJob?.start()
    }

    private fun cancelBookLinkResolution() {
        bookLinkGeneration++
        bookLinkJob?.cancel()
        bookLinkJob = null
    }

    fun refreshDownloadedBook(book: BookSummary) {
        if (!localBookshelf.isSaved(book.coordinate)) return
        if (!connectivity.isOnline) {
            _uiState.update { it.copy(syncMessage = "Connect to the internet to refresh this book.") }
            return
        }
        openBook(book, null, reportFailure = true, refresh = true)
    }

    fun openDownloadedAudiobook(book: BookSummary) {
        openBook(book, null, reportFailure = true, useAudioDownload = true)
    }

    fun reopenActiveAudiobook() {
        val active = audiobookPlayback.state.value.activeBook ?: return
        if (_uiState.value.selectedBook == active) return
        if (_uiState.value.tab == BookshelfTab.Audiobooks) selectTab(BookshelfTab.Audiobooks) else returnHome()
        readerSettings.recordAudiobookOpened(active.summary.coordinate)
        _uiState.update { it.copy(selectedBook = active, readerOpenRequestId = UUID.randomUUID().toString()) }
    }

    fun resumeAudiobookDownloads() {
        changeAudiobookDownload("Could not resume audiobook downloads.") { audiobookDownloads.resumePending() }
    }

    fun downloadAudiobook(detail: BookDetail) {
        changeAudiobookDownload("Could not start this audiobook download.") { audiobookDownloads.enqueue(detail) }
    }

    fun isAudiobookChapterDownloaded(chapter: BookChapter): Boolean = audiobookDownloads.isDownloaded(chapter)

    fun retryAudiobookDownload(coordinate: String) {
        changeAudiobookDownload("Could not retry this audiobook download.") { audiobookDownloads.retry(coordinate) }
    }

    fun cancelAudiobookDownload(coordinate: String) {
        changeAudiobookDownload("Could not cancel this audiobook download.") { audiobookDownloads.cancel(coordinate) }
    }

    fun removeAudiobookDownload(coordinate: String) {
        changeAudiobookDownload("Could not remove this audiobook download.") { audiobookDownloads.remove(coordinate) }
    }

    private fun changeAudiobookDownload(message: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                _uiState.update { it.copy(syncMessage = message) }
            }
        }
    }

    fun refreshAudiobookPlaylist() {
        val selected = _uiState.value
        val detail = selected.selectedBook?.takeIf { it.summary.isAudiobook } ?: return
        val book = detail.summary
        if (!connectivity.isOnline || bookOpenJob?.isActive == true) return
        _uiState.update { it.copy(isRefreshingAudiobook = true) }
        bookOpenJob = viewModelScope.launch {
            try {
                val latest = repository.refreshBook(book)
                currentCoroutineContext().ensureActive()
                if (!latest.summary.isAudiobook || !latest.summary.sectionStreamKnown ||
                    latest.truncated || latest.missingChapterCount > 0 || latest.hasOlderChaptersThan(detail)
                ) {
                    _uiState.update { it.copy(syncMessage = "Could not load a complete updated playlist.") }
                    return@launch
                }
                if (localBookshelf.isSaved(book.coordinate)) {
                    localBookshelf.updateSavedSummary(latest.summary)
                    readerContent.cacheOpenedBook(latest)
                }
                currentCoroutineContext().ensureActive()
                _uiState.update { state ->
                    if (state.readerOpenRequestId != selected.readerOpenRequestId || state.selectedBook == null) state
                    else state.copy(
                        selectedBook = latest,
                        readerInitialChapterIndex = null,
                        readerOpenRequestId = UUID.randomUUID().toString(),
                        syncMessage = "Playlist refreshed.",
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                _uiState.update { it.copy(syncMessage = "Could not refresh this playlist. Try again.") }
            } finally {
                _uiState.update { it.copy(isRefreshingAudiobook = false) }
            }
        }
    }

    fun retryAudiobookChapters() {
        val selected = _uiState.value
        val detail = selected.selectedBook?.takeIf { it.summary.isAudiobook && it.hasRetryableChapters } ?: return
        if (!connectivity.isOnline || bookOpenJob?.isActive == true) return
        _uiState.update { it.copy(isRetryingAudiobookChapters = true) }
        bookOpenJob = viewModelScope.launch {
            try {
                val recovered = readerContent.retryAudiobookChapters(detail)
                currentCoroutineContext().ensureActive()
                if (_uiState.value.readerOpenRequestId != selected.readerOpenRequestId) return@launch
                val requestedChapter = selected.readerInitialChapterIndex?.let(detail.chapters::getOrNull)
                val initialIndex = requestedChapter?.let { chapter ->
                    recovered.chapters.indexOfFirst { it.occurrenceKey == chapter.occurrenceKey }.takeIf { it >= 0 }
                }
                if (recovered != detail) audiobookPlayback.recoverPlaylist(detail, recovered)
                _uiState.update {
                    it.copy(
                        selectedBook = recovered,
                        readerInitialChapterIndex = initialIndex,
                        syncMessage = if (recovered.hasRetryableChapters) "Some chapters are still unavailable."
                            else "Missing chapters loaded.",
                    )
                }
                if (recovered != detail && localBookshelf.isSaved(detail.summary.coordinate)) {
                    readerContent.cacheOpenedBook(recovered)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                _uiState.update { it.copy(syncMessage = "Could not retry missing chapters.") }
            } finally {
                _uiState.update { it.copy(isRetryingAudiobookChapters = false) }
            }
        }
    }

    fun loadChapterBatch(index: Int) {
        val selected = _uiState.value
        val detail = selected.selectedBook?.takeUnless { it.summary.isAudiobook } ?: return
        if (index !in detail.chapters.indices || bookOpenJob?.isActive == true) return
        if (!connectivity.isOnline) {
            _uiState.update { it.copy(syncMessage = "Connect to the internet to load more chapters.") }
            return
        }
        val session = selected.readerOpenRequestId
        _uiState.update { it.copy(isLoadingChapterBatch = true) }
        bookOpenJob = viewModelScope.launch {
            try {
                val saved = localBookshelf.isSaved(detail.summary.coordinate)
                val result = readerContent.loadChapterBatch(detail, index, saved)
                if (!saved) readerContent.cacheOpenedBook(result.detail)
                _uiState.update { state ->
                    if (state.readerOpenRequestId != session || state.selectedBook == null) state else state.copy(
                        selectedBook = result.detail,
                        syncMessage = when {
                            !result.saved -> "Chapters loaded, but could not be saved for offline reading."
                            result.detail.chapters.getOrNull(index)?.available != true -> "This chapter is unavailable. Try again when its relay is reachable."
                            else -> state.syncMessage
                        },
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                _uiState.update { state -> if (state.readerOpenRequestId == session) state.copy(syncMessage = "Could not load these chapters. Try again.") else state }
            } finally {
                _uiState.update { state -> if (state.readerOpenRequestId == session) state.copy(isLoadingChapterBatch = false) else state }
            }
        }
    }

    fun retryBookOutline() {
        val selected = _uiState.value
        val detail = selected.selectedBook?.takeUnless { it.summary.isAudiobook } ?: return
        if (!connectivity.isOnline || bookOpenJob?.isActive == true) return
        val session = selected.readerOpenRequestId
        _uiState.update { it.copy(isLoadingChapterBatch = true) }
        bookOpenJob = viewModelScope.launch {
            try {
                val saved = localBookshelf.isSaved(detail.summary.coordinate)
                val result = readerContent.retryOutline(detail, saved)
                if (!saved) readerContent.cacheOpenedBook(result.detail)
                _uiState.update { state -> if (state.readerOpenRequestId != session || state.selectedBook == null) state else state.copy(
                    selectedBook = result.detail,
                    syncMessage = when {
                        !result.saved -> "Contents updated, but could not be saved for offline reading."
                        !result.detail.summary.sectionStreamKnown -> "Some parts are still unavailable. Try again when their relays are reachable."
                        else -> "Contents updated."
                    },
                ) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                _uiState.update { state -> if (state.readerOpenRequestId == session) state.copy(syncMessage = "Could not reload contents.") else state }
            } finally {
                _uiState.update { state -> if (state.readerOpenRequestId == session) state.copy(isLoadingChapterBatch = false) else state }
            }
        }
    }

    fun downloadRemainingChapters() {
        val selected = _uiState.value
        val detail = selected.selectedBook?.takeUnless { it.summary.isAudiobook } ?: return
        if (!connectivity.isOnline || bookOpenJob?.isActive == true || !localBookshelf.isSaved(detail.summary.coordinate)) return
        val session = selected.readerOpenRequestId
        _uiState.update { it.copy(isDownloadingRemainingChapters = true) }
        bookOpenJob = viewModelScope.launch {
            try {
                val result = readerContent.downloadRemainingChapters(detail)
                _uiState.update { state -> if (state.readerOpenRequestId != session || state.selectedBook == null) state else state.copy(
                    selectedBook = result.detail,
                    syncMessage = when {
                        !result.structureComplete -> "Downloaded available sections. Some parts of the contents are unresolved."
                        result.missing > 0 -> "Downloaded available sections; ${result.missing} could not be loaded."
                        else -> "All sections downloaded for offline reading."
                    },
                ) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                _uiState.update { state -> if (state.readerOpenRequestId == session) state.copy(syncMessage = "Download stopped. Earlier downloaded sections were kept; check your connection and storage.") else state }
            } finally {
                _uiState.update { state -> if (state.readerOpenRequestId == session) state.copy(isDownloadingRemainingChapters = false) else state }
            }
        }
    }

    private fun openBook(
        book: BookSummary,
        target: ReaderOpenTarget?,
        reportFailure: Boolean = false,
        refresh: Boolean = false,
        useAudioDownload: Boolean = false,
    ) {
        cancelBookLinkResolution()
        dismissRatingComposer()
        cancelSearchWork()
        dismissRecommendations()
        dismissBookDetails()
        dismissBookActions()
        _uiState.update { it.copy(isSearching = false, readerInitialChapterIndex = null, latestReviewDelivery = null, inlineReviewCoordinate = null, pendingBookUpdate = null) }
        if (!book.canOpen && !refresh && !useAudioDownload) {
            bookOpenJob?.cancel()
            bookBackgroundRefreshJob?.cancel()
            bookBackgroundLoadJob?.cancel()
            _uiState.update {
                it.copy(
                    isLoadingBook = false, loadingBook = null,
                    selectedBook = null,
                    error = if (book.isAudiobook) "This audiobook has no chapters to open."
                        else "This is a library card. Its full text is not available to read yet.",
                )
            }
            return
        }
        bookOpenJob?.cancel()
        bookBackgroundRefreshJob?.cancel()
        bookBackgroundLoadJob?.cancel()
        bookOpenJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                        isLoadingBook = true,
                        loadingBook = book,
                    isLoadingChapterBatch = false,
                    isDownloadingRemainingChapters = false,
                    selectedBook = null,
                    error = null,
                )
            }

            try {
                val cached = if (!refresh) {
                    val downloaded = if (book.isAudiobook) {
                        try { audiobookDownloads.snapshot(book.coordinate) }
                        catch (exception: CancellationException) { throw exception }
                        catch (_: Exception) { null }
                    } else null
                    downloaded ?: if (useAudioDownload) null else readerContent.cached(book, localBookshelf.isSaved(book.coordinate))
                } else null
                val detail = when {
                    refresh -> readerContent.refresh(book)
                    cached != null -> cached
                    useAudioDownload -> throw OfflineBookUnavailableException
                    book.isAudiobook -> openAudiobook(book)
                    else -> readerContent.open(book, isSaved = localBookshelf.isSaved(book.coordinate))
                }
                currentCoroutineContext().ensureActive()
                if (refresh) localBookshelf.updateSavedSummary(detail.summary)
                val targetIndex = target?.resolveChapterIndex(detail.chapters)
                val initialIndex = if (detail.summary.isAudiobook) targetIndex else {
                    val localResume = readerSettings.normalizeBookProgress(detail)
                    val trackedIndex = if (readerNeedsTrackedFallback(targetIndex, localResume)) {
                        resolveTrackedReaderChapterIndex(detail,
                            readingState.state.value.tracked.firstOrNull { it.bookCoordinate == book.coordinate })
                    } else null
                    (targetIndex ?: trackedIndex).also { index ->
                        // An explicit jump records progress only once the reader has positioned successfully.
                        if (index == null && localBookshelf.isSaved(detail.summary.coordinate)) {
                            readerSettings.recordBookOpened(detail)
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (detail.summary.isAudiobook) readerSettings.recordAudiobookOpened(detail.summary.coordinate)
                val session = UUID.randomUUID().toString()
                _uiState.update {
                    it.copy(
                        isLoadingBook = false, loadingBook = null,
                        selectedBook = detail,
                        readerInitialChapterIndex = initialIndex,
                        readerOpenRequestId = session,
                        syncMessage = if (refresh) {
                            if (detail.summary.isAudiobook) "Playlist refreshed." else "Downloaded copy refreshed."
                        } else if (target != null && targetIndex == null) "The matching chapter is no longer available. Resuming this book." else it.syncMessage,
                        error = null,
                    )
                }
                if (cached != null && connectivity.isOnline) {
                    bookBackgroundRefreshJob = viewModelScope.launch refreshJob@{
                        try {
                            yield() // Let the opening job finish before checking for reader work.
                            val updated = readerContent.refreshOpened(cached, book)
                            currentCoroutineContext().ensureActive()
                            // Do not overwrite a batch, retry, or download started since opening.
                            if (bookOpenJob?.isActive == true) return@refreshJob
                            val state = _uiState.value
                            if (state.readerOpenRequestId == session && state.selectedBook === cached && updated != cached) {
                                if (hasReaderPublicationChanges(cached, updated)) {
                                    _uiState.update { current ->
                                        if (current.readerOpenRequestId == session && current.selectedBook === cached)
                                            current.copy(pendingBookUpdate = BookUpdateOffer(session, cached, updated.summary)) else current
                                    }
                                } else {
                                    if (cached.summary.isAudiobook) audiobookPlayback.recoverPlaylist(cached, updated)
                                    _uiState.update { current ->
                                        if (current.readerOpenRequestId == session && current.selectedBook === cached)
                                            current.copy(selectedBook = updated) else current
                                    }
                                }
                            }
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (_: Exception) {
                            // The cached copy stays available when refresh fails.
                        }
                    }
                }
                if (!detail.summary.isAudiobook && connectivity.isOnline) {
                    val openingJob = currentCoroutineContext()[Job]
                    val refreshJob = bookBackgroundRefreshJob
                    bookBackgroundLoadJob = viewModelScope.launch {
                        openingJob?.join()
                        refreshJob?.join()
                        loadRemainingInBackground(session)
                    }
                }
            } catch (exception: OfflineBookUnavailableException) {
                reportBookOpenFailure(
                    if (book.isAudiobook || useAudioDownload) "No offline playlist is available for this audiobook."
                    else if (localBookshelf.isSaved(book.coordinate)) "This book has not been downloaded for offline reading."
                    else "Connect to the internet to read this book.",
                    reportFailure,
                )
            } catch (exception: MercuryApiException) {
                reportBookOpenFailure(if (refresh) "Could not refresh this book. Your existing download has been kept." else "Could not load this book right now. Try again when you have an internet connection.", reportFailure)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Throwable) {
                reportBookOpenFailure(if (refresh) "Could not refresh the full book. Try again; your downloaded copy remains available." else "Could not open this book.", reportFailure)
            }
        }
    }

    private suspend fun loadRemainingInBackground(session: String) {
        var index = 0
        while (connectivity.isOnline) {
            bookOpenJob?.takeIf { it.isActive }?.join()
            val state = _uiState.value
            val detail = state.selectedBook ?: return
            if (state.readerOpenRequestId != session || state.pendingBookUpdate != null || detail.summary.isAudiobook) return
            if (index >= detail.chapters.size) return
            val end = minOf(index + BOOK_CHAPTER_BATCH_SIZE, detail.chapters.size)
            if (detail.chapters.subList(index, end).any { it.isDeferred }) {
                val loaded = try {
                    readerContent.loadChapterBatch(detail, index, isSaved = false).detail
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    return
                }
                var applied = false
                _uiState.update { current ->
                    if (current.readerOpenRequestId == session && current.selectedBook === detail &&
                        current.pendingBookUpdate == null && bookOpenJob?.isActive != true) {
                        applied = true
                        current.copy(selectedBook = loaded)
                    } else current
                }
                if (!applied) continue
                readerContent.cacheOpenedBook(loaded)
            }
            index = end
        }
    }

    fun dismissBookUpdate() {
        _uiState.update { it.copy(pendingBookUpdate = null) }
        val state = _uiState.value
        if (state.selectedBook?.summary?.isAudiobook == false && connectivity.isOnline) {
            bookBackgroundLoadJob?.cancel()
            bookBackgroundLoadJob = viewModelScope.launch { loadRemainingInBackground(state.readerOpenRequestId) }
        }
    }

    fun confirmBookUpdate() {
        val offer = _uiState.value.pendingBookUpdate ?: return
        if (bookOpenJob?.isActive == true || _uiState.value.readerOpenRequestId != offer.session ||
            _uiState.value.selectedBook !== offer.original) {
            dismissBookUpdate()
            return
        }
        dismissBookUpdate()
        bookOpenJob = viewModelScope.launch {
            _uiState.update { it.copy(syncMessage = "Updating the downloaded copy…") }
            try {
                val saved = localBookshelf.isSaved(offer.original.summary.coordinate)
                val downloadedAudio = offer.original.summary.isAudiobook &&
                    audiobookDownloads.snapshot(offer.original.summary.coordinate) != null
                check(saved || downloadedAudio || !offer.original.summary.isAudiobook) { "No cached copy remains." }
                val savedCopy = readerContent.cached(offer.original.summary, saved)
                val newestSummary = listOfNotNull(offer.latestSummary, offer.original.summary, savedCopy?.summary)
                    .maxWith(compareBy<BookSummary> { it.createdAt }.thenBy { it.id })
                val updated = readerContent.fetchCompleteUpdate(newestSummary, savedCopy ?: offer.original)
                check(!updated.hasOlderChaptersThan(offer.original)) { "Only older chapters are available." }
                currentCoroutineContext().ensureActive()
                if (downloadedAudio) audiobookDownloads.enqueue(updated)
                if (saved || !updated.summary.isAudiobook) readerContent.saveConfirmedUpdate(updated)
                if (saved) localBookshelf.updateSavedSummary(updated.summary)
                currentCoroutineContext().ensureActive()
                _uiState.update { state ->
                    if (state.readerOpenRequestId != offer.session || state.selectedBook !== offer.original) state
                    else state.copy(selectedBook = updated, syncMessage = if (downloadedAudio)
                        "Updated playlist ready; audio downloads will continue in the background."
                    else "Downloaded copy updated.")
                }
                if (updated.summary.isAudiobook) audiobookPlayback.recoverPlaylist(offer.original, updated)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                _uiState.update { state -> if (state.readerOpenRequestId == offer.session)
                    state.copy(syncMessage = "Could not update the downloaded copy. Please try again.") else state }
            }
        }
    }

    private suspend fun openAudiobook(book: BookSummary): BookDetail {
        val downloaded = try {
            audiobookDownloads.snapshot(book.coordinate)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            null
        }
        if (!connectivity.isOnline) {
            val local = downloaded ?: audiobookPlayback.state.value.activeBook
                ?.takeIf { it.summary.coordinate == book.coordinate }
            if (local != null) return local
        }
        return try {
            readerContent.open(book, isSaved = localBookshelf.isSaved(book.coordinate))
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            downloaded ?: throw exception
        }
    }

    fun closeBook() {
        val shelf = _uiState.value.openCommunityShelf
        val shelfBooks = _uiState.value.communityDetailBooks
        if (_uiState.value.tab == BookshelfTab.Audiobooks) selectTab(BookshelfTab.Audiobooks) else returnHome()
        if (shelf != null) {
            _uiState.update { it.copy(openCommunityShelf = shelf, communityDetailBooks = shelfBooks) }
            retryCommunityShelf()
        }
    }

    private suspend fun reportBookOpenFailure(message: String, showFeedback: Boolean) {
        currentCoroutineContext().ensureActive()
        _uiState.update { it.copy(isLoadingBook = false, loadingBook = null, error = message,
            syncMessage = if (showFeedback) message else it.syncMessage) }
    }

    fun showBookActions(book: BookSummary) {
        _uiState.update { it.copy(bookActions = book) }
    }

    fun dismissBookActions() {
        _uiState.update { it.copy(bookActions = null) }
    }

    fun showBookDetails(book: BookSummary) {
        cancelBookLinkResolution()
        bookOpenJob?.cancel()
        bookBackgroundRefreshJob?.cancel()
        bookBackgroundLoadJob?.cancel()
        _uiState.update { it.copy(isLoadingBook = false, loadingBook = null) }
        dismissRecommendations()
        dismissBookActions()
        bookDetailsJob?.cancel()
        _uiState.update { it.copy(bookDetails = BookDetailsState(book)) }
        showRecommendations(book)
        bookDetailsJob = viewModelScope.launch {
            launch {
                val cached = try {
                    nostrProfiles.cachedProfile(book.pubkey)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    null
                }
                _uiState.update { state ->
                    state.copy(bookDetails = state.bookDetails?.takeIf { it.book.coordinate == book.coordinate }
                        ?.copy(publisher = cached))
                }
                val publisher = try {
                    nostrProfiles.refreshProfile(book.pubkey)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    null
                } ?: cached
                _uiState.update { state ->
                    state.copy(bookDetails = state.bookDetails?.takeIf { it.book.coordinate == book.coordinate }
                        ?.copy(publisher = publisher, isLoadingPublisher = false))
                }
            }
            launch {
                val cached = try {
                    bookRatings.cachedRatingsFor(book)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    emptyList()
                }
                _uiState.update { state ->
                    state.copy(bookDetails = state.bookDetails?.takeIf { it.book.coordinate == book.coordinate }
                        ?.copy(ratings = ratingSummaryFor(book, cached)))
                }
                val refreshed = try {
                    bookRatings.ratingsFor(book)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    cached
                }
                if (refreshed.map(BookRating::eventId).toSet() != cached.map(BookRating::eventId).toSet()) {
                    _uiState.update { state ->
                        state.copy(bookDetails = state.bookDetails?.takeIf { it.book.coordinate == book.coordinate }
                            ?.copy(ratings = ratingSummaryFor(book, refreshed)))
                    }
                }
            }
        }
    }

    private fun ratingSummaryFor(book: BookSummary, ratings: List<BookRating>): RatingSummaryUi {
        val aggregate = BookRatingAggregator.aggregateForBook(book.coordinate, ratings)
        return aggregate?.let {
            RatingSummaryUi(it.averageStars, it.averageNormalizedRating, it.ratingCount, isLoading = false)
        } ?: RatingSummaryUi(isLoading = false)
    }

    fun dismissBookDetails() {
        bookDetailsJob?.cancel()
        dismissRecommendations()
        _uiState.update { it.copy(bookDetails = null) }
    }

    private fun cancelRecommendationWork() {
        recommendationGeneration++
        recommendationJob?.cancel()
    }

    fun dismissRecommendations() {
        cancelRecommendationWork()
        _uiState.update { it.copy(recommendationPage = null) }
    }

    fun showRecommendations(seed: BookSummary) {
        val previous = _uiState.value.recommendationPage?.takeIf { it.seed.id == seed.id }
        cancelRecommendationWork()
        val generation = recommendationGeneration
        _uiState.update { it.copy(recommendationPage = BookRecommendationsState(seed, previous?.result ?: BookRecommendationResult(), isLoading = true)) }
        recommendationJob = viewModelScope.launch {
            val cached = try {
                recommendations.cachedRecommendations(seed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (generation == recommendationGeneration && cached != null) _uiState.update { state ->
                state.copy(recommendationPage = state.recommendationPage?.takeIf { it.seed.id == seed.id }
                    ?.copy(result = cached))
            }
            val result = try {
                recommendations.recommendations(seed)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                BookRecommendationResult(status = BookRecommendationStatus.UNAVAILABLE)
            }
            currentCoroutineContext().ensureActive()
            if (generation == recommendationGeneration) _uiState.update { state ->
                state.copy(recommendationPage = state.recommendationPage?.takeIf { it.seed.id == seed.id }?.let { page ->
                    page.copy(isLoading = false, result = result.retainingVisibleBooks(page.result))
                })
            }
        }
    }

    fun retryRecommendations() {
        _uiState.value.recommendationPage?.seed?.let(::showRecommendations)
    }

    /** Opens the full, per-book community-rating view from the metadata sheet. */
    fun showRatings(book: BookSummary) {
        dismissRecommendations()
        bookDetailsJob?.cancel()
        ratingsJob?.cancel()
        _uiState.update { it.copy(bookDetails = null, ratingsPage = RatingDetailsState(book, RatingSummaryUi())) }
        ratingsJob = viewModelScope.launch {
            val cached = try {
                bookRatings.cachedRatingsFor(book)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            showRatingSnapshot(book, cached)

            val cachedReviewerPubkeys = cached.map(BookRating::reviewerPubkey).toSet()
            launch { refreshReviewerProfiles(book, cachedReviewerPubkeys.toList()) }

            val refreshed = try {
                bookRatings.ratingsFor(book)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                cached
            }
            currentCoroutineContext().ensureActive()
            if (refreshed.map(BookRating::eventId).toSet() != cached.map(BookRating::eventId).toSet()) {
                showRatingSnapshot(book, refreshed)
                launch {
                    refreshReviewerProfiles(
                        book,
                        refreshed.map(BookRating::reviewerPubkey).distinct().filterNot { it in cachedReviewerPubkeys },
                    )
                }
            }
        }
    }

    private fun showRatingSnapshot(book: BookSummary, ratings: List<BookRating>) {
        val aggregate = BookRatingAggregator.aggregateForBook(book.coordinate, ratings)
        val summary = aggregate?.let {
            RatingSummaryUi(it.averageStars, it.averageNormalizedRating, it.ratingCount, isLoading = false)
        } ?: RatingSummaryUi(isLoading = false)
        val distribution = aggregate?.ratings.orEmpty().groupBy { it.displayStars.roundToInt().coerceIn(1, 5) }
            .map { (stars, values) -> RatingDistributionUi(stars, values.size) }
        val sortedRatings = ratings.sortedWith(compareByDescending<BookRating> { it.createdAt }.thenByDescending { it.eventId })
        _uiState.update { state ->
            val page = state.ratingsPage?.takeIf { it.book.coordinate == book.coordinate } ?: return@update state
            val knownNames = page.reviews.mapNotNull { review ->
                review.reviewerName?.let { review.reviewerPubkey to it }
            }.toMap()
            state.copy(ratingsPage = page.copy(
                summary = summary,
                distribution = distribution,
                reviews = sortedRatings.map { rating ->
                    RatingReviewUi(
                        eventId = rating.eventId,
                        reviewerPubkey = rating.reviewerPubkey,
                        stars = rating.displayStars,
                        normalizedRating = rating.normalizedRating,
                        createdAtMillis = rating.createdAt * 1_000,
                        opinion = rating.review,
                        reviewerName = knownNames[rating.reviewerPubkey],
                        dTag = rating.dTag,
                        canEdit = rating.dTag?.let { BookRatingEventParser.parseBookTarget(it)?.second == book.coordinate } == true,
                    )
                },
                isLoadingReviews = false,
            ))
        }
    }

    private suspend fun refreshReviewerProfiles(book: BookSummary, reviewerPubkeys: List<String>) {
        coroutineScope {
            reviewerPubkeys.chunked(MAX_CONCURRENT_REVIEWER_PROFILE_REFRESHES).forEach { batch ->
                batch.map { pubkey -> async {
                    val cached = try {
                        nostrProfiles.cachedProfile(pubkey)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        null
                    }
                    cached?.preferredName?.let { name -> updateReviewerName(book, pubkey, name) }
                    val refreshed = try {
                        nostrProfiles.refreshProfile(pubkey)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        null
                    }
                    refreshed?.preferredName?.let { name -> updateReviewerName(book, pubkey, name) }
                } }.awaitAll()
            }
        }
    }

    private suspend fun updateReviewerName(book: BookSummary, pubkey: String, name: String) {
        currentCoroutineContext().ensureActive()
        _uiState.update { state ->
            val page = state.ratingsPage?.takeIf { it.book.coordinate == book.coordinate } ?: return@update state
            if (page.reviews.none { it.reviewerPubkey == pubkey && it.reviewerName != name }) return@update state
            state.copy(ratingsPage = page.copy(reviews = page.reviews.map { review ->
                    if (review.reviewerPubkey == pubkey && review.reviewerName != name) {
                        review.copy(reviewerName = name)
                    } else {
                        review
                    }
                }))
        }
    }

    fun dismissRatings() {
        ratingComposerJob?.cancel()
        ratingsJob?.cancel()
        ratingsJob = null
        _uiState.update { it.copy(ratingsPage = null, ratingComposer = null) }
    }

    fun showRatingComposer() {
        val state = _uiState.value
        val page = state.ratingsPage ?: return
        if (page.isLoadingReviews) return
        val ownReview = page.reviews.firstOrNull { review ->
            review.reviewerPubkey.equals(state.signerSession?.pubkey, ignoreCase = true)
        }?.takeIf(RatingReviewUi::canEdit)
        _uiState.update {
            it.copy(
                ratingComposer = RatingComposerState(
                    book = page.book,
                    selectedStars = ownReview?.stars?.roundToInt()?.coerceIn(0, 5),
                    originalDisplayStars = ownReview?.stars,
                    originalNormalizedRating = ownReview?.normalizedRating,
                    opinion = ownReview?.opinion.orEmpty(),
                    editingEventId = ownReview?.eventId,
                    editingDTag = ownReview?.dTag,
                    previousCreatedAt = ownReview?.createdAtMillis?.div(1_000),
                    requiresSignIn = it.signerSession == null,
                ),
            )
        }
    }

    /** Direct menu entry: local prefill never waits for relay or profile requests. */
    fun showRatingComposer(book: BookSummary) {
        ratingComposerJob?.cancel()
        dismissBookActions()
        dismissBookDetails()
        dismissRatings()
        val session = _uiState.value.signerSession
        _uiState.update { it.copy(inlineRatingComposer = false, ratingComposer = RatingComposerState(
            book = book, requiresSignIn = session == null, isLoadingReview = true,
        )) }
        ratingComposerJob = viewModelScope.launch {
            val cached = try {
                bookRatings.cachedRatingsFor(book)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            _uiState.update { state ->
                if (state.ratingComposer?.book?.id != book.id || state.signerSession != session) state
                else state.copy(ratingComposer = ratingComposerForBook(book, session?.pubkey, cached))
            }
        }
    }

    fun dismissRatingComposer() {
        ratingComposerJob?.cancel()
        _uiState.update { it.copy(ratingComposer = null, inlineRatingComposer = false) }
    }

    fun prepareInlineReview() {
        val state = _uiState.value
        val book = state.selectedBook?.summary ?: return
        if (state.signerSession == null || state.pendingRatingSignRequest != null) return
        if (state.inlineRatingComposer && state.ratingComposer?.book?.coordinate == book.coordinate) return
        showRatingComposer(book)
        _uiState.update { it.copy(inlineRatingComposer = true, latestReviewDelivery = null, inlineReviewCoordinate = book.coordinate) }
    }

    fun setReadingForeground(active: Boolean) {
        labelForeground = active
        readingState.setForeground(active)
        if (active) requestLabelPublication()
    }

    private fun readingAction(action: suspend () -> Unit) {
        val signer = _uiState.value.signerSession
        viewModelScope.launch {
            try {
                check(_uiState.value.signerSession == signer) { "Account changed. Try again." }
                check(readingState.activeAccountPubkey == signer?.pubkey) { "Reading account is changing. Try again." }
                action()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { _uiState.update { it.copy(syncMessage = failure.message ?: "Could not save reading changes.") } }
        }
    }

    fun trackReading(chapterIndex: Int) {
        val book = _uiState.value.selectedBook ?: return
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction {
            readingState.track(book, chapterIndex)
            readerSettings.markReadingCycle(book, readingCycleStartMillis(book.summary.coordinate))
        }
    }

    private fun coordinatedReadingAction(advanceTicket: Long? = null, action: suspend () -> Unit) {
        val signer = _uiState.value.signerSession
        viewModelScope.launch {
            readerTrackingActions.withLock {
                if (advanceTicket != null && !readerTrackingGate.accepts(advanceTicket)) return@withLock
                try {
                    check(_uiState.value.signerSession == signer) { "Account changed. Try again." }
                    check(readingState.activeAccountPubkey == signer?.pubkey) { "Reading account is changing. Try again." }
                    action()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { _uiState.update { it.copy(syncMessage = failure.message ?: "Could not save reading changes.") } }
            }
        }
    }

    fun resetReading() {
        val book = _uiState.value.selectedBook ?: return
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction {
            readingState.reset(book.summary.coordinate)
            readerSettings.markReadingCycle(book, readingCycleStartMillis(book.summary.coordinate))
        }
    }

    fun stopReading() {
        val coordinate = _uiState.value.selectedBook?.summary?.coordinate ?: return
        stopReading(coordinate)
    }

    fun stopReading(coordinate: String) {
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction { readingState.stop(coordinate) }
    }

    private fun readingCycleStartMillis(coordinate: String): Long {
        val finishedAt = readingState.state.value.finished.firstOrNull { it.bookCoordinate == coordinate }?.finishedAt ?: 0L
        return localReadingCycleTime(System.currentTimeMillis(), finishedAt)
    }

    fun finishReading() {
        val book = _uiState.value.selectedBook ?: return
        if (!book.summary.sectionStreamKnown || book.summary.chapterCount <= 0 ||
            book.summary.chapterRefs.size != book.summary.chapterCount ||
            book.chapters.size != book.summary.chapterCount || book.truncated || book.chapters.any { !it.available }
        ) return
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction {
            readingState.finish(book.summary)
            readerSettings.completeReadingCycle(book)
        }
    }

    fun markBookAsRead(book: BookSummary) {
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction {
            readingState.finish(book)
            readerSettings.completeReadingCycle(book.coordinate)
        }
    }
    fun syncReading() = readingAction { readingState.sync(manual = true) }
    fun completeReadingSignature(id: String?, eventJson: String) = readingAction { readingState.completeSignature(id, eventJson) }
    fun failReadingSignature(id: String?, message: String) = readingAction { readingState.failSignature(id, message) }
    fun openReadingCoordinate(coordinate: String) = readingAction {
        val book = readingState.resolveBook(coordinate)
        if (book != null) {
            if (!book.canOpen) showBookDetails(book) else openBook(book)
        } else _uiState.update { it.copy(syncMessage = "Book details are unavailable. Connect and try again.") }
    }

    fun updateRatingStars(stars: Int) {
        _uiState.update { state ->
            state.copy(ratingComposer = state.ratingComposer?.copy(selectedStars = stars.coerceIn(1, 5), hasChangedStars = true))
        }
    }

    fun updateRatingOpinion(opinion: String) {
        _uiState.update { state ->
            state.copy(ratingComposer = state.ratingComposer?.copy(opinion = opinion))
        }
    }

    fun saveHighlight(chapter: BookChapter, text: String, start: Int, end: Int) {
        val book = _uiState.value.selectedBook ?: return
        if (book.chapters.none { it.reference.coordinate == chapter.reference.coordinate && it.id == chapter.id }) return
        viewModelScope.launch {
            try {
                require(end > start && text.isReaderTextBoundary(start) && text.isReaderTextBoundary(end)) { "Select text within this chapter." }
                val quote = text.substring(start, end)
                require(quote.isNotBlank() && quote.length <= 16_384) { "Select a passage of up to 16,384 characters." }
                val chapterEvent = chapter.sourceEvent?.takeIf { event ->
                    runCatching { NostrEventVerifier.requireVerified(event) }.isSuccess
                }
                val existing = highlightStore.all().firstOrNull {
                    it.bookCoordinate == book.summary.coordinate && it.chapterCoordinate == chapter.reference.coordinate &&
                        it.chapterEvent?.id == chapterEvent?.id &&
                        it.startOffset == start && it.endOffset == end && it.quote == quote
                }
                if (existing == null) {
                    highlightStore.save(ReaderHighlight(
                        id = UUID.randomUUID().toString(),
                        bookCoordinate = book.summary.coordinate,
                        chapterCoordinate = chapter.reference.coordinate,
                        chapterTitle = chapter.title,
                        chapterEvent = chapterEvent,
                        quote = quote,
                        context = HighlightAnchors.context(text, start, end),
                        startOffset = start,
                        endOffset = end,
                        prefix = HighlightAnchors.prefix(text, start),
                        suffix = HighlightAnchors.suffix(text, end),
                        createdAtMillis = System.currentTimeMillis(),
                        displayedTextHash = HighlightAnchors.textHash(text),
                    ))
                }
                refreshHighlights()
                _uiState.update { it.copy(syncMessage = if (existing == null) "Highlight saved privately." else "This passage is already highlighted.") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update { it.copy(error = failure.message ?: "Could not save highlight.") }
            }
        }
    }

    fun showHighlightComposer(highlight: ReaderHighlight) {
        if (_uiState.value.pendingHighlightSignRequest != null || highlight.chapterEvent == null) return
        _uiState.update { it.copy(highlightComposer = HighlightComposerState(
            highlight = highlight, comment = highlight.comment, requiresSignIn = it.signerSession == null,
        )) }
    }

    fun deletePrivateHighlight(highlight: ReaderHighlight) {
        if (_uiState.value.pendingHighlightSignRequest?.highlightId == highlight.id) return
        viewModelScope.launch {
            try {
                val stored = highlightStore.all().firstOrNull { it.id == highlight.id }
                    ?: return@launch
                require(stored.publishedEventId == null) { "Published highlights cannot be deleted locally." }
                require(highlightOutbox.entries().none { it.localHighlightId == stored.id }) {
                    "A queued highlight cannot be deleted while it is being delivered."
                }
                if (highlightStore.remove(stored.id)) {
                    refreshHighlights()
                    _uiState.update { it.copy(syncMessage = "Private highlight deleted.") }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update { it.copy(error = failure.message ?: "Could not delete highlight.") }
            }
        }
    }

    fun updateHighlightComment(comment: String) {
        _uiState.update { state -> state.copy(highlightComposer = state.highlightComposer?.let {
            if (it.isPublishing) it else it.copy(comment = comment.take(4_096), error = null)
        }) }
    }

    fun dismissHighlightComposer() {
        if (_uiState.value.highlightComposer?.isPublishing == true) return
        _uiState.update { it.copy(highlightComposer = null) }
    }

    fun submitHighlight() {
        val state = _uiState.value
        val composer = state.highlightComposer ?: return
        if (composer.isPublishing || state.pendingHighlightSignRequest != null) return
        val session = state.signerSession
        if (session == null) {
            _uiState.update { it.copy(highlightComposer = composer.copy(requiresSignIn = true, error = "Log in with an Android signer before publishing.")) }
            return
        }
        _uiState.update { it.copy(highlightComposer = composer.copy(isPublishing = true, error = null)) }
        viewModelScope.launch {
            try {
                require(composer.comment.toByteArray(Charsets.UTF_8).size <= NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH) {
                    "The comment is too long. Use at most 4,096 UTF-8 bytes."
                }
                // Reconcile a signature persisted just before process death before offering another signature.
                refreshHighlights()
                val stored = highlightStore.all().firstOrNull { it.id == composer.highlight.id }
                    ?: error("This highlight is no longer available.")
                require(stored.publishedEventId == null && highlightOutbox.entries().none { it.localHighlightId == stored.id }) {
                    "This highlight is already published or queued. Use Retry for pending delivery."
                }
                require(_uiState.value.signerSession == session) { "Account changed. Try publishing again." }
                val draft = HighlightEventFactory.create(
                    pubkey = session.pubkey,
                    bookCoordinate = stored.bookCoordinate,
                    chapter = requireNotNull(stored.chapterEvent) { "The original signed chapter is unavailable." },
                    quote = stored.quote,
                    context = stored.context.takeIf { it.toByteArray(Charsets.UTF_8).size <= NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH },
                    comment = composer.comment,
                )
                // Save the comment privately before handing off to another application.
                highlightStore.save(stored.copy(comment = composer.comment))
                _uiState.update { it.copy(
                    highlightComposer = composer.copy(isPublishing = true, error = null),
                    pendingHighlightSignRequest = PendingHighlightSignRequest(
                        id = UUID.randomUUID().toString(), session = session,
                        unsignedEventJson = HighlightEventFactory.unsignedJson(draft),
                        draft = draft, highlightId = stored.id,
                    ),
                ) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update { it.copy(highlightComposer = it.highlightComposer?.copy(isPublishing = false, error = failure.message ?: "Could not prepare highlight.")) }
            }
        }
    }

    fun completeHighlightSignature(requestId: String?, signedEventJson: String) {
        val request = _uiState.value.pendingHighlightSignRequest ?: return
        if (request.id != requestId || _uiState.value.signerSession != request.session) return
        // Consume this result synchronously: duplicate Activity callbacks cannot enqueue another operation.
        _uiState.update { it.copy(pendingHighlightSignRequest = null) }
        viewModelScope.launch {
            try {
                val event = HighlightEventFactory.decodeSigned(signedEventJson, request.draft)
                val stored = highlightStore.all().firstOrNull { it.id == request.highlightId }
                    ?: error("This highlight is no longer available.")
                require(_uiState.value.signerSession == request.session) { "Account changed. Try publishing again." }
                val chapter = requireNotNull(stored.chapterEvent) { "The original signed chapter is unavailable." }
                highlightOutbox.enqueue(event, chapter, stored.id)
                // The outbox is authoritative if marking the private record fails or the process exits.
                refreshHighlights()
                _uiState.update { it.copy(highlightComposer = null, syncMessage = "Highlight queued for publishing.") }
                deliverPendingHighlights(force = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update { it.copy(highlightComposer = it.highlightComposer?.copy(isPublishing = false, error = failure.message ?: "Could not save signed highlight.")) }
            }
        }
    }

    fun failPendingHighlightSignature(message: String) {
        _uiState.update { it.copy(
            pendingHighlightSignRequest = null,
            highlightComposer = it.highlightComposer?.copy(isPublishing = false, error = message),
        ) }
    }

    fun retryPendingHighlights() {
        viewModelScope.launch { deliverPendingHighlights(force = true) }
    }

    private suspend fun deliverPendingHighlights(force: Boolean) {
        try {
            highlightDispatcher.syncPending(force)
            refreshHighlights()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            _uiState.update { it.copy(error = failure.message ?: "Could not sync pending highlights.") }
        }
    }

    private suspend fun refreshHighlights() {
        try {
            val entries = highlightOutbox.entries()
            var saved = highlightStore.all()
            for (entry in entries) {
                val local = saved.firstOrNull { it.id == entry.localHighlightId } ?: continue
                if (local.publishedEventId != entry.event.id) {
                    val comment = entry.event.tags.firstOrNull { it.firstOrNull() == "comment" }?.getOrNull(1).orEmpty()
                    highlightStore.markPublished(local.id, entry.event.id, comment)
                }
            }
            saved = highlightStore.all()
            _uiState.update { it.copy(
                highlights = saved,
                highlightDelivery = entries.associate { entry ->
                    entry.localHighlightId to entry.deliveryLabel
                },
                pendingHighlightCount = entries.count { entry -> !entry.isComplete },
            ) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            _uiState.update { it.copy(error = failure.message ?: "Could not load highlights.") }
        }
    }

    fun submitRatingReview() {
        val state = _uiState.value
        val composer = state.ratingComposer ?: return
        if (composer.isLoadingReview || composer.isPublishing || state.pendingRatingSignRequest != null) return
        val session = state.signerSession
        val stars = composer.selectedStars
        if (session == null || stars == null) {
            _uiState.update { it.copy(ratingComposer = composer.copy(error = if (session == null) "Log in with an Android signer before publishing a review." else "Select a star rating first.")) }
            return
        }
        val nowSeconds = System.currentTimeMillis() / 1_000
        if (composer.previousCreatedAt?.let { it > nowSeconds } == true) {
            _uiState.update { it.copy(ratingComposer = composer.copy(error = "This review is dated ahead of your device clock. Check the clock before editing.")) }
            return
        }
        val normalizedRating = if (composer.editingEventId != null && !composer.hasChangedStars)
            composer.originalNormalizedRating ?: stars / 5.0
        else stars / 5.0
        _uiState.update { it.copy(ratingComposer = composer.copy(isPublishing = true, error = null)) }
        viewModelScope.launch {
            // Nostr revisions use second-resolution timestamps. Wait for the next real second
            // if the existing event was signed in this one; never invent a future timestamp.
            if (composer.previousCreatedAt == nowSeconds) {
                val untilNextSecond = (nowSeconds + 1) * 1_000 - System.currentTimeMillis()
                if (untilNextSecond > 0) delay(untilNextSecond + 1)
            }
            if (_uiState.value.signerSession != session || _uiState.value.ratingComposer?.isPublishing != true) return@launch
            val createdAt = System.currentTimeMillis() / 1_000
            if (composer.previousCreatedAt?.let { createdAt <= it } == true) {
                _uiState.update { it.copy(ratingComposer = it.ratingComposer?.copy(isPublishing = false, error = "Your device clock has not advanced past this review yet. Try again shortly.")) }
                return@launch
            }
            runCatching {
                relaySync.buildRatingDraft(
                    session.pubkey,
                    composer.book.coordinate,
                    normalizedRating,
                    composer.opinion,
                    createdAt = createdAt,
                    entityType = composer.book.type,
                    targetId = composer.editingDTag,
                )
            }.onSuccess { draft ->
                _uiState.update { current ->
                    if (current.signerSession != session || current.ratingComposer?.isPublishing != true) current
                    else current.copy(pendingRatingSignRequest = PendingRatingSignRequest(UUID.randomUUID().toString(), session, relaySync.unsignedRatingJson(draft), draft))
                }
            }.onFailure { failure ->
                _uiState.update { it.copy(ratingComposer = it.ratingComposer?.copy(isPublishing = false, error = failure.message ?: "Could not prepare rating.")) }
            }
        }
    }

    fun completeRatingSignature(requestId: String?, signedEventJson: String) {
        val request = _uiState.value.pendingRatingSignRequest
        if (request == null || request.id != requestId) return
        viewModelScope.launch {
            runCatching {
                require(_uiState.value.signerSession == request.session && _uiState.value.pendingRatingSignRequest?.id == request.id) {
                    "Account changed. Publish again with the selected account."
                }
                val event = relaySync.decodeSignedRating(signedEventJson, request.draft)
                require(_uiState.value.signerSession == request.session && _uiState.value.pendingRatingSignRequest?.id == request.id) {
                    "Account changed. Publish again with the selected account."
                }
                reviewOutboxDispatcher.enqueue(event, request.draft.publicationAuthorPubkey)
            }.onSuccess { entry ->
                latestSavedReviewId = entry.event.id
                _uiState.update {
                    it.copy(
                        pendingRatingSignRequest = null,
                        ratingComposer = null,
                        latestReviewDelivery = entry.deliveryLabel(),
                        syncMessage = entry.deliveryLabel(),
                    )
                }
                _uiState.value.ratingsPage?.book?.takeIf { it.coordinate == request.draft.publicationCoordinate }?.let(::showRatings)
                launch {
                    runCatching { reviewOutboxDispatcher.deliverSaved(entry) }
                        .onSuccess { delivered ->
                            if (latestSavedReviewId == delivered.event.id) {
                                _uiState.update { it.copy(latestReviewDelivery = delivered.deliveryLabel(), syncMessage = delivered.deliveryLabel()) }
                            }
                        }
                        .onFailure {
                            if (latestSavedReviewId == entry.event.id) {
                                _uiState.update { it.copy(latestReviewDelivery = "Review saved locally; delivery needs retry.", syncMessage = "Review saved locally; delivery needs retry.") }
                            }
                        }
                }
            }.onFailure { failure ->
                _uiState.update {
                    it.copy(
                        pendingRatingSignRequest = null,
                        ratingComposer = it.ratingComposer?.copy(
                            isPublishing = false,
                            error = failure.message ?: "Could not save review locally.",
                        ),
                    )
                }
            }
        }
    }
    fun failPendingRatingSignature(message: String) { _uiState.update { it.copy(pendingRatingSignRequest = null, ratingComposer = it.ratingComposer?.copy(isPublishing = false, error = message)) } }
    fun broadcastBookToLocalRelay(book: BookSummary) {
        dismissBookActions()
        val relayUrl = _uiState.value.localRelayUrl
        if (relayUrl == null) {
            _uiState.update { it.copy(error = "Configure a local relay in Settings first.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBroadcastingBook = true, error = null) }
            try {
                val result = repository.getBookBroadcastResult(book)
                val events = result.events
                var accepted = 0
                events.forEach { event ->
                    if (relaySync.publishToRelay(event, relayUrl).acceptedRelays > 0) accepted++
                }
                val suffix = if (result.complete) "." else "; publication incomplete (${result.diagnosticCount} unavailable or limited branches/events)."
                _uiState.update {
                    it.copy(
                        isBroadcastingBook = false,
                        syncMessage = "Broadcast $accepted of ${events.size} queued events to the local relay$suffix",
                    )
                }
            } catch (failure: CancellationException) {
                _uiState.update { it.copy(isBroadcastingBook = false) }
                throw failure
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        isBroadcastingBook = false,
                        error = failure.message ?: "Could not broadcast this book to the local relay.",
                    )
                }
            }
        }
    }
    fun dismissSyncMessage(message: String) {
        _uiState.update { state ->
            if (state.syncMessage == message) {
                state.copy(syncMessage = null)
            } else {
                state
            }
        }
    }

    fun completeExternalSignerLogin(session: NostrSignerSession) {
        viewModelScope.launch {
            try {
                relaySync.signIn(session)
                syncRemoteDirectory(session.pubkey, announceEmpty = true)
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        isSyncingDirectory = false,
                        error = failure.message ?: "Could not sign in with the Android signer.",
                        syncMessage = null,
                    )
                }
            }
        }
    }

    fun reportExternalSignerFailure(message: String) {
        relaySync.failPendingNostrAuthSignature(null, message)
        _uiState.update {
            it.copy(
                error = message,
                syncMessage = null,
                pendingDirectorySignRequest = null,
                isPublishingDirectory = false,
            )
        }
    }

    fun completeNostrAuthSignature(requestId: String?, signedEventJson: String) {
        relaySync.completeNostrAuthSignature(requestId, signedEventJson)
    }

    fun failPendingNostrAuthSignature(requestId: String?, message: String) {
        relaySync.failPendingNostrAuthSignature(requestId, message)
    }

    /** Pulls the newest shared directory without replacing any local books. */
    fun syncFromRelays() {
        val session = _uiState.value.signerSession
        if (session == null) {
            _uiState.update { it.copy(error = "Log in with an Android signer first.") }
            return
        }

        viewModelScope.launch {
            syncRemoteDirectory(session.pubkey, announceEmpty = true)
        }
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

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPublishingDirectory = true,
                    error = null,
                    syncMessage = null,
                )
            }
            try {
                val draft = relaySync.buildDirectoryDraft(
                    pubkey = session.pubkey,
                    tags = localBookshelf.directoryTags.value,
                )
                _uiState.update {
                    it.copy(
                        pendingDirectorySignRequest = PendingDirectorySignRequest(
                            id = UUID.randomUUID().toString(),
                            session = session,
                            unsignedEventJson = relaySync.unsignedDirectoryJson(draft),
                            createdAt = draft.createdAt,
                            kind = draft.kind,
                            content = draft.content,
                            tags = draft.tags,
                        ),
                        isPublishingDirectory = true,
                        syncMessage = "Review the local bookshelf sync in your signer.",
                    )
                }
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        isPublishingDirectory = false,
                        error = failure.message ?: "Could not prepare the local bookshelf for sync.",
                    )
                }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            relaySync.signOut()
            _uiState.update {
                it.copy(
                    syncMessage = "Signed out. My Books remains saved on this device.",
                    error = null,
                    pendingDirectorySignRequest = null,
                    isPublishingDirectory = false,
                    isSyncingDirectory = false,
                )
            }
        }
    }

    fun toggleSaved(book: BookSummary) = changeSaved(book, ensureSaved = false)

    fun saveAndOpenBook(book: BookSummary) = changeSaved(book, ensureSaved = true)

    private fun changeSaved(book: BookSummary, ensureSaved: Boolean) {
        if (ensureSaved && localBookshelf.isSaved(book.coordinate)) {
            openBook(book)
            return
        }
        val state = _uiState.value
        val session = state.signerSession

        if (
            session != null &&
            (state.pendingDirectorySignRequest != null || state.pendingNostrAuthSignRequest != null || state.isPublishingDirectory)
        ) {
            _uiState.update { it.copy(error = "Finish the current signer request first.") }
            return
        }

        _uiState.update {
            it.copy(
                isPublishingDirectory = session != null,
                error = null,
                syncMessage = null,
            )
        }
        viewModelScope.launch {
            try {
                val change = if (ensureSaved) localBookshelf.ensureSaved(book) else localBookshelf.toggle(book)
                if (ensureSaved) openBook(book)
                if (change == null) {
                    _uiState.update { it.copy(isPublishingDirectory = false) }
                    return@launch
                }
                if (change.isSaved) {
                    _uiState.value.selectedBook?.takeIf { it.summary.coordinate == book.coordinate }?.let { readerContent.cacheOpenedBook(it) }
                }
                if (session == null) {
                    _uiState.update {
                        it.copy(
                            syncMessage = if (change.isSaved) {
                                "Saved to My Books on this device."
                            } else {
                                "Removed from My Books on this device."
                            },
                        )
                    }
                    return@launch
                }

                val activePubkey = _uiState.value.signerSession?.pubkey
                if (!activePubkey.equals(session.pubkey, ignoreCase = true)) {
                    _uiState.update {
                        it.copy(
                            isPublishingDirectory = false,
                            syncMessage = "Bookshelf change saved on this device.",
                        )
                    }
                    return@launch
                }

                val draft = relaySync.buildDirectoryDraft(
                    pubkey = session.pubkey,
                    tags = change.tags,
                )
                val request = PendingDirectorySignRequest(
                    id = UUID.randomUUID().toString(),
                    session = session,
                    unsignedEventJson = relaySync.unsignedDirectoryJson(draft),
                    createdAt = draft.createdAt,
                    kind = draft.kind,
                    content = draft.content,
                    tags = draft.tags,
                    fallbackBooks = listOf(book),
                )
                _uiState.update {
                    it.copy(
                        pendingDirectorySignRequest = request,
                        isPublishingDirectory = true,
                        error = null,
                        syncMessage = "Saved locally. Review sharing in your signer.",
                    )
                }
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        isPublishingDirectory = false,
                        error = failure.message ?: "Could not update My Books.",
                    )
                }
            }
        }
    }

    fun completeDirectorySignature(requestId: String?, signedEventJson: String) {
        viewModelScope.launch {
            val pending = _uiState.value.pendingDirectorySignRequest ?: return@launch
            if (requestId != null && requestId != pending.id) {
                _uiState.update {
                    it.copy(
                        pendingDirectorySignRequest = null,
                        isPublishingDirectory = false,
                        error = "Signer returned an unexpected request id.",
                        syncMessage = "Local bookshelf remains saved on this device.",
                    )
                }
                return@launch
            }

            try {
                val event = relaySync.decodeSignedDirectory(signedEventJson)
                require(event.pubkey.equals(pending.session.pubkey, ignoreCase = true)) {
                    "Signer returned an event for a different account."
                }
                require(hasExpectedEditableDirectoryTags(event.tags, pending.tags)) {
                    "Signer changed the collection tags."
                }

                check(event.kind == pending.kind && event.content == pending.content && event.createdAt == pending.createdAt)
                val report = relaySync.publishDirectory(event)
                val applied =
                    if (pending.fallbackBooks.isEmpty()) {
                        DirectoryApplyResult(
                            referenceCount = BookshelfDirectoryRules.extractBookReferences(localBookshelf.directoryTags.value).size,
                            warning = null,
                        )
                    } else {
                        applyDirectoryTags(event.tags, fallbackBooks = pending.fallbackBooks)
                    }
                val publishMessage =
                    if (report.acceptedRelays > 0) {
                        val failedRelayDetail = report.failureMessage()
                            .takeIf { report.acceptedRelays < report.attemptedRelays }
                            ?.let { " Failed relays: $it" }
                            .orEmpty()
                        "Shared ${applied.referenceCount} bookshelf items with ${report.acceptedRelays}/${report.attemptedRelays} relays.$failedRelayDetail"
                    } else {
                        "Bookshelf saved locally, but no relay accepted it yet."
                    }

                _uiState.update {
                    it.copy(
                        pendingDirectorySignRequest = null,
                        isPublishingDirectory = false,
                        syncMessage = applied.warning ?: publishMessage,
                        error = if (report.acceptedRelays > 0) null else report.failureMessage(),
                    )
                }
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        pendingDirectorySignRequest = null,
                        isPublishingDirectory = false,
                        error = failure.message ?: "Could not share bookshelf update.",
                        syncMessage = "Local bookshelf remains saved on this device.",
                    )
                }
            }
        }
    }

    fun failPendingDirectorySignature(message: String) {
        _uiState.update {
            it.copy(
                pendingDirectorySignRequest = null,
                isPublishingDirectory = false,
                error = message,
                syncMessage = "Local bookshelf remains saved on this device.",
            )
        }
    }

    fun readerInitiallyPositioned(book: BookDetail, chapterIndex: Int, scrollOffsetPx: Int) {
        // The coordinated observation records the resolved location after positioning.
        if (_uiState.value.selectedBook?.summary?.coordinate == book.summary.coordinate) {
            _uiState.update { it.copy(readerInitialChapterIndex = null) }
        }
    }

    internal fun observeReaderProgress(readerSessionId: String, book: BookDetail, observation: ReaderObservation, persist: Boolean) {
        // Disposal after leaving the reader can flush while selectedBook is already null.
        // A different open request must never accept this reader's late callbacks.
        if (_uiState.value.readerOpenRequestId != readerSessionId) return
        val existing = readerSettings.progress.value[book.summary.coordinate]
        val finished = readingState.state.value.finished.firstOrNull { it.bookCoordinate == book.summary.coordinate }
        // Nostr completion times can be logical seconds slightly ahead of wall time.
        // Actual movement away from completion still starts a local reread immediately.
        if (finished != null && observation.readingActivity && !observation.reachedEnd &&
            (existing?.currentChapterIndex != observation.chapterIndex || existing.chapterScrollOffsetPx != observation.scrollOffsetPx ||
                existing.readerEntryKey != observation.readerEntryKey || existing.readerEntryScrollOffsetPx != observation.readerEntryScrollOffsetPx) &&
            (existing?.readingCycleStartedAtMillis ?: 0L) < localReadingCycleTime(0L, finished.finishedAt)
        ) {
            readerSettings.markReadingCycle(book, readingCycleStartMillis(book.summary.coordinate))
        }
        readerSettings.recordProgress(
            book, observation.chapterIndex, observation.scrollOffsetPx,
            reachedEnd = observation.reachedEnd,
            readingActivity = observation.readingActivity,
            persist = persist,
            readerEntryKey = observation.readerEntryKey,
            readerEntryScrollOffsetPx = observation.readerEntryScrollOffsetPx,
        )
        val ticket = readerTrackingGate.sectionChanged(readerSessionId, observation.trackingChapterIndex) ?: return
        coordinatedReadingAction(ticket) {
            if (_uiState.value.readerOpenRequestId == readerSessionId) {
                readingState.advance(book, observation.trackingChapterIndex ?: return@coordinatedReadingAction)
            }
        }
    }

    fun markOnboardingTipSeen(tip: OnboardingTip) {
        onboardingTips.markSeen(tip)
    }

    fun setReaderFontSize(fontSizeSp: Float) {
        readerSettings.setFontSizeSp(fontSizeSp)
    }

    fun setReaderLineHeight(lineHeightMultiplier: Float) {
        readerSettings.setLineHeightMultiplier(lineHeightMultiplier)
    }

    fun setReaderTheme(theme: ReaderTheme) {
        readerSettings.setTheme(theme)
    }

    fun setReaderParagraphAlignment(alignment: ParagraphAlignment) {
        readerSettings.setParagraphAlignment(alignment)
    }

    private fun refreshCommunityShelves() {
        if (!discoverySettingsStore.settings.value.loadCommunityShelves) return
        val online = connectivity.isOnline
        if (communityJob?.isActive == true) {
            if (!online || communityLoadingOnline) return
            communityJob?.cancel()
        }
        communityLoadingOnline = online
        val generation = ++communityGeneration
        communityJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingCommunityShelves = true, communityShelfMessage = null) }
            try {
                val result = communityShelfRepository.load(online) { cached ->
                    withContext(Dispatchers.Main.immediate) {
                        _uiState.update { if (communityGeneration == generation) it.copy(communityShelves = cached) else it }
                    }
                }
                val shelves = result.shelves
                _uiState.update { if (communityGeneration == generation) it.copy(communityShelves = shelves, isLoadingCommunityShelves = false, communityShelfMessage = if (online && shelves.isEmpty()) "No community bookshelves found on these relays." else null) else it }
                coroutineScope {
                    shelves.map { it.pubkey }.distinct().chunked(4).forEach { batch ->
                        batch.map { pubkey -> async {
                            suspend fun loadName(refresh: Boolean) {
                                val profile = try {
                                    if (refresh) nostrProfiles.refreshProfile(pubkey) else nostrProfiles.cachedProfile(pubkey)
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (_: Exception) { null }
                                profile?.preferredName?.takeIf { it.isNotBlank() }?.let { name ->
                                    _uiState.update { state ->
                                        if (communityGeneration != generation) state else state.copy(
                                            communityShelves = state.communityShelves.map { if (it.pubkey == pubkey) it.copy(authorName = name) else it },
                                            openCommunityShelf = state.openCommunityShelf?.let { if (it.pubkey == pubkey) it.copy(authorName = name) else it },
                                        )
                                    }
                                }
                            }
                            loadName(false)
                            if (pubkey in result.refreshAuthors && connectivity.isOnline) loadName(true)
                        } }.awaitAll()
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                _uiState.update { if (communityGeneration == generation) it.copy(isLoadingCommunityShelves = false, communityShelfMessage = "Could not load community bookshelves.") else it }
            }
        }
    }

    private fun refreshCuratedShelves() {
        if (!discoverySettingsStore.settings.value.showDefaultShelves) return
        if (_uiState.value.isLoadingShelves) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingShelves = true, shelfMessage = null) }
            try {
                val cached = curatedShelfRepository.loadCached()
                _uiState.update {
                    it.copy(
                        curatedShelves = cached.shelves,
                        isLoadingShelves = cached.needsRefresh,
                    )
                }
                if (!cached.needsRefresh) {
                    return@launch
                }

                val refreshed = curatedShelfRepository.refresh()
                _uiState.update {
                    it.copy(
                        curatedShelves = refreshed.shelves,
                        isLoadingShelves = false,
                        shelfMessage = refreshed.error,
                    )
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _uiState.update {
                    it.copy(
                        isLoadingShelves = false,
                        shelfMessage = failure.message ?: "Could not load shelves.",
                    )
                }
            }
        }
    }

    private suspend fun loadNostrProfile(pubkey: String) {
        nostrProfiles.cachedProfile(pubkey)?.let { cached ->
            updateNostrProfile(pubkey, cached)
        }

        runCatching { nostrProfiles.refreshProfile(pubkey) }
            .getOrNull()
            ?.let { refreshed -> updateNostrProfile(pubkey, refreshed) }
    }

    private fun updateNostrProfile(pubkey: String, profile: NostrProfile) {
        _uiState.update { state ->
            if (state.signerSession?.pubkey.equals(pubkey, ignoreCase = true)) {
                state.copy(nostrProfile = profile)
            } else {
                state
            }
        }
    }

    private suspend fun syncRemoteDirectory(pubkey: String, announceEmpty: Boolean) {
        _uiState.update {
            it.copy(
                isSyncingDirectory = true,
                error = null,
                syncMessage = null,
            )
        }

        try {
            val event = relaySync.fetchLatestDirectory(pubkey)
            if (event == null) {
                _uiState.update {
                    it.copy(
                        isSyncingDirectory = false,
                        syncMessage = if (announceEmpty) {
                            "No shared bookshelf found. Local books are unchanged."
                        } else {
                            null
                        },
                    )
                }
                return
            }

            val applied = applyDirectoryTags(event.tags)
            _uiState.update {
                it.copy(
                    isSyncingDirectory = false,
                    error = applied.warning,
                    syncMessage = "Merged ${applied.referenceCount} bookshelf items with this device.",
                )
            }
        } catch (failure: Throwable) {
            _uiState.update {
                it.copy(
                    isSyncingDirectory = false,
                    error = failure.message ?: "Could not sync bookshelf.",
                    syncMessage = null,
                )
            }
        }
    }

    private suspend fun applyDirectoryTags(
        tags: List<List<String>>,
        fallbackBooks: List<BookSummary> = emptyList(),
    ): DirectoryApplyResult {
        val normalizedTags = BookshelfDirectoryRules.normalizeEditableTags(tags)
        val references = BookshelfDirectoryRules.extractBookReferences(normalizedTags)
        val resolvedBooks =
            runCatching {
                repository.getMyBooksForReferences(references)
            }

        val books =
            (resolvedBooks.getOrDefault(emptyList()) + fallbackBooks)
                .distinctBy(BookSummary::coordinate)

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

enum class BookshelfTab {
    Home,
    MyBooks,
    Audiobooks,
    Settings,
}

data class PendingDirectorySignRequest(
    val id: String,
    val session: NostrSignerSession,
    val unsignedEventJson: String,
    val createdAt: Long,
    val kind: Int,
    val content: String,
    val tags: List<List<String>>,
    val fallbackBooks: List<BookSummary> = emptyList(),
)

data class PendingRatingSignRequest(val id: String, val session: NostrSignerSession, val unsignedEventJson: String, val draft: RatingEventDraft)
data class PendingLabelSignRequest(val id: String, val session: NostrSignerSession, val unsignedEventJson: String, val draft: eu.decentnewsroom.bookshelf.data.labels.LabelEventDraft, val labelRevision: Long)

data class PendingHighlightSignRequest(
    val id: String,
    val session: NostrSignerSession,
    val unsignedEventJson: String,
    val draft: HighlightEventDraft,
    val highlightId: String,
)

data class HighlightComposerState(
    val highlight: ReaderHighlight,
    val comment: String = "",
    val isPublishing: Boolean = false,
    val error: String? = null,
    val requiresSignIn: Boolean = false,
)

data class BookshelfUiState(
    val pendingLabelSignRequest: PendingLabelSignRequest? = null,
    val readingState: ReadingState = ReadingState(),
    val pendingReadingSignRequest: ReadingSignRequest? = null,
    val inlineRatingComposer: Boolean = false,
    val inlineReviewCoordinate: String? = null,
    val isOnline: Boolean = false,
    val tab: BookshelfTab = BookshelfTab.Home,
    val discoverySettings: eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettings = eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettings(),
    val curatedShelves: List<CuratedShelf> = emptyList(),
    val communityShelves: List<eu.decentnewsroom.bookshelf.data.discovery.CommunityShelf> = emptyList(),
    val openCommunityShelf: eu.decentnewsroom.bookshelf.data.discovery.CommunityShelf? = null,
    val communityDetailBooks: List<BookSummary> = emptyList(),
    val communityDetailLoading: Boolean = false,
    val communityHintMessage: String? = null,
    val isLoadingCommunityShelves: Boolean = false,
    val communityShelfMessage: String? = null,
    val isLoadingShelves: Boolean = false,
    val shelfMessage: String? = null,
    val isSearchOpen: Boolean = false,
    val query: String = "",
    val searchBookContents: Boolean = false,
    val preferAudiobooks: Boolean = false,
    val isSearching: Boolean = false,
    val searchResults: List<BookSearchResult> = emptyList(),
    val searchMessage: String? = null,
    val savedBooks: List<BookSummary> = emptyList(),
    val savedCoordinates: Set<String> = emptySet(),
    val selectedBook: BookDetail? = null,
    val isRefreshingAudiobook: Boolean = false,
    val isRetryingAudiobookChapters: Boolean = false,
    val isLoadingChapterBatch: Boolean = false,
    val isDownloadingRemainingChapters: Boolean = false,
    val readerInitialChapterIndex: Int? = null,
    val readerOpenRequestId: String = "",
    val pendingBookUpdate: BookUpdateOffer? = null,
    val readingStateAccountPubkey: String? = null,
    val recommendationPage: BookRecommendationsState? = null,
    val bookActions: BookSummary? = null,
    val bookDetails: BookDetailsState? = null,
    val ratingsPage: RatingDetailsState? = null,
    val ratingComposer: RatingComposerState? = null,
    val highlights: List<ReaderHighlight> = emptyList(),
    val highlightComposer: HighlightComposerState? = null,
    val pendingHighlightSignRequest: PendingHighlightSignRequest? = null,
    val highlightDelivery: Map<String, String> = emptyMap(),
    val pendingHighlightCount: Int = 0,
    val isLoadingBook: Boolean = false,
    val loadingBook: BookSummary? = null,
    val error: String? = null,
    val syncState: BookshelfSyncState = BookshelfSyncState.NotConfigured,
    val signerSession: NostrSignerSession? = null,
    val nostrProfile: NostrProfile? = null,
    val syncMessage: String? = null,
    val isSyncingDirectory: Boolean = false,
    val isPublishingDirectory: Boolean = false,
    val pendingDirectorySignRequest: PendingDirectorySignRequest? = null,
    val pendingNostrAuthSignRequest: PendingNostrAuthSignRequest? = null,
    val pendingRatingSignRequest: PendingRatingSignRequest? = null,
    val readerPreferences: ReaderPreferences = ReaderPreferences(),
    val readingProgress: Map<String, ReadingProgress> = emptyMap(),
    val audiobookOpenedAt: Map<String, Long> = emptyMap(),
    val seenOnboardingTips: Set<OnboardingTip> = emptySet(),
    val localRelayUrl: String? = null,
    val isBroadcastingBook: Boolean = false,
    val latestReviewDelivery: String? = null,
)

data class BookUpdateOffer(val session: String, val original: BookDetail, val latestSummary: BookSummary)

data class BookDetailsState(
    val book: BookSummary,
    val publisher: NostrProfile? = null,
    val isLoadingPublisher: Boolean = true,
    val ratings: RatingSummaryUi = RatingSummaryUi(),
)

/** UI-only projection until the ratings repository is connected to this ViewModel. */
private const val MAX_CONCURRENT_REVIEWER_PROFILE_REFRESHES = 4
data class RatingSummaryUi(
    val averageStars: Double? = null,
    val normalizedAverage: Double? = null,
    val ratingCount: Int = 0,
    val isLoading: Boolean = true,
    val isStale: Boolean = false,
    val error: String? = null,
)

data class RatingReviewUi(
    val eventId: String,
    val reviewerPubkey: String,
    val stars: Double,
    val normalizedRating: Double = stars / 5.0,
    val createdAtMillis: Long,
    val opinion: String,
    val reviewerName: String? = null,
    val dTag: String? = null,
    val canEdit: Boolean = false,
)

data class RatingDistributionUi(
    val stars: Int,
    val count: Int,
)

data class RatingDetailsState(
    val book: BookSummary,
    val summary: RatingSummaryUi,
    val distribution: List<RatingDistributionUi> = emptyList(),
    val reviews: List<RatingReviewUi> = emptyList(),
    val isLoadingReviews: Boolean = true,
    val canLoadMoreReviews: Boolean = false,
)

data class RatingComposerState(
    val book: BookSummary,
    val selectedStars: Int? = null,
    val originalDisplayStars: Double? = null,
    val originalNormalizedRating: Double? = null,
    val hasChangedStars: Boolean = false,
    val opinion: String = "",
    val editingEventId: String? = null,
    val editingDTag: String? = null,
    val previousCreatedAt: Long? = null,
    val requiresSignIn: Boolean = false,
    val isLoadingReview: Boolean = false,
    val isPublishing: Boolean = false,
    val error: String? = null,
)
data class ContinueReadingBook(
    val book: BookSummary,
    val progress: ReadingProgress,
)

internal fun mostRecentlyOpenedSavedBook(
    savedBooks: List<BookSummary>,
    readingProgress: Map<String, ReadingProgress>,
    finishedCoordinates: Set<String> = emptySet(),
    rereadingCoordinates: Set<String> = emptySet(),
): ContinueReadingBook? =
    savedBooks
        .filter { it.coordinate !in finishedCoordinates || it.coordinate in rereadingCoordinates }
        .mapNotNull { book -> readingProgress[book.coordinate]?.let { ContinueReadingBook(book, it) } }
        .maxByOrNull { it.progress.updatedAtMillis }

/** Compares user-editable tags while allowing required publish-only metadata. */
internal fun hasExpectedEditableDirectoryTags(
    signedTags: List<List<String>>,
    expectedPublishedTags: List<List<String>>,
): Boolean =
    BookshelfDirectoryRules.normalizeEditableTags(signedTags) ==
        BookshelfDirectoryRules.normalizeEditableTags(expectedPublishedTags)

private data class DirectoryApplyResult(
    val referenceCount: Int,
    val warning: String?,
)

private fun ReviewOutboxEntry.deliveryLabel(): String = when {
    completedByUserAtMillis != null -> "Review marked as delivered."
    isComplete -> "Review delivered to configured relays."
    citrine == ReviewDeliveryState.ACCEPTED -> "Review saved locally and published to Citrine; remote relay sync is pending."
    lastFailure != null -> "Review saved locally; delivery needs retry."
    else -> "Review saved locally; syncing when a connection is available."
}
