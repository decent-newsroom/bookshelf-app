package eu.decentnewsroom.bookshelf.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.epub.EpubDerivativeCache
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloads
import eu.decentnewsroom.bookshelf.data.bookshelf.LocalBookshelfStore
import eu.decentnewsroom.bookshelf.data.connectivity.ValidatedInternetConnectivity
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationRepository
import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutbox
import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.mercury.ChapterSourceSettingsStore
import eu.decentnewsroom.bookshelf.data.mercury.ChapterRelayUrls
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfRelaySync
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState
import eu.decentnewsroom.bookshelf.data.nostr.LocalRelaySettingsStore
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingsRepository
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutbox
import eu.decentnewsroom.bookshelf.data.ratings.ReviewOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.reader.ParagraphAlignment
import eu.decentnewsroom.bookshelf.data.reader.ReaderFont
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.data.reader.ReaderTheme
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookCache
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCache
import eu.decentnewsroom.bookshelf.data.reading.ReadingStateRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal class SettingsViewModel(
    private val epubCache: EpubDerivativeCache,
    defaultRelays: List<String>,
    private val readerSettings: ReaderSettingsStore,
    private val discoverySettings: eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettingsStore,
    private val chapterSources: ChapterSourceSettingsStore,
    private val localRelay: LocalRelaySettingsStore,
    private val relaySync: BookshelfRelaySync,
    private val connectivity: ValidatedInternetConnectivity,
    private val bookshelf: LocalBookshelfStore,
    private val chapterCache: ChapterHtmlCache,
    private val offlineBookCache: OfflineBookCache,
    private val recommendations: BookRecommendationRepository,
    private val ratings: BookRatingsRepository,
    private val highlights: HighlightOutbox,
    private val highlightDispatcher: HighlightOutboxDispatcher,
    private val reviews: ReviewOutbox,
    private val reviewDispatcher: ReviewOutboxDispatcher,
    private val reading: ReadingStateRepository,
    private val audiobooks: AudiobookDownloads,
) : ViewModel() {
    private var statsJob: Job? = null

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            defaultRelays = defaultRelays,
            readerPreferences = readerSettings.readerPreferences.value,
            discoverySettings = discoverySettings.settings.value,
            chapterSources = chapterSources.relayUrls.value,
            localRelayUrl = localRelay.relayUrl.value,
            isOnline = connectivity.isOnline,
            savedBookCount = bookshelf.savedBooks.value.size,
            offlineBookAllowanceBytes = offlineBookCache.storageAllowanceBytes,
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
        viewModelScope.launch { connectivity.online.collect { value -> _uiState.update { it.copy(isOnline = value) }; refreshStats() } }
        viewModelScope.launch { bookshelf.savedBooks.collect { value -> _uiState.update { it.copy(savedBookCount = value.size) } } }
        viewModelScope.launch { relaySync.state.collect { value -> _uiState.update { it.copy(syncState = value, relayConfiguration = relaySync.relayConfiguration) } } }
        viewModelScope.launch { highlights.changes.collect { refreshHighlightDelivery() } }
        viewModelScope.launch {
            reviews.changes.collect {
                try {
                    val count = reviews.pendingCount()
                    _uiState.update { it.copy(pendingReviewCount = count) }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    _uiState.update { it.copy(message = failure.message ?: "Could not refresh pending reviews.") }
                }
            }
        }
        refreshStats()
    }

    fun setOfflineBookAllowanceMb(megabytes: Long) {
        if (megabytes < 0 || megabytes > Long.MAX_VALUE / (1024 * 1024)) return
        val bytes = megabytes * 1024 * 1024
        offlineBookCache.setStorageAllowanceBytes(bytes)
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

    fun setPublishLabels(enabled: Boolean) {
        val owner = relaySync.activeSession.value?.pubkey
        viewModelScope.launch {
            if (relaySync.activeSession.value?.pubkey != owner) return@launch
            try {
                check(reading.activeAccountPubkey == owner) { "Reading account is changing. Try again." }
                reading.setPublishLabels(enabled)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                _uiState.update { it.copy(message = failure.message ?: "Could not update label privacy.") }
            }
        }
    }

    fun setReadingPrivacy(
        readingDeviceOnly: Boolean? = null,
        finishedDeviceOnly: Boolean? = null,
        shareCoordinates: Set<String> = emptySet(),
    ) {
        val owner = relaySync.activeSession.value?.pubkey
        viewModelScope.launch {
            if (relaySync.activeSession.value?.pubkey != owner) return@launch
            try {
                check(reading.activeAccountPubkey == owner) { "Reading account is changing. Try again." }
                reading.setPrivacy(readingDeviceOnly, finishedDeviceOnly, shareCoordinates)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                _uiState.update { it.copy(message = failure.message ?: "Could not update reading privacy.") }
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

    fun retryPendingPublications() {
        if (_uiState.value.isRetrying || _uiState.value.isClearingPending) return
        _uiState.update { it.copy(isRetrying = true, message = null) }
        viewModelScope.launch {
            try {
                runCatching { highlightDispatcher.syncPending(force = true) }
                    .onFailure { failure -> if (failure is CancellationException) throw failure else _uiState.update { it.copy(message = failure.message) } }
                runCatching { reviewDispatcher.syncPending(force = true) }
                    .onFailure { failure -> if (failure is CancellationException) throw failure else _uiState.update { it.copy(message = failure.message) } }
                refreshStatsNow()
            } finally {
                _uiState.update { it.copy(isRetrying = false) }
            }
        }
    }

    fun clearPendingPublications() {
        if (_uiState.value.isRetrying || _uiState.value.isClearingPending) return
        statsJob?.cancel()
        _uiState.update { it.copy(isClearingPending = true, message = null) }
        viewModelScope.launch {
            val failures = mutableListOf<String>()
            try {
                try {
                    highlightDispatcher.clearPending()
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    failures += "highlights"
                }
                try {
                    reviewDispatcher.clearPending()
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    failures += "reviews"
                }
                refreshStatsNow()
                _uiState.update { state -> state.copy(message = listOfNotNull(
                    if (failures.isEmpty()) "Pending publications marked as delivered." else
                        "Could not clear pending ${failures.joinToString(" and ")}. Please try again.",
                    state.message,
                ).joinToString(" ")) }
            } finally {
                _uiState.update { it.copy(isClearingPending = false) }
            }
        }
    }

    fun refreshStats() {
        if (_uiState.value.isClearingCaches || _uiState.value.isClearingPending) return
        statsJob?.cancel()
        statsJob = viewModelScope.launch { refreshStatsNow() }
    }

    private suspend fun refreshStatsNow() {
        _uiState.update { it.copy(isRefreshingStats = true, message = null) }
        try {
            coroutineScope {
                val epub = async { epubCache.sizeBytes() }
                val chapter = async { chapterCache.stats() }
                val recommendation = async { recommendations.cacheStats() }
                val rating = async { ratings.cacheStats() }
                val offlineBooks = async { offlineBookCache.stats() }
                val audioDownloads = async { audiobooks.stats() }
                val pendingReviews = async { reviews.pendingCount() }
                _uiState.update {
                    it.copy(
                        epubCacheBytes = epub.await(),
                        chapterCacheStats = chapter.await(),
                        recommendationCacheStats = recommendation.await(),
                        ratingCacheStats = rating.await(),
                        offlineBookCacheStats = offlineBooks.await(),
                        audiobookDownloadStats = audioDownloads.await(),
                        pendingReviewCount = pendingReviews.await(),
                    )
                }
            }
            refreshHighlightDelivery()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            _uiState.update { it.copy(message = failure.message ?: "Could not refresh storage statistics.") }
        } finally {
            _uiState.update { it.copy(isRefreshingStats = false) }
        }
    }
    private suspend fun refreshHighlightDelivery() {
        try {
            val pending = highlights.pending()
            _uiState.update {
                it.copy(
                    pendingHighlightCount = pending.size,
                    pendingHighlightDetails = pending.map(::pendingHighlightDetail),
                )
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            _uiState.update { it.copy(message = failure.message ?: "Could not refresh pending highlights.") }
        }
    }

    fun clearSelectedCaches(selected: Set<CacheSelection>) {
        if (selected.isEmpty() || _uiState.value.isClearingCaches || _uiState.value.isRefreshingStats) return
        val targets = selected.toSet()
        _uiState.update { it.copy(isClearingCaches = true, message = null) }
        viewModelScope.launch {
            val failures = mutableListOf<String>()
            try {
                targets.forEach { cache ->
                    try {
                        when (cache) {
                            CacheSelection.Epub -> epubCache.clear()
                            CacheSelection.Chapters -> chapterCache.clear()
                            CacheSelection.Ratings -> ratings.clearCache()
                            CacheSelection.Recommendations -> recommendations.clearCache()
                            CacheSelection.OfflineBooks -> offlineBookCache.clear()
                            CacheSelection.Audiobooks -> audiobooks.clear()
                        }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        failures += cache.label
                    }
                }
                refreshStatsNow()
                _uiState.update { state ->
                    val result = when {
                        failures.isEmpty() -> "Selected caches cleared."
                        failures.size == targets.size -> "Could not clear: ${failures.joinToString()}. Please try again."
                        else -> "Could not clear: ${failures.joinToString()}. Other selected caches were cleared."
                    }
                    state.copy(message = listOfNotNull(result, state.message).joinToString(" "))
                }
            } finally {
                _uiState.update { it.copy(isClearingCaches = false) }
            }
        }
    }
}
