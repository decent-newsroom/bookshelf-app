package eu.decentnewsroom.bookshelf.ui.settings

import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloads
import eu.decentnewsroom.bookshelf.data.discovery.BookRecommendationRepository
import eu.decentnewsroom.bookshelf.data.epub.EpubDerivativeCache
import eu.decentnewsroom.bookshelf.data.ratings.BookRatingsRepository
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookCache
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Storage operations are confined to the caches listed in the confirmation dialog. */
internal class SettingsStorage(
    private val epub: EpubDerivativeCache,
    private val chapters: ChapterHtmlCache,
    private val offlineBooks: OfflineBookCache,
    private val recommendations: BookRecommendationRepository,
    private val ratings: BookRatingsRepository,
    private val audiobooks: AudiobookDownloads,
) {
    val allowanceBytes: Long get() = offlineBooks.storageAllowanceBytes

    fun setAllowanceMb(megabytes: Long): Long? {
        val bytes = allowanceBytesFor(megabytes) ?: return null
        offlineBooks.setStorageAllowanceBytes(bytes)
        return bytes
    }

    suspend fun stats(): StorageStats = coroutineScope {
        val epubSize = async { epub.sizeBytes() }
        val chapterStats = async { chapters.stats() }
        val recommendationStats = async { recommendations.cacheStats() }
        val ratingStats = async { ratings.cacheStats() }
        val offlineStats = async { offlineBooks.stats() }
        val downloadStats = async { audiobooks.stats() }
        StorageStats(
            epubCacheBytes = epubSize.await(),
            chapterCacheStats = chapterStats.await(),
            recommendationCacheStats = recommendationStats.await(),
            ratingCacheStats = ratingStats.await(),
            offlineBookCacheStats = offlineStats.await(),
            audiobookDownloadStats = downloadStats.await(),
        )
    }

    suspend fun clear(selected: Set<CacheSelection>): String = clearCaches(selected) { cache ->
        when (cache) {
            CacheSelection.Epub -> epub.clear()
            CacheSelection.Chapters -> chapters.clear()
            CacheSelection.Ratings -> ratings.clearCache()
            CacheSelection.Recommendations -> recommendations.clearCache()
            CacheSelection.OfflineBooks -> offlineBooks.clear()
            CacheSelection.Audiobooks -> audiobooks.clear()
        }
    }
}

private const val BYTES_PER_MB = 1024L * 1024L

internal fun allowanceBytesFor(megabytes: Long): Long? =
    if (megabytes in 0L..(Long.MAX_VALUE / BYTES_PER_MB)) megabytes * BYTES_PER_MB else null

/** Give each selected cache one attempt, even if a different cache failed to clear. */
internal suspend fun clearCaches(selected: Set<CacheSelection>, clear: suspend (CacheSelection) -> Unit): String {
    val failures = mutableListOf<String>()
    for (cache in selected) {
        try {
            clear(cache)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failures += cache.label
        }
    }
    return when {
        failures.isEmpty() -> "Selected caches cleared."
        failures.size == selected.size -> "Could not clear: ${failures.joinToString()}. Please try again."
        else -> "Could not clear: ${failures.joinToString()}. Other selected caches were cleared."
    }
}
