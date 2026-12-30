package eu.decentnewsroom.bookshelf.ui.reader

import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.reader.ReaderSettingsStore
import eu.decentnewsroom.bookshelf.data.reading.ReadingStateRepository
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Device resume is synchronous. Account tracking is serialized separately and cannot delay it. */
internal class ReadingProgressCoordinator(
    private val scope: CoroutineScope,
    private val readerSettings: ReaderSettingsStore,
    private val readingState: ReadingStateRepository,
    private val signerSession: StateFlow<NostrSignerSession?>,
    private val uiState: StateFlow<ReaderUiState>,
    private val onMessage: (String) -> Unit,
) {
    private val readerTrackingGate = ReaderTrackingGate()
    private val readerTrackingActions = Mutex()

    init {
        scope.launch {
            signerSession.drop(1).collect { readerTrackingGate.invalidatePendingAdvances() }
        }
    }

    fun initialIndex(detail: BookDetail, targetIndex: Int?, saved: Boolean): Int? {
        val localResume = readerSettings.normalizeBookProgress(detail)
        val trackedIndex = if (readerNeedsTrackedFallback(targetIndex, localResume) &&
            readingState.activeAccountPubkey == signerSession.value?.pubkey
        ) {
            val tracked = readingState.state.value.tracked.firstOrNull { it.bookCoordinate == detail.summary.coordinate }
            resolveTrackedReaderChapterIndex(detail, tracked)
        } else null
        // Explicit jumps only record progress after positioning.
        return (targetIndex ?: trackedIndex).also { index ->
            if (index == null && saved) readerSettings.recordBookOpened(detail)
        }
    }

    fun trackReading(chapterIndex: Int) {
        val book = uiState.value.selectedBook ?: return
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction {
            readingState.track(book, chapterIndex)
            readerSettings.markReadingCycle(book, readingCycleStartMillis(book.summary.coordinate))
        }
    }

    private fun coordinatedReadingAction(advanceTicket: Long? = null, action: suspend () -> Unit) {
        val signer = signerSession.value
        scope.launch {
            readerTrackingActions.withLock {
                if (advanceTicket != null && !readerTrackingGate.accepts(advanceTicket)) return@withLock
                try {
                    check(signerSession.value == signer) { "Account changed. Try again." }
                    check(readingState.activeAccountPubkey == signer?.pubkey) { "Reading account is changing. Try again." }
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    onMessage(failure.message ?: "Could not save reading changes.")
                }
            }
        }
    }

    fun resetReading() {
        val book = uiState.value.selectedBook ?: return
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction {
            readingState.reset(book.summary.coordinate)
            readerSettings.markReadingCycle(book, readingCycleStartMillis(book.summary.coordinate))
        }
    }

    fun stopReading() {
        val coordinate = uiState.value.selectedBook?.summary?.coordinate ?: return
        stopReading(coordinate)
    }

    fun stopReading(coordinate: String) {
        readerTrackingGate.invalidatePendingAdvances()
        coordinatedReadingAction { readingState.stop(coordinate) }
    }

    private fun finishedAt(coordinate: String): Long? {
        if (readingState.activeAccountPubkey != signerSession.value?.pubkey) return null
        return readingState.state.value.finished.firstOrNull { it.bookCoordinate == coordinate }?.finishedAt
    }

    private fun readingCycleStartMillis(coordinate: String): Long =
        localReadingCycleTime(System.currentTimeMillis(), finishedAt(coordinate) ?: 0L)

    fun finishReading() {
        val book = uiState.value.selectedBook ?: return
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

    fun observeReaderProgress(readerSessionId: String, book: BookDetail, observation: ReaderObservation, persist: Boolean) {
        // Disposal after leaving the reader can flush while selectedBook is already null.
        // A different open request must never accept this reader's late callbacks.
        if (!uiState.value.acceptsProgress(readerSessionId)) return
        val existing = readerSettings.progress.value[book.summary.coordinate]
        val finished = finishedAt(book.summary.coordinate)
        // Nostr completion times can be logical seconds slightly ahead of wall time.
        // Actual movement away from completion still starts a local reread immediately.
        if (finished != null && observation.readingActivity && !observation.reachedEnd &&
            (existing?.currentChapterIndex != observation.chapterIndex || existing.chapterScrollOffsetPx != observation.scrollOffsetPx ||
                existing.readerEntryKey != observation.readerEntryKey || existing.readerEntryScrollOffsetPx != observation.readerEntryScrollOffsetPx) &&
            (existing?.readingCycleStartedAtMillis ?: 0L) < localReadingCycleTime(0L, finished)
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
            if (uiState.value.acceptsProgress(readerSessionId)) {
                readingState.advance(book, observation.trackingChapterIndex ?: return@coordinatedReadingAction)
            }
        }
    }
}
