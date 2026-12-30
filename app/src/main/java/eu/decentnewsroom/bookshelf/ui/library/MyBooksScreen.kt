package eu.decentnewsroom.bookshelf.ui.library

import android.content.Context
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromUrl
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.epub.EpubReadingStore
import eu.decentnewsroom.bookshelf.ui.books.LocalEpubBookCard
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.R
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialScreen
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialTopic
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.BookActionRow
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.components.Notice
import eu.decentnewsroom.bookshelf.ui.components.LoadingInline
import eu.decentnewsroom.bookshelf.ui.components.shortNpub
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.components.SwipeToRemove
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class LibrarySort(val title: String) { INDEX("Bookshelf order"), TITLE("Title"), AUTHOR("Author"), PROGRESS("Percentage read"), OPENED("Last opened") }

private enum class LibrarySheet { ACTIONS, FILTERS, SEARCH, EPUB_IMPORT }

internal data class LibraryOptions(
    val query: String = "",
    val sort: LibrarySort = LibrarySort.INDEX,
    val descending: Boolean = false,
    val authors: Set<String> = emptySet(),
    val labels: Set<String> = emptySet(),
    val hideRead: Boolean = false,
    val groupLabels: Boolean = false,
) {
    val hasFilters get() = query.isNotBlank() || authors.isNotEmpty() || labels.isNotEmpty() || hideRead
    fun clearFilters() = copy(query = "", authors = emptySet(), labels = emptySet(), hideRead = false)
    fun selectSort(value: LibrarySort) = copy(sort = value, descending = value == LibrarySort.OPENED)
}

private class LibraryOptionsStore(context: Context) {
    private val prefs = context.getSharedPreferences("bookshelf_my_books_options", Context.MODE_PRIVATE)
    fun read() = LibraryOptions(
        query = prefs.getString("query", "").orEmpty(),
        sort = LibrarySort.entries.firstOrNull { it.name == prefs.getString("sort", null) } ?: LibrarySort.INDEX,
        descending = prefs.getBoolean("descending", false),
        authors = prefs.getStringSet("authors", emptySet()).orEmpty().toSet(),
        labels = prefs.getStringSet("labels", emptySet()).orEmpty().toSet(),
        hideRead = prefs.getBoolean("hide_read", false),
        groupLabels = prefs.getBoolean("group_labels", false),
    )
    fun write(value: LibraryOptions) {
        prefs.edit().putString("query", value.query).putString("sort", value.sort.name)
            .putBoolean("descending", value.descending).putStringSet("authors", value.authors.toSet())
            .putStringSet("labels", value.labels.toSet()).putBoolean("hide_read", value.hideRead)
            .putBoolean("group_labels", value.groupLabels).apply()
    }
}

internal fun projectMyBooks(
    books: List<BookSummary>, options: LibraryOptions, labelsByBook: Map<String, Set<String>>,
    presentations: Map<String, BookReadingPresentation>, progress: Map<String, ReadingProgress>,
    contentMatches: Set<String> = emptySet(),
    audiobookOpenedAt: Map<String, Long> = emptyMap(),
): List<BookSummary> {
    return projectShelf(
        books.map { book ->
            ShelfRow.Saved(
                book,
                labelsByBook[book.coordinate].orEmpty(),
                presentations[book.coordinate]?.percentage?.toFloat(),
                presentations[book.coordinate]?.isComplete == true,
                (if (book.isAudiobook) audiobookOpenedAt[book.coordinate] else progress[book.coordinate]?.updatedAtMillis)?.takeIf { it > 0 },
            )
        },
        options,
        contentMatches,
    ).map { (it as ShelfRow.Saved).book }
}

internal sealed interface ShelfRow {
    val id: ReaderPublicationId
    val title: String
    val authors: List<String>
    val labels: Set<String>
    val percentage: Float?
    val complete: Boolean
    val openedAt: Long?

    data class Saved(
        val book: BookSummary,
        override val labels: Set<String>,
        override val percentage: Float?,
        override val complete: Boolean,
        override val openedAt: Long?,
    ) : ShelfRow {
        override val id = ReaderPublicationId.Nostr(book.coordinate)
        override val title get() = book.title
        override val authors get() = book.authors
    }

    data class Local(val book: EpubBook, override val percentage: Float? = null, override val openedAt: Long? = null) : ShelfRow {
        override val id = ReaderPublicationId.LocalEpub(book.id)
        override val title get() = book.title
        override val authors get() = listOf(book.author)
        override val labels get() = emptySet<String>()
        override val complete get() = percentage == 100f
    }
}

