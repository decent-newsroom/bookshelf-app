package eu.decentnewsroom.bookshelf.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchOutcome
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

/** Previous matches stay usable while editing a draft, loading its replacement or handling an interruption. */
internal sealed interface SearchSubmission {
    val results: List<BookSearchResult>

    data class Idle(override val results: List<BookSearchResult> = emptyList()) : SearchSubmission
    data class Loading(override val results: List<BookSearchResult>) : SearchSubmission
    data class Invalid(val reason: String) : SearchSubmission {
        override val results = emptyList<BookSearchResult>()
    }
    data class Returned(val outcome: BookSearchOutcome) : SearchSubmission {
        override val results get() = outcome.results
    }
    data class Offline(override val results: List<BookSearchResult>) : SearchSubmission
    data class Failed(override val results: List<BookSearchResult>) : SearchSubmission
}

internal data class SearchUiState(
    val query: String = "",
    val searchBookContents: Boolean = false,
    val preferAudiobooks: Boolean = false,
    val submission: SearchSubmission = SearchSubmission.Idle(),
) {
    val searchResults get() = submission.results
    val isSearching get() = submission is SearchSubmission.Loading
    val searchMessage: String? get() = when (val current = submission) {
        is SearchSubmission.Idle, is SearchSubmission.Loading -> null
        is SearchSubmission.Invalid -> current.reason
        is SearchSubmission.Returned -> searchOutcomeMessage(current.outcome)
        is SearchSubmission.Offline -> "Offline. Search needs internet; available results are from this session."
        is SearchSubmission.Failed -> "Search is unavailable. Try again."
    }
}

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
                if (!available) cancelRequest()
                state.update {
                    when {
                        !available && it.submission !is SearchSubmission.Invalid ->
                            it.copy(submission = SearchSubmission.Offline(it.searchResults))
                        available && it.submission is SearchSubmission.Offline ->
                            it.copy(submission = SearchSubmission.Idle(it.searchResults))
                        else -> it
                    }
                }
            }
        }
    }

    private fun cancelRequest() {
        generation++
        request?.cancel()
        request = null
    }

    fun cancelSearchWork() {
        cancelRequest()
        state.update { if (it.isSearching) it.copy(submission = SearchSubmission.Idle(it.searchResults)) else it }
    }

    fun updateQuery(query: String) {
        cancelRequest()
        state.update { it.copy(query = query, submission = SearchSubmission.Idle(it.searchResults)) }
    }

    fun setSearchBookContents(searchContents: Boolean) {
        state.update { it.copy(searchBookContents = searchContents) }
    }

    fun setPreferAudiobooks(preferAudiobooks: Boolean) {
        state.update { it.copy(preferAudiobooks = preferAudiobooks) }
    }

    fun submitSearch() {
        cancelRequest()
        val attempt = generation
        // Toggle changes while waiting must not reorder or relabel an already submitted query.
        val draft = state.value
        val parsed = parseSearchInput(draft.query, draft.searchBookContents)
        val query = if (draft.preferAudiobooks) parsed.withAudiobookKeyword() else parsed
        val validation = query.validationMessage()
            ?: if (query.eventId == null && query.coordinate == null && query.language == null && query.normalizedText.length < 2)
                "Enter at least two characters to search." else null
        if (validation != null) {
            state.update { it.copy(submission = SearchSubmission.Invalid(validation)) }
            return
        }

        state.update { it.copy(submission = SearchSubmission.Loading(it.searchResults)) }
        request = viewModelScope.launch {
            try {
                val remote = online.value
                val outcome = if (remote) repository.searchOutcome(query) else repository.cachedSearchOutcome(query)
                currentCoroutineContext().ensureActive()
                if (attempt != generation) return@launch
                val results = outcome?.results.orEmpty().withPreferredAudiobooks(draft.preferAudiobooks)
                // A cache read may finish after connectivity returns. Only another explicit submit goes online.
                val submission = when {
                    !online.value -> SearchSubmission.Offline(results)
                    !remote || outcome == null -> SearchSubmission.Idle(results)
                    else -> SearchSubmission.Returned(outcome.copy(results = results))
                }
                state.update { it.copy(submission = submission) }
            } catch (cancelled: CancellationException) {
                if (attempt == generation) state.update { it.copy(submission = SearchSubmission.Idle(it.searchResults)) }
                throw cancelled
            } catch (_: Exception) {
                if (attempt == generation) state.update { it.copy(submission = SearchSubmission.Failed(it.searchResults)) }
            }
        }
    }
}
