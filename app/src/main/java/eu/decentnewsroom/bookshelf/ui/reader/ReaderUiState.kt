package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.reader.hasReaderPublicationChanges
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary

internal data class BookUpdateOffer(val session: String, val original: BookDetail, val latestSummary: BookSummary)

internal enum class ReaderOperation { Batch, Download, RefreshPlaylist, RetryTracks, Update }

/**
 * Each open gets a new identity, even when reopening the same coordinate.
 * Foreground commands are serialized and take priority over background reads.
 */
internal data class ReaderUiState(
    val readerOpenRequestId: String = "",
    val loadingBook: BookSummary? = null,
    val selectedBook: BookDetail? = null,
    val readerInitialChapterIndex: Int? = null,
    val pendingBookUpdate: BookUpdateOffer? = null,
    val operation: ReaderOperation? = null,
) {
    val isLoadingBook get() = loadingBook != null
    val isRefreshingAudiobook get() = operation == ReaderOperation.RefreshPlaylist
    val isRetryingAudiobookChapters get() = operation == ReaderOperation.RetryTracks
    val isLoadingChapterBatch get() = operation == ReaderOperation.Batch
    val isDownloadingRemainingChapters get() = operation == ReaderOperation.Download

    /** Keep the ID for the final disposal observation but release all book content. */
    fun closed() = ReaderUiState(readerOpenRequestId)

    fun isOpening(session: String): Boolean = session == readerOpenRequestId && isLoadingBook

    fun acceptsProgress(session: String): Boolean =
        session.isNotBlank() && session == readerOpenRequestId && !isLoadingBook

    fun canApplyBackground(session: String, original: BookDetail): Boolean =
        session == readerOpenRequestId && selectedBook === original && operation == null && pendingBookUpdate == null

    /** A changed edition needs approval. Filling missing chapters can happen immediately. */
    fun afterRevisionCheck(session: String, cached: BookDetail, updated: BookDetail): ReaderUiState {
        if (!canApplyBackground(session, cached) || updated == cached) return this
        return if (hasReaderPublicationChanges(cached, updated)) {
            copy(pendingBookUpdate = BookUpdateOffer(session, cached, updated.summary))
        } else copy(selectedBook = updated)
    }
}
