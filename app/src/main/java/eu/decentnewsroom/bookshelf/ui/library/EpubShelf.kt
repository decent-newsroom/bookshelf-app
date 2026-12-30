package eu.decentnewsroom.bookshelf.ui.library

import androidx.lifecycle.SavedStateHandle
import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Confirmed writes belong to the retained owner. Route refreshes wait for the same lock but
 * can be cancelled separately. Only the editable link survives process recreation.
 */
internal class EpubShelf(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<MyBooksUiState>,
    private val saved: SavedStateHandle,
    private val readRows: suspend () -> List<ShelfRow.Local>,
) {
    private val lock = Mutex()
    val link = saved.getStateFlow("epubLink", "")

    fun updateLink(value: String) {
        saved["epubLink"] = value
    }

    suspend fun refresh() = lock.withLock { reload() }

    private suspend fun reload() {
        val rows = readRows()
        currentCoroutineContext().ensureActive()
        state.update { it.copy(epubs = rows) }
    }

    fun <Source> importFiles(files: List<Source>, importFile: suspend (Source) -> EpubBook) {
        if (files.isEmpty()) return
        scope.launch {
            change(importing = true, fallback = "Could not import EPUBs.") {
                val errors = mutableListOf<String>()
                files.forEachIndexed { index, file ->
                    currentCoroutineContext().ensureActive()
                    try {
                        importFile(file)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        errors += "EPUB ${index + 1}  -  ${failure.message ?: "Could not import this file."}"
                    }
                }
                if (errors.isNotEmpty()) state.update { it.copy(epubError = errors.joinToString("\n")) }
            }
        }
    }

    fun importLink(submitted: String, download: suspend (String) -> EpubBook) {
        scope.launch {
            val imported = change(importing = true, fallback = "Could not import this EPUB from the link.") {
                download(submitted)
            }
            if (imported && link.value == submitted) updateLink("")
        }
    }

    fun remove(delete: suspend () -> Unit) {
        scope.launch {
            change(importing = false, fallback = "Could not remove this EPUB.", write = delete)
        }
    }

    private suspend fun change(importing: Boolean, fallback: String, write: suspend () -> Unit): Boolean =
        lock.withLock {
            state.update { it.copy(importing = importing, epubError = null) }
            try {
                write()
                currentCoroutineContext().ensureActive()
                reload()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                state.update { it.copy(epubError = failure.message ?: fallback) }
                false
            } finally {
                state.update { it.copy(importing = false) }
            }
        }
}
