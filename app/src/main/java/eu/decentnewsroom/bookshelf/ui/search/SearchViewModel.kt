package eu.decentnewsroom.bookshelf.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchResult
import eu.decentnewsroom.bookshelf.data.mercury.PublicationSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class SearchUiState(
    val query: String = "",
    val searchBookContents: Boolean = false,
    val preferAudiobooks: Boolean = false,
    val isSearching: Boolean = false,
    val searchResults: List<BookSearchResult> = emptyList(),
    val searchMessage: String? = null,
)

/** The activity retains drafts and results. Navigation cancels only the in-flight submission. */
internal class SearchViewModel(
    private val repository: PublicationSearch,
    private val online: StateFlow<Boolean>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val state = MutableStateFlow(SearchUiState())
    val uiState = state.asStateFlow()
    private var request: Job? = null
    private var generation = 0L

    init {
        viewModelScope.launch {
            online.drop(1).collect { available ->
                if (!available) {
                    cancelSearchWork()
                    state.update { it.copy(searchMessage = OFFLINE_MESSAGE) }
                }
            }
        }
    }

    fun cancelSearchWork() {
        generation++
        request?.cancel()
        request = null
        state.update { it.copy(isSearching = false) }
    }

    fun updateQuery(query: String) {
        cancelSearchWork()
        state.update { it.copy(query = query, searchMessage = null) }
    }

    fun setSearchBookContents(searchContents: Boolean) {
        state.update { it.copy(searchBookContents = searchContents) }
    }

    fun setPreferAudiobooks(preferAudiobooks: Boolean) {
        state.update { it.copy(preferAudiobooks = preferAudiobooks) }
    }

    fun submitSearch() {
        cancelSearchWork()
        val submission = generation
        // Toggle changes while waiting must not reorder or relabel an already submitted query.
        val draft = state.value
        val parsed = parseSearchInput(draft.query, draft.searchBookContents)
        val query = if (draft.preferAudiobooks) parsed.withAudiobookKeyword() else parsed
        val validation = query.validationMessage()
            ?: if (query.eventId == null && query.coordinate == null && query.language == null && query.normalizedText.length < 2)
                "Enter at least two characters to search." else null
        if (validation != null) {
            state.update { it.copy(searchMessage = validation, searchResults = emptyList()) }
            return
        }

        state.update { it.copy(isSearching = true, searchMessage = null) }
        request = viewModelScope.launch {
            try {
                val remote = online.value
                val outcome = if (remote) repository.searchOutcome(query) else repository.cachedSearchOutcome(query)
                currentCoroutineContext().ensureActive()
                if (submission != generation) return@launch
                state.update {
                    it.copy(
                        isSearching = false,
                        searchResults = outcome?.results.orEmpty().withPreferredAudiobooks(draft.preferAudiobooks),
                        searchMessage = if (remote && outcome != null) searchOutcomeMessage(outcome) else OFFLINE_MESSAGE,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (submission == generation) state.update {
                    it.copy(isSearching = false, searchMessage = "Search is unavailable. Try again.")
                }
            }
        }
    }

    private companion object {
        const val OFFLINE_MESSAGE = "Offline. Search needs internet; available results are from this session."
    }
}
