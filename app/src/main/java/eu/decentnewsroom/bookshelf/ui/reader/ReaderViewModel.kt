package eu.decentnewsroom.bookshelf.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloads
import eu.decentnewsroom.bookshelf.data.bookshelf.LocalBookshelfStore
import eu.decentnewsroom.bookshelf.data.connectivity.ValidatedInternetConnectivity
import eu.decentnewsroom.bookshelf.data.mercury.BOOK_CHAPTER_BATCH_SIZE
import eu.decentnewsroom.bookshelf.data.mercury.MercuryApiException
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookUnavailableException
import eu.decentnewsroom.bookshelf.data.reader.ReaderContentCoordinator
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.data.reader.hasOlderChaptersThan
import eu.decentnewsroom.bookshelf.data.reading.ReadingStateRepository
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.playback.AudiobookPlayback
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Owns one Nostr text or audiobook opening. Navigation and service lifetimes belong to the host. */
internal class ReaderViewModel(
    private val repository: MercuryBookRepository,
    private val readerContent: ReaderContentCoordinator,
    private val localBookshelf: LocalBookshelfStore,
    private val readerSettings: ReaderSettingsStore,
    readingState: ReadingStateRepository,
    private val audiobookDownloads: AudiobookDownloads,
    val audiobookPlayback: AudiobookPlayback,
    private val connectivity: ValidatedInternetConnectivity,
    signerSession: StateFlow<NostrSignerSession?>,
    private val onMessage: (String) -> Unit,
    private val onOpenError: (String) -> Unit,
) : ViewModel() {
    private val state = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = state.asStateFlow()
    val audiobookDownloadState = audiobookDownloads.state

    private val progress = ReadingProgressCoordinator(
        viewModelScope, readerSettings, readingState, signerSession, uiState, onMessage,
    )
    private var foregroundJob: Job? = null
    private var backgroundJob: Job? = null

    init {
        viewModelScope.launch {
            connectivity.online.collect { online ->
                if (!online) backgroundJob?.cancel()
            }
        }
    }

    /** A details sheet can interrupt loading while leaving an already visible reader underneath. */
    fun cancelReaderWork() {
        foregroundJob?.cancel()
        backgroundJob?.cancel()
        state.value = state.value.copy(loadingBook = null, operation = null)
    }

    fun closeBook() {
        cancelReaderWork()
        // The next open can supersede disposal before Compose leaves this reader.
        if (state.value.selectedBook != null) readerSettings.flushProgress()
        state.value = state.value.closed()
    }

    /** Assign first so even an entirely cached open can hand its job to background loading. */
    private fun startForeground(action: suspend () -> Unit) {
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) { action() }
        foregroundJob = job
        job.start()
    }

    fun openBook(
        book: BookSummary,
        target: ReaderOpenTarget? = null,
        reportFailure: Boolean = false,
        refresh: Boolean = false,
        useAudioDownload: Boolean = false,
    ) {
        closeBook()
        if (!book.canOpen && !refresh && !useAudioDownload) {
            onOpenError(if (book.isAudiobook) "This audiobook has no chapters to open."
                else "This is a library card. Its full text is not available to read yet.")
            return
        }

        val session = UUID.randomUUID().toString()
        state.value = ReaderUiState(session, loadingBook = book)
        startForeground {
            try {
                val cached = if (refresh) null else cachedDetail(book, useAudioDownload)
                val detail = when {
                    refresh -> readerContent.refresh(book)
                    cached != null -> cached
                    useAudioDownload -> throw OfflineBookUnavailableException
                    book.isAudiobook -> openAudiobook(book)
                    else -> readerContent.open(book, localBookshelf.isSaved(book.coordinate))
                }
                currentCoroutineContext().ensureActive()
                if (refresh) localBookshelf.updateSavedSummary(detail.summary)
                currentCoroutineContext().ensureActive()
                if (!state.value.isOpening(session)) return@startForeground
                val targetIndex = target?.resolveChapterIndex(detail.chapters)
                val initial = if (detail.summary.isAudiobook) {
                    readerSettings.recordAudiobookOpened(detail.summary.coordinate)
                    targetIndex
                } else progress.initialIndex(detail, targetIndex, localBookshelf.isSaved(detail.summary.coordinate))
                state.value = ReaderUiState(session, selectedBook = detail, readerInitialChapterIndex = initial)
                when {
                    refresh -> onMessage(if (detail.summary.isAudiobook) "Playlist refreshed." else "Downloaded copy refreshed.")
                    target != null && targetIndex == null -> onMessage("The matching chapter is no longer available. Resuming this book.")
                }
                startBackground(session, cached, book)
            } catch (failure: Exception) {
                // A canceled opening must stay silent. A failed child request in an
                // otherwise active opening must still release its loading screen.
                currentCoroutineContext().ensureActive()
                if (!state.value.isOpening(session)) return@startForeground
                state.value = state.value.closed()
                val message = when (failure) {
                    is OfflineBookUnavailableException -> when {
                        book.isAudiobook || useAudioDownload -> "No offline playlist is available for this audiobook."
                        localBookshelf.isSaved(book.coordinate) -> "This book has not been downloaded for offline reading."
                        else -> "Connect to the internet to read this book."
                    }
                    is MercuryApiException -> if (refresh) "Could not refresh this book. Your existing download has been kept."
                        else "Could not load this book right now. Try again when you have an internet connection."
                    else -> if (refresh) "Could not refresh the full book. Try again; your downloaded copy remains available."
                        else "Could not open this book."
                }
                onOpenError(message)
                if (reportFailure) onMessage(message)
            }
        }
    }

    private suspend fun cachedDetail(book: BookSummary, useAudioDownload: Boolean): BookDetail? {
        if (book.isAudiobook) downloadedPlaylist(book)?.let { return it }
        if (useAudioDownload) return null
        return readerContent.cached(book, localBookshelf.isSaved(book.coordinate))
    }

    private suspend fun downloadedPlaylist(book: BookSummary): BookDetail? = try {
        audiobookDownloads.snapshot(book.coordinate)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun openAudiobook(book: BookSummary): BookDetail {
        // A download can finish while the reader snapshot is being checked.
        val downloaded = downloadedPlaylist(book)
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

    private fun startBackground(session: String, cached: BookDetail? = null, summary: BookSummary? = null) {
        if (!connectivity.isOnline || state.value.readerOpenRequestId != session) return
        backgroundJob?.cancel()
        val opening = foregroundJob
        backgroundJob = viewModelScope.launch {
            opening?.join()
            if (cached != null && summary != null) checkRevision(session, cached, summary)
            loadRemainingInBackground(session)
        }
    }

    private suspend fun checkRevision(session: String, cached: BookDetail, summary: BookSummary) {
        try {
            val updated = readerContent.refreshOpened(cached, summary)
            currentCoroutineContext().ensureActive()
            val current = state.value
            val next = current.afterRevisionCheck(session, cached, updated)
            if (next === current) return
            if (cached.summary.isAudiobook && next.selectedBook === updated) {
                audiobookPlayback.recoverPlaylist(cached, updated)
            }
            state.value = next
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed revision check must leave the local copy readable.
        }
    }

    private suspend fun loadRemainingInBackground(session: String) {
        var index = 0
        while (connectivity.isOnline) {
            foregroundJob?.takeIf { it.isActive }?.join()
            val current = state.value
            val detail = current.selectedBook ?: return
            if (!current.canApplyBackground(session, detail) || detail.summary.isAudiobook) return
            if (index >= detail.chapters.size) return
            val end = minOf(index + BOOK_CHAPTER_BATCH_SIZE, detail.chapters.size)
            if (detail.chapters.subList(index, end).any { it.isDeferred }) {
                val loaded = try {
                    readerContent.loadChapterBatch(detail, index, isSaved = false).detail
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return
                }
                currentCoroutineContext().ensureActive()
                // If a foreground operation won, re-evaluate this batch against the updated snapshot.
                if (!state.value.canApplyBackground(session, detail)) continue
                state.value = state.value.copy(selectedBook = loaded)
                readerContent.cacheOpenedBook(loaded)
            }
            index = end
        }
    }

    private data class BookChange(
        val detail: BookDetail,
        val message: String? = null,
        val initialChapter: Int? = null,
        val restartPlayer: Boolean = false,
        val recoverPlaylist: Boolean = false,
    )

    /** All commands operate on the exact edition the user was viewing when they tapped. */
    private fun changeBook(
        operation: ReaderOperation,
        failureMessage: String,
        action: suspend (BookDetail) -> BookChange,
    ) {
        val previous = state.value
        val detail = previous.selectedBook ?: return
        if (foregroundJob?.isActive == true || previous.operation != null || previous.pendingBookUpdate != null) return
        state.value = previous.copy(operation = operation)
        startForeground {
            try {
                val result = action(detail)
                currentCoroutineContext().ensureActive()
                val current = state.value
                if (current.readerOpenRequestId != previous.readerOpenRequestId || current.selectedBook !== detail) {
                    return@startForeground
                }
                state.value = if (result.restartPlayer) {
                    ReaderUiState(UUID.randomUUID().toString(), selectedBook = result.detail)
                } else current.copy(
                    selectedBook = result.detail,
                    readerInitialChapterIndex = if (operation == ReaderOperation.RetryTracks) result.initialChapter
                        else current.readerInitialChapterIndex,
                )
                if (result.recoverPlaylist) audiobookPlayback.recoverPlaylist(detail, result.detail)
                result.message?.let(onMessage)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                if (state.value.readerOpenRequestId == previous.readerOpenRequestId) onMessage(failureMessage)
            } finally {
                if (foregroundJob === currentCoroutineContext()[Job] &&
                    state.value.readerOpenRequestId == previous.readerOpenRequestId
                ) {
                    state.value = state.value.copy(operation = null)
                }
            }
        }
    }

    fun loadChapterBatch(index: Int) {
        val selected = state.value.selectedBook ?: return
        if (selected.summary.isAudiobook || index !in selected.chapters.indices) return
        if (!connectivity.isOnline) {
            onMessage("Connect to the internet to load more chapters.")
            return
        }
        changeBook(ReaderOperation.Batch, "Could not load these chapters. Try again.") { detail ->
            val saved = localBookshelf.isSaved(detail.summary.coordinate)
            val result = readerContent.loadChapterBatch(detail, index, saved)
            if (!saved) readerContent.cacheOpenedBook(result.detail)
            BookChange(result.detail, when {
                !result.saved -> "Chapters loaded, but could not be saved for offline reading."
                result.detail.chapters.getOrNull(index)?.available != true ->
                    "This chapter is unavailable. Try again when its relay is reachable."
                else -> null
            })
        }
    }

    fun retryBookOutline() {
        if (!connectivity.isOnline || state.value.selectedBook?.summary?.isAudiobook != false) return
        changeBook(ReaderOperation.Batch, "Could not reload contents.") { detail ->
            val saved = localBookshelf.isSaved(detail.summary.coordinate)
            val result = readerContent.retryOutline(detail, saved)
            if (!saved) readerContent.cacheOpenedBook(result.detail)
            BookChange(result.detail, when {
                !result.saved -> "Contents updated, but could not be saved for offline reading."
                !result.detail.summary.sectionStreamKnown -> "Some parts are still unavailable. Try again when their relays are reachable."
                else -> "Contents updated."
            })
        }
    }

    fun downloadRemainingChapters() {
        val selected = state.value.selectedBook ?: return
        if (!connectivity.isOnline || selected.summary.isAudiobook || !localBookshelf.isSaved(selected.summary.coordinate)) return
        changeBook(ReaderOperation.Download, "Download stopped. Earlier downloaded sections were kept; check your connection and storage.") { detail ->
            val result = readerContent.downloadRemainingChapters(detail)
            BookChange(result.detail, when {
                !result.structureComplete -> "Downloaded available sections. Some parts of the contents are unresolved."
                result.missing > 0 -> "Downloaded available sections; ${result.missing} could not be loaded."
                else -> "All sections downloaded for offline reading."
            })
        }
    }

    fun dismissBookUpdate() {
        state.value = state.value.copy(pendingBookUpdate = null)
        if (state.value.selectedBook?.summary?.isAudiobook == false) startBackground(state.value.readerOpenRequestId)
    }

    fun confirmBookUpdate() {
        val current = state.value
        val offer = current.pendingBookUpdate ?: return
        if (foregroundJob?.isActive == true || current.readerOpenRequestId != offer.session ||
            current.selectedBook !== offer.original) {
            dismissBookUpdate()
            return
        }
        state.value = current.copy(pendingBookUpdate = null)
        changeBook(ReaderOperation.Update, "Could not update the downloaded copy. Please try again.") { detail ->
            onMessage("Updating the downloaded copy…")
            val saved = localBookshelf.isSaved(detail.summary.coordinate)
            val downloadedAudio = detail.summary.isAudiobook && audiobookDownloads.snapshot(detail.summary.coordinate) != null
            check(saved || downloadedAudio || !detail.summary.isAudiobook) { "No cached copy remains." }
            val savedCopy = readerContent.cached(detail.summary, saved)
            val newestSummary = listOfNotNull(offer.latestSummary, detail.summary, savedCopy?.summary)
                .maxWith(compareBy<BookSummary> { it.createdAt }.thenBy { it.id })
            val updated = readerContent.fetchCompleteUpdate(newestSummary, savedCopy ?: detail)
            check(!updated.hasOlderChaptersThan(detail)) { "Only older chapters are available." }
            currentCoroutineContext().ensureActive()
            if (downloadedAudio) audiobookDownloads.enqueue(updated)
            if (saved || !updated.summary.isAudiobook) readerContent.saveConfirmedUpdate(updated)
            if (saved) localBookshelf.updateSavedSummary(updated.summary)
            val message = if (downloadedAudio) "Updated playlist ready; audio downloads will continue in the background."
                else "Downloaded copy updated."
            BookChange(updated, message, recoverPlaylist = updated.summary.isAudiobook)
        }
        if (!offer.original.summary.isAudiobook) startBackground(offer.session)
    }

    fun refreshDownloadedBook(book: BookSummary, beforeOpen: () -> Unit) {
        if (!localBookshelf.isSaved(book.coordinate)) return
        if (!connectivity.isOnline) {
            onMessage("Connect to the internet to refresh this book.")
            return
        }
        beforeOpen()
        openBook(book, reportFailure = true, refresh = true)
    }

    fun openDownloadedAudiobook(book: BookSummary) {
        openBook(book, reportFailure = true, useAudioDownload = true)
    }

    fun reopenActiveAudiobook() {
        val active = audiobookPlayback.state.value.activeBook ?: return
        if (state.value.selectedBook == active) return
        closeBook()
        readerSettings.recordAudiobookOpened(active.summary.coordinate)
        state.value = ReaderUiState(UUID.randomUUID().toString(), selectedBook = active)
    }

    fun refreshAudiobookPlaylist() {
        if (!connectivity.isOnline || state.value.selectedBook?.summary?.isAudiobook != true) return
        changeBook(ReaderOperation.RefreshPlaylist, "Could not refresh this playlist. Try again.") { detail ->
            val latest = repository.refreshBook(detail.summary)
            currentCoroutineContext().ensureActive()
            if (!latest.summary.isAudiobook || !latest.summary.sectionStreamKnown ||
                latest.truncated || latest.missingChapterCount > 0 || latest.hasOlderChaptersThan(detail)
            ) return@changeBook BookChange(detail, "Could not load a complete updated playlist.")
            if (localBookshelf.isSaved(detail.summary.coordinate)) {
                localBookshelf.updateSavedSummary(latest.summary)
                readerContent.cacheOpenedBook(latest)
            }
            BookChange(latest, "Playlist refreshed.", restartPlayer = true)
        }
    }

    fun retryAudiobookChapters() {
        val selected = state.value
        val playlist = selected.selectedBook ?: return
        if (!connectivity.isOnline || !playlist.summary.isAudiobook || !playlist.hasRetryableChapters) return
        changeBook(ReaderOperation.RetryTracks, "Could not retry missing chapters.") { detail ->
            val recovered = readerContent.retryAudiobookChapters(detail)
            currentCoroutineContext().ensureActive()
            val requestedChapter = selected.readerInitialChapterIndex?.let(detail.chapters::getOrNull)
            val initialIndex = requestedChapter?.let { chapter ->
                recovered.chapters.indexOfFirst { it.occurrenceKey == chapter.occurrenceKey }.takeIf { it >= 0 }
            }
            if (recovered != detail && localBookshelf.isSaved(detail.summary.coordinate)) {
                readerContent.cacheOpenedBook(recovered)
            }
            val message = if (recovered.hasRetryableChapters) "Some chapters are still unavailable." else "Missing chapters loaded."
            BookChange(recovered, message, initialIndex, recoverPlaylist = recovered != detail)
        }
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
                onMessage(message)
            }
        }
    }

    fun trackReading(chapterIndex: Int) = progress.trackReading(chapterIndex)
    fun resetReading() = progress.resetReading()
    fun stopReading() = progress.stopReading()
    fun stopReading(coordinate: String) = progress.stopReading(coordinate)
    fun finishReading() = progress.finishReading()
    fun markBookAsRead(book: BookSummary) = progress.markBookAsRead(book)

    @Suppress("UNUSED_PARAMETER")
    fun readerInitiallyPositioned(session: String, book: BookDetail, chapterIndex: Int, scrollOffsetPx: Int) {
        // The coordinated observation persists the resolved position.
        val current = state.value
        if (current.readerOpenRequestId == session && current.selectedBook?.summary?.coordinate == book.summary.coordinate) {
            state.value = current.copy(readerInitialChapterIndex = null)
        }
    }

    fun observeReaderProgress(readerSessionId: String, book: BookDetail, observation: ReaderObservation, persist: Boolean) =
        progress.observeReaderProgress(readerSessionId, book, observation, persist)
}
