package eu.decentnewsroom.bookshelf.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchResult
import eu.decentnewsroom.bookshelf.data.mercury.MatchProvenance
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.components.LoadingInline
import eu.decentnewsroom.bookshelf.ui.components.Notice
import eu.decentnewsroom.bookshelf.ui.books.BookCard

@Composable
internal fun SearchScreen(
    state: SearchUiState,
    savedCoordinates: Set<String>,
    error: String?,
    onQueryChanged: (String) -> Unit,
    onSearchBookContentsChanged: (Boolean) -> Unit,
    onPreferAudiobooksChanged: (Boolean) -> Unit,
    onSearch: () -> Unit,
    onOpen: (BookSummary) -> Unit,
    onOpenMatch: (BookSearchResult) -> Unit,
    onLongPress: (BookSummary) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SearchForm(
                query = state.query,
                searchBookContents = state.searchBookContents,
                preferAudiobooks = state.preferAudiobooks,
                isSearching = state.isSearching,
                onQueryChanged = onQueryChanged,
                onSearchBookContentsChanged = onSearchBookContentsChanged,
                onPreferAudiobooksChanged = onPreferAudiobooksChanged,
                onSearch = onSearch,
            )
        }
        if (state.isSearching) item { LoadingInline("Searching…") }
        state.searchMessage?.let { item { Notice(it) } }
        error?.let { item { Notice(it) } }
        items(state.searchResults, key = { it.book.coordinate }) { result ->
            if (result.provenance.isContentMatch()) {
                ContentSearchResultCard(
                    result = result,
                    isSaved = savedCoordinates.contains(result.book.coordinate),
                    onOpen = { onOpen(result.book) },
                    onOpenMatch = { onOpenMatch(result) },
                    onLongPress = { onLongPress(result.book) },
                )
            } else {
                BookCard(result.book, savedCoordinates.contains(result.book.coordinate), { onOpen(result.book) }, { onLongPress(result.book) })
            }
        }
    }
}

internal fun Set<MatchProvenance>.searchMatchLabel(): String {
    val chapter = isContentMatch()
    val metadata = any { it != MatchProvenance.CHAPTER_TITLE && it != MatchProvenance.CHAPTER_BODY && it != MatchProvenance.CHAPTER_TEXT }
    return when {
        chapter && metadata -> "Metadata and text match"
        chapter -> "Text match"
        MatchProvenance.EXACT_EVENT in this || MatchProvenance.EXACT_COORDINATE in this -> "Exact reference"
        else -> "Metadata match"
    }
}

internal fun Set<MatchProvenance>.isContentMatch(): Boolean = any {
    it == MatchProvenance.CHAPTER_TITLE || it == MatchProvenance.CHAPTER_BODY || it == MatchProvenance.CHAPTER_TEXT
}

/** Shared search controls; callers own all state and actions. */
@Composable
internal fun SearchForm(
    query: String,
    searchBookContents: Boolean,
    preferAudiobooks: Boolean,
    isSearching: Boolean,
    onQueryChanged: (String) -> Unit,
    onSearchBookContentsChanged: (Boolean) -> Unit,
    onPreferAudiobooksChanged: (Boolean) -> Unit,
    onSearch: () -> Unit,
    readOnly: Boolean = false,
) {
    val audiobookKeyword = remember(query, searchBookContents, preferAudiobooks) {
        if (preferAudiobooks) parseSearchInput(query, searchBookContents).audiobookKeywordToAppend() else null
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (searchBookContents) "Search within book chapters."
            else "Search all titles, authors, subjects, and other book details."
        )
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search books") },
            trailingIcon = if (audiobookKeyword == null && (query.isEmpty() || readOnly)) null else {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (audiobookKeyword != null) {
                            Text(
                                audiobookKeyword,
                                modifier = Modifier.padding(horizontal = 12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (query.isNotEmpty() && !readOnly) {
                            IconButton(onClick = { onQueryChanged("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                            }
                        }
                    }
                }
            },
            singleLine = true,
            readOnly = readOnly,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        )
        SearchToggle(
            label = "Search book contents",
            description = "Search within chapters. Use 4 to 160 characters; results may take longer.",
            checked = searchBookContents,
            onCheckedChange = onSearchBookContentsChanged,
        )
        SearchToggle(
            label = "Prefer audiobooks",
            description = "Add librivox to text searches and show audiobooks first.",
            checked = preferAudiobooks,
            onCheckedChange = onPreferAudiobooksChanged,
        )
        Button(onClick = onSearch, modifier = Modifier.fillMaxWidth()) { Text(if (isSearching) "Search again" else "Search") }
    }
}

@Composable
private fun SearchToggle(label: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
