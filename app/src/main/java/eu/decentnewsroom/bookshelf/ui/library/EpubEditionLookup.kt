package eu.decentnewsroom.bookshelf.ui.library

import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromUrl
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class EditionLookupState(
    val searching: Boolean = false,
    val editions: List<BookSummary> = emptyList(),
    val names: Map<String, String> = emptyMap(),
)

/** One instance per import sheet. The draft can survive recreation, the edition list cannot. */
internal class EpubEditionLookup(
    private val scope: CoroutineScope,
    private val findEditions: suspend (String) -> List<BookSummary>,
    private val cachedName: suspend (String) -> String?,
) {
    private val state = MutableStateFlow(EditionLookupState())
    val uiState = state.asStateFlow()
    private var request: Job? = null

    fun cancel() {
        request?.cancel()
        request = null
        state.value = EditionLookupState()
    }

    fun submit(link: String, onDownload: () -> Unit) {
        cancel()
        if (gutenbergIdFromUrl(link) == null) {
            onDownload()
            return
        }

        state.value = EditionLookupState(searching = true)
        request = scope.launch {
            val matches = try {
                findEditions(link)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            state.value = EditionLookupState(editions = matches)
            if (matches.isEmpty()) {
                onDownload()
                return@launch
            }

            // Even a single result is a choice. Show keys immediately and add cached names as available.
            for (key in matches.map { it.pubkey }.distinct()) {
                val name = try {
                    cachedName(key)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                currentCoroutineContext().ensureActive()
                if (name != null) state.update { it.copy(names = it.names + (key to name)) }
            }
        }
    }
}
