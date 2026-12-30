package eu.decentnewsroom.bookshelf.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.connectivity.ValidatedInternetConnectivity
import eu.decentnewsroom.bookshelf.data.discovery.CommunityShelf
import eu.decentnewsroom.bookshelf.data.discovery.CommunityShelfRepository
import eu.decentnewsroom.bookshelf.data.discovery.CuratedShelf
import eu.decentnewsroom.bookshelf.data.discovery.CuratedShelfRepository
import eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettings
import eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettingsStore
import eu.decentnewsroom.bookshelf.data.discovery.PREVIEW_SIZE
import eu.decentnewsroom.bookshelf.data.discovery.orderedBooks
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfileSource
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeUiState(
    val discoverySettings: DiscoverySettings = DiscoverySettings(),
    val curatedShelves: List<CuratedShelf> = emptyList(),
    val communityShelves: List<CommunityShelf> = emptyList(),
    val openCommunityShelf: CommunityShelf? = null,
    val communityDetailBooks: List<BookSummary> = emptyList(),
    val communityDetailLoading: Boolean = false,
    val communityHintMessage: String? = null,
    val isLoadingCommunityShelves: Boolean = false,
    val communityShelfMessage: String? = null,
    val isLoadingShelves: Boolean = false,
    val shelfMessage: String? = null,
)

internal class HomeViewModel(
    private val discoverySettingsStore: DiscoverySettingsStore,
    private val curatedShelfRepository: CuratedShelfRepository,
    private val communityShelfRepository: CommunityShelfRepository,
    private val nostrProfiles: NostrProfileSource,
    private val connectivity: ValidatedInternetConnectivity,
    private val onCommunityDisabled: () -> Unit,
) : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState(discoverySettings = discoverySettingsStore.settings.value))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var curatedJob: Job? = null
    private var communityJob: Job? = null
    private var communityLoadingOnline = false
    private var communityGeneration = 0L
    private var communityDetailJob: Job? = null
    private var restoringOfflineShelf = false
    private var communityDetailGeneration = 0L

    init {
        viewModelScope.launch {
            var previous = discoverySettingsStore.settings.value
            discoverySettingsStore.settings.collect { settings ->
                _uiState.update { it.copy(discoverySettings = settings) }
                if (!settings.loadCommunityShelves) {
                    communityGeneration++
                    communityJob?.cancel()
                    communityJob = null
                    closeCommunityShelf()
                    onCommunityDisabled()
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
                if (!settings.showDefaultShelves) {
                    curatedJob?.cancel()
                    _uiState.update { it.copy(isLoadingShelves = false) }
                } else if (!previous.showDefaultShelves) refreshCuratedShelves()
                previous = settings
            }
        }
        viewModelScope.launch {
            connectivity.online.collect { online ->
                if (!online) {
                    curatedJob?.cancel()
                    _uiState.update { it.copy(isLoadingShelves = false) }
                    communityDetailGeneration++
                    communityDetailJob?.cancel()
                    communityDetailJob = null
                    _uiState.update { it.copy(communityDetailLoading = false) }
                    communityGeneration++
                    communityJob?.cancel()
                    communityJob = null
                    _uiState.update { it.copy(isLoadingCommunityShelves = false) }
                }
                refreshCuratedShelves()
                if (online || _uiState.value.communityShelves.isEmpty()) refreshCommunityShelves()
                if (online) retryCommunityShelf()
            }
        }
    }

    fun openCommunityShelf(shelf: CommunityShelf) {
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
        if (!discoverySettingsStore.settings.value.showDefaultShelves || curatedJob?.isActive == true) return
        curatedJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingShelves = true, shelfMessage = null) }
            try {
                val cached = curatedShelfRepository.loadCached()
                currentCoroutineContext().ensureActive()
                val refresh = cached.needsRefresh && connectivity.isOnline
                _uiState.update {
                    it.copy(
                        curatedShelves = cached.shelves,
                        isLoadingShelves = refresh,
                        shelfMessage = if (cached.needsRefresh && !refresh) "Offline. Connect to refresh shelves." else null,
                    )
                }
                if (!refresh) return@launch
                val refreshed = curatedShelfRepository.refresh()
                currentCoroutineContext().ensureActive()
                _uiState.update {
                    it.copy(curatedShelves = refreshed.shelves, isLoadingShelves = false, shelfMessage = refreshed.error)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update {
                    it.copy(isLoadingShelves = false, shelfMessage = failure.message ?: "Could not load shelves.")
                }
            }
        }
    }
}
