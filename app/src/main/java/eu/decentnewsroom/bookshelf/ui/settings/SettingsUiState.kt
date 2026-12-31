package eu.decentnewsroom.bookshelf.ui.settings

import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadStats
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationCacheStats
import eu.decentnewsroom.bookshelf.data.discovery.DiscoverySettings
import eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.RelayConfiguration
import eu.decentnewsroom.bookshelf.data.reader.ReaderPreferences
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookCacheStats
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCacheStats
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingCacheStats
import eu.decentnewsroom.bookshelf.data.reading.ReadingState

enum class CacheSelection(val label: String) {
    Chapters("Chapter formatting"),
    Ratings("Community ratings"),
    Recommendations("Book recommendations"),
    OfflineBooks("Offline reading"),
    Audiobooks("Audiobook downloads"),
    Epub("EPUB formatting"),
}

enum class PendingPublicationOperation { Idle, Retrying, Clearing }
enum class StorageOperation { Idle, Refreshing, Clearing }

data class StorageStats(
    val epubCacheBytes: Long = 0,
    val chapterCacheStats: ChapterHtmlCacheStats = ChapterHtmlCacheStats(),
    val recommendationCacheStats: BookRecommendationCacheStats = BookRecommendationCacheStats(),
    val ratingCacheStats: BookRatingCacheStats = BookRatingCacheStats(),
    val offlineBookCacheStats: OfflineBookCacheStats = OfflineBookCacheStats(),
    val audiobookDownloadStats: AudiobookDownloadStats = AudiobookDownloadStats(),
) {
    val totalBytes: Long get() = epubCacheBytes + chapterCacheStats.sizeBytes + ratingCacheStats.sizeBytes +
        offlineBookCacheStats.sizeBytes + recommendationCacheStats.sizeBytes + audiobookDownloadStats.sizeBytes
}

data class SettingsUiState(
    val readerPreferences: ReaderPreferences,
    val defaultRelays: List<String> = emptyList(),
    val discoverySettings: DiscoverySettings = DiscoverySettings(),
    val chapterSources: List<String> = emptyList(),
    val chapterSourcesError: String? = null,
    val localRelayUrl: String? = null,
    val localRelayError: String? = null,
    val isOnline: Boolean = false,
    val savedBookCount: Int = 0,
    val pendingHighlightDetails: List<String> = emptyList(),
    val hasPendingChapterDelivery: Boolean = false,
    val pendingReviewDetails: List<String> = emptyList(),
    val highlightReadError: String? = null,
    val reviewReadError: String? = null,
    val publicationMessage: String? = null,
    val privacyError: String? = null,
    val pendingOperation: PendingPublicationOperation = PendingPublicationOperation.Idle,
    val storage: StorageStats = StorageStats(),
    val offlineBookAllowanceBytes: Long = 1024L * 1024 * 1024,
    val storageOperation: StorageOperation = StorageOperation.Idle,
    val message: String? = null,
    val relayConfiguration: RelayConfiguration = RelayConfiguration(),
    val syncState: BookshelfSyncState = BookshelfSyncState.NotConfigured,
    val signerSession: NostrSignerSession? = null,
    val readingReady: Boolean = false,
    val readingState: ReadingState = ReadingState(),
) {
    val pendingHighlightCount get() = pendingHighlightDetails.size
    val pendingReviewCount get() = pendingReviewDetails.size
    val hasPendingPublications get() = pendingHighlightCount > 0 || pendingReviewCount > 0
    val canRetryPublications get() = hasPendingPublications && pendingOperation == PendingPublicationOperation.Idle &&
        (isOnline || localRelayUrl != null)
    val isRefreshingStats get() = storageOperation == StorageOperation.Refreshing
    val isClearingCaches get() = storageOperation == StorageOperation.Clearing
    val isRetrying get() = pendingOperation == PendingPublicationOperation.Retrying
    val isClearingPending get() = pendingOperation == PendingPublicationOperation.Clearing

    internal fun beginPublication(operation: PendingPublicationOperation): SettingsUiState? =
        if (pendingOperation == PendingPublicationOperation.Idle) copy(pendingOperation = operation, publicationMessage = null)
        else null

    internal fun beginStorage(operation: StorageOperation): SettingsUiState? = when {
        storageOperation != StorageOperation.Idle -> null
        operation == StorageOperation.Refreshing && isClearingPending -> null
        else -> copy(storageOperation = operation, message = null)
    }

    internal fun finishStorage(snapshot: StorageStats?, result: String?) = copy(
        storage = snapshot ?: storage,
        storageOperation = StorageOperation.Idle,
        message = when {
            result == null -> message
            message == null -> result
            else -> "$result $message"
        },
    )
}
