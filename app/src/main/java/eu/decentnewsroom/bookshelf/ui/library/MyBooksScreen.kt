package eu.decentnewsroom.bookshelf.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.R
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.BookActionRow
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.books.LocalEpubBookCard
import eu.decentnewsroom.bookshelf.ui.components.LoadingInline
import eu.decentnewsroom.bookshelf.ui.components.Notice
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.components.SwipeToRemove
import eu.decentnewsroom.bookshelf.ui.components.shortNpub
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialScreen
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialTopic
import kotlinx.coroutines.CoroutineScope

private enum class LibrarySheet { ACTIONS, FILTERS, SEARCH, EPUB_IMPORT }

@Composable
internal fun MyBooksRoute(
    viewModel: MyBooksViewModel,
    books: List<BookSummary>,
    savedCoordinates: Set<String>,
    onOpen: (BookSummary) -> Unit,
    error: String?,
    onLongPress: (BookSummary) -> Unit,
    onRemove: (BookSummary) -> Unit,
    presentations: Map<String, BookReadingPresentation>,
    readingProgress: Map<String, ReadingProgress>,
    audiobookOpenedAt: Map<String, Long>,
    labelsByBook: Map<String, Set<String>>,
    onEditLabels: (BookSummary) -> Unit,
    onSyncLabels: (() -> Unit)?,
    onOpenEpub: (ReaderPublicationId.LocalEpub) -> Unit,
    onImportNostrBook: (BookSummary) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val epubLink by viewModel.epubLink.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.importFiles(uris)
    }
    LaunchedEffect(viewModel) { viewModel.refreshEpubs() }
    LaunchedEffect(viewModel, state.options.query, books) {
        viewModel.searchContents(books, state.options.query)
    }
    val shelf = remember(state, books, labelsByBook, presentations, readingProgress, audiobookOpenedAt) {
        state.project(books, labelsByBook, presentations, readingProgress, audiobookOpenedAt)
    }
    MyBooksScreen(
        state = state,
        shelf = shelf,
        savedCoordinates = savedCoordinates,
        error = error,
        update = viewModel::updateOptions,
        onOpen = onOpen,
        onLongPress = onLongPress,
        onRemove = onRemove,
        onEditLabels = onEditLabels,
        onSyncLabels = onSyncLabels,
        onOpenEpub = onOpenEpub,
        onRemoveEpub = viewModel::removeEpub,
        onChooseFiles = { picker.launch(arrayOf("application/epub+zip")) },
        epubLink = epubLink,
        onLinkChange = viewModel::updateEpubLink,
        newEditionLookup = viewModel::newEditionLookup,
        onImportLink = { viewModel.importLink(epubLink) },
        onSelectEdition = { book ->
            viewModel.clearEpubError()
            viewModel.updateEpubLink("")
            onImportNostrBook(book)
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MyBooksScreen(
    state: MyBooksUiState,
    shelf: ShelfProjection,
    savedCoordinates: Set<String>,
    error: String?,
    update: (LibraryOptions) -> Unit,
    onOpen: (BookSummary) -> Unit,
    onLongPress: (BookSummary) -> Unit,
    onRemove: (BookSummary) -> Unit,
    onEditLabels: (BookSummary) -> Unit,
    onSyncLabels: (() -> Unit)?,
    onOpenEpub: (ReaderPublicationId.LocalEpub) -> Unit,
    onRemoveEpub: (String) -> Unit,
    onChooseFiles: () -> Unit,
    epubLink: String,
    onLinkChange: (String) -> Unit,
    newEditionLookup: (CoroutineScope) -> EpubEditionLookup,
    onImportLink: () -> Unit,
    onSelectEdition: (BookSummary) -> Unit,
) {
    val options = state.options
    var activeSheet by rememberSaveable { mutableStateOf<LibrarySheet?>(null) }
    var showEpubTutorial by rememberSaveable { mutableStateOf(false) }
    var showAuthors by rememberSaveable { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<ShelfRow?>(null) }
    val shelfState = rememberLazyListState()
    if (showEpubTutorial) {
        TutorialScreen(
            topic = TutorialTopic.ImportEpubs,
            onClose = { showEpubTutorial = false },
            onAction = {
                showEpubTutorial = false
                activeSheet = null
            },
        )
    } else Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = shelfState, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    "My Books",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            error?.let { message -> item { Notice(message) } }
            state.epubError?.let { message -> item { Notice(message) } }
            item { Text("${shelf.size} books saved on this device.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (shelf.size == 0) item { Text("Save books from search results or import an EPUB. They stay on this device even without a login.") }
            else if (!shelf.hasMatches) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (state.searchingContents) "Searching saved chapter contents…" else "No books match your filters.")
                    SecondaryButton(onClick = { update(options.clearFilters()) }) { Text("Clear filters") }
                }
            }
            shelf.groups.forEachIndexed { index, (name, groupBooks) ->
                if (options.groupLabels && groupBooks.isNotEmpty()) item(key = "group:$index:$name") {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                items(groupBooks, key = { "saved:$index:${it.id}" }) { row ->
                    SwipeToRemove(label = "Remove ${row.title} from My Books", onRemove = { pendingRemoval = row }, swipeThresholdFraction = 0.75f) {
                        when (row) {
                            is ShelfRow.Local -> LocalEpubBookCard(row.title, row.book.author, row.book.coverPath, row.percentage?.div(100f)) { onOpenEpub(row.id) }
                            is ShelfRow.Saved -> {
                                val book = row.book
                                BookCard(book, book.coordinate in savedCoordinates, { onOpen(book) }, { onLongPress(book) }, footer = {
                                    if (row.labels.isNotEmpty()) FlowRow(
                                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        row.labels.sortedBy { it.lowercase() }.forEach { label ->
                                            AssistChip(onClick = { onEditLabels(book) }, label = { Text(label) }, modifier = Modifier.semantics { contentDescription = "$label, edit labels for ${book.title}" })
                                        }
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { activeSheet = LibrarySheet.ACTIONS },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        ) {
            BadgedBox(badge = { if (options.hasFilters) Badge() }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = if (options.hasFilters) "My Books actions, filters active" else "My Books actions")
            }
        }
    }
    if (activeSheet == LibrarySheet.ACTIONS) {
        ModalBottomSheet(onDismissRequest = { activeSheet = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BookActionRow(
                    icon = Icons.Outlined.FilterList,
                    label = "Filter & sort",
                    onClick = { activeSheet = LibrarySheet.FILTERS },
                )
                BookActionRow(
                    icon = Icons.Outlined.Search,
                    label = "Search",
                    onClick = { activeSheet = LibrarySheet.SEARCH },
                )
                BookActionRow(
                    icon = Icons.Outlined.Book,
                    label = if (state.importing) "Importing EPUB…" else "Import EPUB",
                    onClick = { activeSheet = LibrarySheet.EPUB_IMPORT },
                    enabled = !state.importing,
                )
            }
        }
    }
    if (activeSheet == LibrarySheet.EPUB_IMPORT) {
        EpubImportSheet(
            showingTutorial = showEpubTutorial,
            onOpenTutorial = { showEpubTutorial = true },
            link = epubLink,
            savedCoordinates = savedCoordinates,
            newEditionLookup = newEditionLookup,
            onSelectEdition = { book ->
                activeSheet = null
                onSelectEdition(book)
            },
            onLinkChange = onLinkChange,
            onDismiss = { activeSheet = null },
            onChooseFiles = {
                activeSheet = null
                onChooseFiles()
            },
            onImportLink = {
                activeSheet = null
                onImportLink()
            },
        )
    }
    pendingRemoval?.let { book ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Remove from My Books?") },
            text = { Text(if (book is ShelfRow.Local) "Remove ${book.title} and its Bookshelf files, reading data, and cached formatting? Your original EPUB stays in place. Signed highlights stay public or queued for delivery." else "Remove ${book.title} from My Books?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoval = null
                    when (book) {
                        is ShelfRow.Saved -> onRemove(book.book)
                        is ShelfRow.Local -> onRemoveEpub(book.book.id)
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Cancel") } },
        )
    }
    if (activeSheet == LibrarySheet.SEARCH) ModalBottomSheet(onDismissRequest = { activeSheet = null }) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Search My Books", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = options.query,
                onValueChange = { update(options.copy(query = it)) },
                label = { Text("Search title, author or cached contents") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                trailingIcon = {
                    if (options.query.isNotEmpty()) {
                        IconButton(onClick = { update(options.copy(query = "")) }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                        }
                    }
                },
            )
            Text("Content search includes chapters available offline.", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (activeSheet == LibrarySheet.FILTERS) ModalBottomSheet(onDismissRequest = { activeSheet = null }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Filter & sort", style = MaterialTheme.typography.titleLarge)
            SecondaryButton(onClick = { update(options.clearFilters()) }) { Text("Clear filters") }
            Text("Sort by", style = MaterialTheme.typography.titleSmall)
            LibrarySort.entries.forEach { sort ->
                FilterChip(selected = options.sort == sort, onClick = { update(options.selectSort(sort)) }, label = { Text(sort.title) })
            }
            if (options.sort == LibrarySort.OPENED) Text("Based on text reading activity and audiobook openings on this device.", style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = options.descending, onCheckedChange = { update(options.copy(descending = it)) }, modifier = Modifier.semantics { contentDescription = "Descending sort" })
                Text("Descending", modifier = Modifier.padding(start = 12.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = options.hideRead, onCheckedChange = { update(options.copy(hideRead = it)) }, modifier = Modifier.semantics { contentDescription = "Hide read books" })
                Text("Hide read books", modifier = Modifier.padding(start = 12.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = options.groupLabels, onCheckedChange = { update(options.copy(groupLabels = it)) }, modifier = Modifier.semantics { contentDescription = "Group by label" })
                Text("Group by label", modifier = Modifier.padding(start = 12.dp))
            }
            val authors = shelf.authors
            val labels = shelf.labels
            if (authors.isNotEmpty()) {
                SecondaryButton(onClick = { showAuthors = !showAuthors }) {
                    Text(if (showAuthors) "Hide authors" else "Show authors (${options.authors.size} selected)")
                }
                if (showAuthors) authors.forEach { author -> SelectionRow(author, author in options.authors) { selected -> update(options.copy(authors = if (selected) options.authors + author else options.authors - author)) } }
            }
            if (labels.isNotEmpty()) Text("Labels", style = MaterialTheme.typography.titleSmall)
            labels.forEach { label -> SelectionRow(label, label in options.labels) { selected -> update(options.copy(labels = if (selected) options.labels + label else options.labels - label)) } }
            onSyncLabels?.let { sync -> SecondaryButton(onClick = sync) { Text("Sync personal labels") } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EpubImportSheet(
    newEditionLookup: (CoroutineScope) -> EpubEditionLookup,
    showingTutorial: Boolean,
    onOpenTutorial: () -> Unit,
    link: String,
    savedCoordinates: Set<String>,
    onSelectEdition: (BookSummary) -> Unit,
    onLinkChange: (String) -> Unit,
    onChooseFiles: () -> Unit,
    onImportLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lookup = remember(scope) { newEditionLookup(scope) }
    val state by lookup.uiState.collectAsStateWithLifecycle()
    val editionListState = rememberLazyListState()
    if (showingTutorial) return
    fun dismiss() {
        lookup.cancel()
        onDismiss()
    }
    fun download() {
        lookup.cancel()
        onImportLink()
    }
    ModalBottomSheet(
        onDismissRequest = ::dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        if (state.editions.isNotEmpty()) {
            LazyColumn(
                state = editionListState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text("Choose an edition", style = MaterialTheme.typography.titleLarge)
                }
                item {
                    Button(onClick = ::download, modifier = Modifier.fillMaxWidth()) {
                        Text("Import EPUB for offline reading")
                    }
                }
                item { EpubTutorialButton(onOpenTutorial) }
                item { Text("Nostr editions", style = MaterialTheme.typography.titleMedium) }
                items(state.editions, key = { it.coordinate }) { book ->
                    NostrEditionButton(book, state.names[book.pubkey], book.coordinate in savedCoordinates) { onSelectEdition(book) }
                }
                item {
                    SecondaryButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                }
            }
            return@ModalBottomSheet
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Import EPUB", style = MaterialTheme.typography.titleLarge)
            if (state.searching) {
                LoadingInline("Looking for Nostr editions…")
                Button(
                    onClick = ::download,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Import EPUB for offline reading") }
                SecondaryButton(onClick = ::dismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                return@Column
            }
            SecondaryButton(onClick = onChooseFiles, modifier = Modifier.fillMaxWidth()) {
                Text("Choose local files")
            }
            EpubLinkField(link, onLinkChange)
            Button(
                onClick = { lookup.submit(link, onImportLink) },
                enabled = link.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Import from link")
            }
            EpubTutorialButton(onOpenTutorial)
            SecondaryButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun EpubTutorialButton(onClick: () -> Unit) {
    SecondaryButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.tutorial_epub_help))
    }
}

@Composable
internal fun EpubLinkField(link: String, onLinkChange: (String) -> Unit, readOnly: Boolean = false) {
    OutlinedTextField(
        value = link,
        onValueChange = onLinkChange,
        readOnly = readOnly,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("EPUB link") },
        supportingText = { Text("Public HTTPS download link") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        singleLine = true,
    )
}

@Composable
private fun NostrEditionButton(book: BookSummary, name: String?, saved: Boolean, onClick: () -> Unit) {
    val npub = remember(book.pubkey) { shortNpub(book.pubkey) }
    val publisher = name?.let { "$it ($npub)" } ?: npub
    NostrEditionCard(book, publisher, saved, onClick)
}

@Composable
internal fun NostrEditionCard(book: BookSummary, publisher: String, saved: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium)
            Text("Publisher: $publisher", style = MaterialTheme.typography.bodyMedium)
            val details = listOfNotNull(
                book.languages.joinToString().ifBlank { null },
                book.version,
                book.releaseDate,
                if (book.isAudiobook) "Audiobook" else null,
            )
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            Text(if (saved) "Open in My Books" else "Save and open", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SelectionRow(label: String, selected: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = selected, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = label })
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
