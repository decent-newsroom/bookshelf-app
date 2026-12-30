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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
    saved: SavedStateHandle,
    private val epubRepository: EpubRepository,
    epubReadingStore: EpubReadingStore,
    private val offlineBookCache: OfflineBookCache,
    private val repository: MercuryBookRepository,
    private val profiles: NostrProfileSource,
    private val onEpubRemoved: (String) -> Unit,
) : ViewModel() {
    private val options = LibraryOptionsStore(context.applicationContext)
    private val state = MutableStateFlow(MyBooksUiState(options.read()))
    val uiState = state.asStateFlow()
    private val epubs = EpubShelf(viewModelScope, state, saved) {
        epubRepository.books().map { book ->
            val position = epubReadingStore.position(book.id)
            ShelfRow.Local(book, position?.fraction?.times(100f), position?.updatedAtMillis)
        }
    }
    val epubLink = epubs.link

    fun updateEpubLink(link: String) = epubs.updateLink(link)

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

    suspend fun refreshEpubs() = epubs.refresh()

    fun importFiles(uris: List<Uri>) = epubs.importFiles(uris, epubRepository::importEpub)

    fun importLink(link: String) = epubs.importLink(link, epubRepository::importLink)

    fun removeEpub(id: String) = epubs.remove {
        epubRepository.remove(id)
        onEpubRemoved(id)
    }
}
