package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.reader.hasReaderPublicationChanges
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary

internal data class BookUpdateOffer(val session: String, val original: BookDetail, val latestSummary: BookSummary)

/** An update prompt pauses foreground commands and background loading until resolved. */
internal sealed interface ReaderOperation {
    data object Batch : ReaderOperation
    data object Download : ReaderOperation
    data object RefreshPlaylist : ReaderOperation
    data object RetryTracks : ReaderOperation
    data object Update : ReaderOperation
    data class UpdateAvailable(val latestSummary: BookSummary) : ReaderOperation
}

/** Each open gets a new identity, even when reopening the same coordinate. */
internal sealed class ReaderUiState {
    abstract val readerOpenRequestId: String
    open val loadingBook: BookSummary? get() = null
    open val selectedBook: BookDetail? get() = null
    open val readerInitialChapterIndex: Int? get() = null
    open val pendingBookUpdate: BookUpdateOffer? get() = null

    /** Only an already displayed reader can leave a final disposal observation behind. */
    data class Closed(override val readerOpenRequestId: String = "") : ReaderUiState()

    data class Opening(
        override val readerOpenRequestId: String,
        override val loadingBook: BookSummary,
    ) : ReaderUiState()

    data class Reading(
        override val readerOpenRequestId: String,
        override val selectedBook: BookDetail,
        override val readerInitialChapterIndex: Int? = null,
        val operation: ReaderOperation? = null,
    ) : ReaderUiState() {
        override val pendingBookUpdate = (operation as? ReaderOperation.UpdateAvailable)?.let {
            BookUpdateOffer(readerOpenRequestId, selectedBook, it.latestSummary)
        }
    }

    val isLoadingBook get() = this is Opening
    val isRefreshingAudiobook get() = this is Reading && operation == ReaderOperation.RefreshPlaylist
    val isRetryingAudiobookChapters get() = this is Reading && operation == ReaderOperation.RetryTracks
    val isLoadingChapterBatch get() = this is Reading && operation == ReaderOperation.Batch
    val isDownloadingRemainingChapters get() = this is Reading && operation == ReaderOperation.Download

    fun closed(): Closed = when (this) {
        is Closed -> this
        is Opening -> Closed()
        is Reading -> Closed(readerOpenRequestId)
    }

    /** Opening details interrupts work but retains an already visible reader and its target. */
    fun interrupted(): ReaderUiState = when (this) {
        is Closed -> this
        is Opening -> Closed()
        is Reading -> if (operation == null || pendingBookUpdate != null) this else copy(operation = null)
    }

    fun isOpening(session: String): Boolean = this is Opening && session == readerOpenRequestId

    fun acceptsProgress(session: String): Boolean =
        this !is Opening && session.isNotBlank() && session == readerOpenRequestId

    fun positioned(session: String, book: BookDetail): ReaderUiState =
        if (this is Reading && session == readerOpenRequestId && selectedBook.summary.coordinate == book.summary.coordinate) {
            copy(readerInitialChapterIndex = null)
        } else this

    fun canApplyBackground(session: String, original: BookDetail): Boolean =
        this is Reading && session == readerOpenRequestId && selectedBook === original && operation == null

    /** A changed edition needs approval. Filling missing chapters can happen immediately. */
    fun afterRevisionCheck(session: String, cached: BookDetail, updated: BookDetail): ReaderUiState {
        if (this !is Reading || !canApplyBackground(session, cached) || updated == cached) return this
        return if (hasReaderPublicationChanges(cached, updated)) {
            copy(operation = ReaderOperation.UpdateAvailable(updated.summary))
        } else copy(selectedBook = updated)
    }
}
