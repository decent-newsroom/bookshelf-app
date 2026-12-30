package eu.decentnewsroom.bookshelf.ui.library

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.epub.EpubReadingStore
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.nostr.NostrProfileSource
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookCache
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class MyBooksUiState(
    val options: LibraryOptions,
    val epubs: List<ShelfRow.Local> = emptyList(),
    val contentMatches: Set<String> = emptySet(),
    val searchingContents: Boolean = false,
    val importing: Boolean = false,
    val epubError: String? = null,
)

/** Scans follow the route. Confirmed imports and removals survive recreation of the picker or sheet. */
internal class MyBooksViewModel(
    context: Context,
    private val saved: SavedStateHandle,
    private val epubRepository: EpubRepository,
    private val epubReadingStore: EpubReadingStore,
    private val offlineBookCache: OfflineBookCache,
    private val repository: MercuryBookRepository,
    private val profiles: NostrProfileSource,
) : ViewModel() {
    private val options = LibraryOptionsStore(context.applicationContext)
    private val state = MutableStateFlow(MyBooksUiState(options.read()))
    val uiState = state.asStateFlow()
    private val epubLock = Mutex()
    val epubLink = saved.getStateFlow("epubLink", "")

    fun updateEpubLink(link: String) {
        saved["epubLink"] = link
    }

    fun updateOptions(value: LibraryOptions) {
        options.write(value)
        state.update { previous ->
            if (value.query == previous.options.query) previous.copy(options = value)
            else previous.copy(options = value, contentMatches = emptySet(), searchingContents = value.query.isNotBlank())
        }
    }

    suspend fun searchContents(books: List<BookSummary>, query: String) {
        state.update { it.copy(contentMatches = emptySet(), searchingContents = query.isNotBlank()) }
        if (query.isBlank()) return
        delay(250)
        val matches = offlineBookCache.findContentMatches(books.map { it.coordinate }, query)
        currentCoroutineContext().ensureActive()
        state.update { it.copy(contentMatches = matches, searchingContents = false) }
    }

    fun newEditionLookup(scope: CoroutineScope) = EpubEditionLookup(
        scope,
        repository::findGutenbergPublications,
        cachedName = { key -> profiles.cachedProfile(key)?.preferredName },
    )

    fun clearEpubError() = state.update { it.copy(epubError = null) }

    suspend fun refreshEpubs() = epubLock.withLock { readEpubs() }

    private suspend fun readEpubs() {
        val rows = epubRepository.books().map { book ->
            val position = epubReadingStore.position(book.id)
            ShelfRow.Local(book, position?.fraction?.times(100f), position?.updatedAtMillis)
        }
        state.update { it.copy(epubs = rows) }
    }

    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            changeEpubs(importing = true, fallback = "Could not import EPUBs.") {
                val errors = mutableListOf<String>()
                uris.forEachIndexed { index, uri ->
                    try {
                        epubRepository.importEpub(uri)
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

    fun importLink(link: String) {
        viewModelScope.launch {
            val imported = changeEpubs(importing = true, fallback = "Could not import this EPUB from the link.") {
                epubRepository.importLink(link)
            }
            if (imported && epubLink.value == link) updateEpubLink("")
        }
    }

    fun removeEpub(id: String) {
        viewModelScope.launch {
            changeEpubs(importing = false, fallback = "Could not remove this EPUB.") {
                epubRepository.remove(id)
            }
        }
    }

    private suspend fun changeEpubs(importing: Boolean, fallback: String, change: suspend () -> Unit): Boolean =
        epubLock.withLock {
            state.update { it.copy(importing = importing, epubError = null) }
            try {
                change()
                readEpubs()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                state.update { it.copy(epubError = failure.message ?: fallback) }
                false
            } finally {
                state.update { it.copy(importing = false) }
            }
        }
}