internal fun projectShelf(rows: List<ShelfRow>, options: LibraryOptions, contentMatches: Set<String> = emptySet()): List<ShelfRow> {
    val query = options.query.trim()
    val filtered = rows.filter { row ->
        (query.isEmpty() || row.title.contains(query, true) || row.authors.any { it.contains(query, true) } ||
            (row is ShelfRow.Saved && row.book.coordinate in contentMatches)) &&
            (options.authors.isEmpty() || row.authors.any { it in options.authors }) &&
            (options.labels.isEmpty() || row.labels.any { it in options.labels }) &&
            (!options.hideRead || !row.complete)
    }
    if (options.sort == LibrarySort.INDEX) return if (options.descending) filtered.reversed() else filtered
    fun key(row: ShelfRow): Comparable<*>? = when (options.sort) {
        LibrarySort.INDEX -> null
        LibrarySort.TITLE -> row.title.lowercase()
        LibrarySort.AUTHOR -> row.authors.firstOrNull()?.takeIf { it.isNotBlank() }?.lowercase()
        LibrarySort.PROGRESS -> row.percentage
        LibrarySort.OPENED -> row.openedAt
    }
    return filtered.sortedWith { a, b ->
        val first = key(a)
        val second = key(b)
        val order = when {
            first == null && second == null -> 0
            first == null -> 1
            second == null -> -1
            else -> {
                @Suppress("UNCHECKED_CAST")
                val value = (first as Comparable<Any>).compareTo(second)
                if (options.descending) -value else value
            }
        }
        if (order != 0) order else compareValuesBy(a, b, { it.title.lowercase() }, {
            when (val id = it.id) {
                is ReaderPublicationId.Nostr -> id.coordinate
                is ReaderPublicationId.LocalEpub -> id.sha256
            }
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MyBooksScreen(
    books: List<BookSummary>, savedCoordinates: Set<String>, onOpen: (BookSummary) -> Unit,
    error: String?, onLongPress: (BookSummary) -> Unit, onRemove: (BookSummary) -> Unit,
    presentations: Map<String, BookReadingPresentation> = emptyMap(),
    readingProgress: Map<String, ReadingProgress> = emptyMap(),
    audiobookOpenedAt: Map<String, Long> = emptyMap(),
    labelsByBook: Map<String, Set<String>> = emptyMap(),
    onEditLabels: (BookSummary) -> Unit = {},
    onSyncLabels: (() -> Unit)? = null,
    epubRepository: EpubRepository,
    epubReadingStore: EpubReadingStore,
    onOpenEpub: (ReaderPublicationId.LocalEpub) -> Unit,
    onImportNostrBook: (BookSummary) -> Unit,
) {
    val context = LocalContext.current
    var epubRows by remember(epubRepository) { mutableStateOf(emptyList<ShelfRow.Local>()) }
    var epubError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var epubLink by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    suspend fun refreshEpubs() {
        epubRows = epubRepository.books().map { book ->
            val position = epubReadingStore.position(book.id)
            ShelfRow.Local(book, position?.fraction?.times(100f), position?.updatedAtMillis)
        }
    }
    LaunchedEffect(epubRepository) { refreshEpubs() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            importing = true
            epubError = null
            try {
                val failures = mutableListOf<String>()
                uris.forEachIndexed { index, uri ->
                    try {
                        epubRepository.importEpub(uri)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        failures += "EPUB ${index + 1}  -  ${failure.message ?: "Could not import this file."}"
                    }
                }
                refreshEpubs()
                epubError = failures.joinToString("\n").takeIf { it.isNotBlank() }
            } finally {
                importing = false
            }
        }
    }
    val allBooks = remember(books, epubRows, labelsByBook, presentations, readingProgress, audiobookOpenedAt) {
        books.map { book ->
            ShelfRow.Saved(
                book,
                labelsByBook[book.coordinate].orEmpty(),
                presentations[book.coordinate]?.percentage?.toFloat(),
                presentations[book.coordinate]?.isComplete == true,
                (if (book.isAudiobook) audiobookOpenedAt[book.coordinate] else readingProgress[book.coordinate]?.updatedAtMillis)?.takeIf { it > 0 },
            )
        } + epubRows
    }
    val store = remember(context) { LibraryOptionsStore(context.applicationContext) }
    var options by remember(store) { mutableStateOf(store.read()) }
    var activeSheet by rememberSaveable { mutableStateOf<LibrarySheet?>(null) }
    var showEpubTutorial by rememberSaveable { mutableStateOf(false) }
    var showAuthors by rememberSaveable { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<ShelfRow?>(null) }
    var contentMatches by remember { mutableStateOf(emptySet<String>()) }
    var searchingContents by remember { mutableStateOf(false) }
    fun update(value: LibraryOptions) { options = value; store.write(value) }
    LaunchedEffect(options.query, books) {
        contentMatches = emptySet()
        searchingContents = options.query.isNotBlank()
        if (searchingContents) {
            delay(250)
            contentMatches = AppGraph.offlineBookCache.findContentMatches(books.map { it.coordinate }, options.query)
            searchingContents = false
        }
    }
    val visible = remember(allBooks, options, contentMatches) {
        projectShelf(allBooks, options, contentMatches)
    }
    val groups = if (options.groupLabels) {
        val names = visible.flatMap { it.labels }.distinct().sortedBy { it.lowercase() }
        names.map { name -> name to visible.filter { name in it.labels } } +
            listOf("Unlabeled" to visible.filter { it.labels.isEmpty() }).filter { it.second.isNotEmpty() }
    } else listOf("" to visible)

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
            epubError?.let { message -> item { Notice(message) } }
            item { Text("${allBooks.size} books saved on this device.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (allBooks.isEmpty()) item { Text("Save books from search results or import an EPUB. They stay on this device even without a login.") }
            else if (visible.isEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (searchingContents) "Searching saved chapter contents…" else "No books match your filters.")
                    SecondaryButton(onClick = { update(options.clearFilters()) }) { Text("Clear filters") }
                }
            }
            groups.forEachIndexed { index, (name, groupBooks) ->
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
                    label = if (importing) "Importing EPUB…" else "Import EPUB",
                    onClick = { activeSheet = LibrarySheet.EPUB_IMPORT },
                    enabled = !importing,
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
            onSelectEdition = { book ->
                activeSheet = null
                epubError = null
                epubLink = ""
                onImportNostrBook(book)
            },
            onLinkChange = { epubLink = it },
            onDismiss = { activeSheet = null },
            onChooseFiles = {
                activeSheet = null
                picker.launch(arrayOf("application/epub+zip"))
            },
            onImportLink = {
                val link = epubLink
                activeSheet = null
                scope.launch {
                    importing = true
                    epubError = null
                    try {
                        epubRepository.importLink(link)
                        refreshEpubs()
                        epubLink = ""
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        epubError = failure.message ?: "Could not import this EPUB from the link."
                    } finally {
                        importing = false
                    }
                }
            },
        )
    }
    pendingRemoval?.let { book ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Remove from My Books?") },
            text = { Text(if (book is ShelfRow.Local) "Remove ${book.title} and its Bookshelf files, reading data, and cached formatting? The EPUB you imported will remain in its original location." else "Remove ${book.title} from My Books?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoval = null
                    when (book) {
                        is ShelfRow.Saved -> onRemove(book.book)
                        is ShelfRow.Local -> scope.launch {
                            try {
                                epubRepository.remove(book.book.id)
                                refreshEpubs()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                epubError = failure.message ?: "Could not remove this EPUB."
                            }
                        }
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
            val authors = (allBooks.flatMap { it.authors }.filter { it.isNotBlank() } + options.authors).distinct().sortedBy { it.lowercase() }
            val labels = (labelsByBook.values.flatten() + options.labels).distinct().sortedBy { it.lowercase() }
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
    var searching by remember { mutableStateOf(false) }
    var editions by remember { mutableStateOf(emptyList<BookSummary>()) }
    val editionListState = rememberLazyListState()
    if (showingTutorial) return
    fun dismiss() {
        searching = false
        onDismiss()
    }
    if (searching) {
        LaunchedEffect(link) {
            val matches = try {
                AppGraph.mercuryBooks.findGutenbergPublications(link)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            if (!searching) return@LaunchedEffect
            searching = false
            if (matches.isEmpty()) onImportLink() else editions = matches
        }
    }
    ModalBottomSheet(
        onDismissRequest = ::dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        if (editions.isNotEmpty()) {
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
                    Button(onClick = onImportLink, modifier = Modifier.fillMaxWidth()) {
                        Text("Import EPUB for offline reading")
                    }
                }
                item { EpubTutorialButton(onOpenTutorial) }
                item { Text("Nostr editions", style = MaterialTheme.typography.titleMedium) }
                items(editions, key = { it.coordinate }) { book ->
                    NostrEditionButton(book, book.coordinate in savedCoordinates) { onSelectEdition(book) }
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
            if (searching) {
                LoadingInline("Looking for Nostr editions…")
                Button(
                    onClick = {
                        searching = false
                        onImportLink()
                    },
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
                onClick = {
                    if (gutenbergIdFromUrl(link) == null) onImportLink() else searching = true
                },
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
private fun NostrEditionButton(book: BookSummary, saved: Boolean, onClick: () -> Unit) {
    val npub = remember(book.pubkey) { shortNpub(book.pubkey) }
    var name by remember(book.pubkey) { mutableStateOf<String?>(null) }
    LaunchedEffect(book.pubkey) {
        name = AppGraph.nostrProfiles.cachedProfile(book.pubkey)?.preferredName
    }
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
