package eu.decentnewsroom.bookshelf.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettingsStore
import eu.decentnewsroom.bookshelf.data.mercury.ChapterRelayUrls
import eu.decentnewsroom.bookshelf.data.mercury.ChapterSourceSettingsStore
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.LocalRelaySettingsStore
import eu.decentnewsroom.bookshelf.data.reader.ParagraphAlignment
import eu.decentnewsroom.bookshelf.data.reader.ReaderFont
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.data.reader.ReaderTheme
import eu.decentnewsroom.bookshelf.data.reading.ReadingStateRepository
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SettingsViewModel(
    defaultRelays: List<String>,
    private val readerSettings: ReaderSettingsStore,
    private val discoverySettings: DiscoverySettingsStore,
    private val chapterSources: ChapterSourceSettingsStore,
    private val localRelay: LocalRelaySettingsStore,
    private val relaySync: BookshelfRelaySync,
    online: StateFlow<Boolean>,
    savedBooks: StateFlow<List<BookSummary>>,
    private val reading: ReadingStateRepository,
    private val storage: SettingsStorage,
    private val publications: SettingsPublications,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        SettingsUiState(
            defaultRelays = defaultRelays,
            readerPreferences = readerSettings.readerPreferences.value,
            discoverySettings = discoverySettings.settings.value,
            chapterSources = chapterSources.relayUrls.value,
            localRelayUrl = localRelay.relayUrl.value,
            isOnline = online.value,
            savedBookCount = savedBooks.value.size,
            offlineBookAllowanceBytes = storage.allowanceBytes,
            relayConfiguration = relaySync.relayConfiguration,
            syncState = relaySync.state.value,
        ),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { discoverySettings.settings.collect { value -> _uiState.update { it.copy(discoverySettings = value) } } }
        viewModelScope.launch { readerSettings.readerPreferences.collect { value -> _uiState.update { it.copy(readerPreferences = value) } } }
        viewModelScope.launch { chapterSources.relayUrls.collect { value -> _uiState.update { it.copy(chapterSources = value, chapterSourcesError = null) } } }
        viewModelScope.launch { localRelay.relayUrl.collect { value -> _uiState.update { it.copy(localRelayUrl = value, relayConfiguration = relaySync.relayConfiguration, localRelayError = null) } } }
        viewModelScope.launch {
            online.collect { value ->
                // The route requests the initial scan. Only subsequent connectivity changes need another.
                if (value != _uiState.value.isOnline) {
                    _uiState.update { it.copy(isOnline = value) }
                    refreshStats()
                }
            }
        }
        viewModelScope.launch { savedBooks.collect { value -> _uiState.update { it.copy(savedBookCount = value.size) } } }
        viewModelScope.launch { relaySync.state.collect { value -> _uiState.update { it.copy(syncState = value, relayConfiguration = relaySync.relayConfiguration) } } }
        viewModelScope.launch {
            relaySync.activeSession.collect { _uiState.update { it.copy(privacyError = null) } }
        }
        viewModelScope.launch {
            publications.highlightDetails.collect { result ->
                _uiState.update { state ->
                    result.fold(
                        onSuccess = {
                            state.copy(
                                pendingHighlightDetails = it.details,
                                hasPendingChapterDelivery = it.includesChapter,
                                highlightReadError = null,
                            )
                        },
                        onFailure = {
                            state.copy(
                                pendingHighlightDetails = emptyList(),
                                hasPendingChapterDelivery = false,
                                highlightReadError = it.message ?: "Could not refresh pending highlights.",
                            )
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            publications.reviewDetails.collect { result ->
                _uiState.update { state ->
                    result.fold(
                        onSuccess = { state.copy(pendingReviewDetails = it, reviewReadError = null) },
                        onFailure = {
                            state.copy(
                                pendingReviewDetails = emptyList(),
                                reviewReadError = it.message ?: "Could not refresh pending reviews.",
                            )
                        },
                    )
                }
            }
        }
    }

    fun setOfflineBookAllowanceMb(megabytes: Long) {
        val bytes = storage.setAllowanceMb(megabytes) ?: return
        _uiState.update { it.copy(offlineBookAllowanceBytes = bytes, message = "Offline reading allowance updated.") }
    }

    fun setShowDefaultShelves(value: Boolean) = discoverySettings.setShowDefaultShelves(value)
    fun setLoadCommunityShelves(value: Boolean) = discoverySettings.setLoadCommunityShelves(value)
    fun setFollowRelayHints(value: Boolean) = discoverySettings.setFollowRelayHints(value)

    fun setFontSize(fontSizeSp: Float) = readerSettings.setFontSizeSp(fontSizeSp)
    fun setLineHeight(multiplier: Float) = readerSettings.setLineHeightMultiplier(multiplier)
    fun setTheme(theme: ReaderTheme) = readerSettings.setTheme(theme)
    fun setFont(font: ReaderFont) = readerSettings.setFontFamily(font)
    fun setParagraphAlignment(alignment: ParagraphAlignment) = readerSettings.setParagraphAlignment(alignment)

    fun setPublishLabels(enabled: Boolean) = updatePrivacy("Could not update label privacy.") {
        reading.setPublishLabels(enabled)
    }

    fun setReadingPrivacy(
        readingDeviceOnly: Boolean? = null,
        finishedDeviceOnly: Boolean? = null,
        shareCoordinates: Set<String> = emptySet(),
    ) = updatePrivacy("Could not update reading privacy.") {
        reading.setPrivacy(readingDeviceOnly, finishedDeviceOnly, shareCoordinates)
    }

    private fun updatePrivacy(fallback: String, action: suspend () -> Unit) {
        val session = relaySync.activeSession.value ?: return
        viewModelScope.launch {
            if (relaySync.activeSession.value != session) return@launch
            _uiState.update { it.copy(privacyError = null) }
            try {
                check(reading.activeAccountPubkey == session.pubkey) { "Reading account is changing. Try again." }
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                if (relaySync.activeSession.value == session) {
                    _uiState.update { it.copy(privacyError = failure.message ?: fallback) }
                }
            }
        }
    }

    fun addChapterSource(rawUrl: String) {
        runCatching { ChapterSourceList.add(chapterSources.relayUrls.value, rawUrl) }
            .onSuccess(::updateChapterSources)
            .onFailure(::setChapterError)
    }

    fun removeChapterSource(url: String) {
        runCatching { ChapterSourceList.remove(chapterSources.relayUrls.value, url) }
            .onSuccess(::updateChapterSources)
            .onFailure(::setChapterError)
    }

    fun restoreChapterSources() = updateChapterSources(ChapterSourceList.defaults())

    private fun updateChapterSources(urls: Iterable<String>) {
        runCatching { ChapterRelayUrls.normalize(urls).joinToString("\n") }
            .onSuccess { normalized -> runCatching { chapterSources.setRelayUrls(normalized) }.onFailure(::setChapterError) }
            .onFailure(::setChapterError)
    }

    private fun setChapterError(error: Throwable) { _uiState.update { it.copy(chapterSourcesError = error.message ?: "Invalid chapter source.") } }

    fun setLocalRelay(rawUrl: String) {
        runCatching { localRelay.setRelayUrl(rawUrl) }
            .onFailure { _uiState.update { state -> state.copy(localRelayError = it.message ?: "Invalid local relay URL.") } }
    }

    fun removeLocalRelay() = localRelay.setRelayUrl("")

    fun retryPendingPublications() =
        runPublicationOperation(PendingPublicationOperation.Retrying, publications::retry)

    fun clearPendingPublications() =
        runPublicationOperation(PendingPublicationOperation.Clearing, publications::clearPending)

    private fun runPublicationOperation(operation: PendingPublicationOperation, action: suspend () -> String?) {
        _uiState.update { it.beginPublication(operation) ?: return }
        viewModelScope.launch {
            var result: String? = null
            try {
                result = action()
            } finally {
                _uiState.update {
                    it.copy(pendingOperation = PendingPublicationOperation.Idle, publicationMessage = result)
                }
            }
        }
    }

    fun refreshStats() = updateStorage(emptySet())

    fun clearSelectedCaches(selected: Set<CacheSelection>) {
        if (selected.isNotEmpty()) updateStorage(selected.toSet())
    }

    /** An in-flight scan satisfies duplicate requests. A clear always owns its subsequent scan. */
    private fun updateStorage(targets: Set<CacheSelection>) {
        val operation = if (targets.isEmpty()) StorageOperation.Refreshing else StorageOperation.Clearing
        _uiState.update { it.beginStorage(operation) ?: return }
        publications.retryFailedReads()
        viewModelScope.launch {
            var result: String? = null
            var snapshot: StorageStats? = null
            try {
                if (targets.isNotEmpty()) result = storage.clear(targets)
                snapshot = storage.stats()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                result = listOfNotNull(result, failure.message ?: "Could not refresh storage statistics.").joinToString(" ")
            } finally {
                _uiState.update { it.finishStorage(snapshot, result) }
            }
        }
    }
}
