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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.ui.epub.EpubReaderActivity
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.data.reader.ReadingProgress
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.components.Notice
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.components.SwipeToRemove
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class LibrarySort(val title: String) { INDEX("Bookshelf order"), TITLE("Title"), AUTHOR("Author"), PROGRESS("Percentage read"), OPENED("Last opened") }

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
    val query = options.query.trim()
    val filtered = books.filter { book ->
        (query.isEmpty() || book.title.contains(query, true) || book.authors.any { it.contains(query, true) } || book.coordinate in contentMatches) &&
            (options.authors.isEmpty() || book.authors.any { it in options.authors }) &&
            (options.labels.isEmpty() || labelsByBook[book.coordinate].orEmpty().any { it in options.labels }) &&
            (!options.hideRead || presentations[book.coordinate]?.isComplete != true)
    }
    if (options.sort == LibrarySort.INDEX) return if (options.descending) filtered.reversed() else filtered
    fun key(book: BookSummary): Comparable<*>? = when (options.sort) {
        LibrarySort.INDEX -> null
        LibrarySort.TITLE -> book.title.lowercase()
        LibrarySort.AUTHOR -> book.authors.firstOrNull()?.takeIf { it.isNotBlank() }?.lowercase()
        LibrarySort.PROGRESS -> presentations[book.coordinate]?.percentage
        LibrarySort.OPENED -> (if (book.isAudiobook) audiobookOpenedAt[book.coordinate] else progress[book.coordinate]?.updatedAtMillis)?.takeIf { it > 0 }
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
        if (order != 0) order else compareValuesBy(a, b, { it.title.lowercase() }, { it.coordinate })
    }
}

/** Local EPUBs follow saved publications in the default bookshelf order. */
internal fun mergeEpubBooks(books: List<BookSummary>, epubs: List<EpubBook>): List<BookSummary> =
    books + epubs.map { epub ->
        BookSummary(id = epub.id, coordinate = "local-epub:${epub.id}", pubkey = "", identifier = epub.id,
            title = epub.title, summary = null, authors = listOf(epub.author), coverImageUrl = null,
            sourceUrl = null, language = null, releaseDate = null, version = null, type = "EPUB",
            topics = emptyList(), relay = null, createdAt = 0, chapterCount = 0, chapterRefs = emptyList())
    }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MyBooksScreen(
    books: List<BookSummary>, savedCoordinates: Set<String>, onOpen: (BookSummary) -> Unit,
    error: String?, onLongPress: (BookSummary) -> Unit, onRemove: (BookSummary) -> Unit,
    presentations: Map<String, BookReadingPresentation> = emptyMap(),
    readingProgress: Map<String, ReadingProgress> = emptyMap(),
    audiobookOpenedAt: Map<String, Long> = emptyMap(),
    labelsByBook: Map<String, Set<String>> = emptyMap(),
    onEditLabels: (BookSummary) -> Unit = {},
    onSyncLabels: (() -> Unit)? = null,
    onOpenEpub: ((EpubBook) -> Unit)? = null,
) {
    val context = LocalContext.current
    val epubRepository = remember(context) { EpubRepository(context.applicationContext) }
    var epubBooks by remember(epubRepository) { mutableStateOf(epubRepository.books()) }
    var epubError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            importing = true
            epubError = null
            var failures = 0
            for (uri in uris) {
                try { epubRepository.importEpub(uri) } catch (e: CancellationException) { throw e } catch (e: Exception) { failures++ }
            }
            epubBooks = epubRepository.books()
            if (failures > 0) epubError = "Could not import $failures EPUB file(s)."
            importing = false
        }
    }
    val epubByCoordinate = remember(epubBooks) { epubBooks.associateBy { "local-epub:${it.id}" } }
    val allBooks = remember(books, epubBooks) { mergeEpubBooks(books, epubBooks) }
    val store = remember(context) { LibraryOptionsStore(context.applicationContext) }
    var options by remember(store) { mutableStateOf(store.read()) }
    var showMenu by rememberSaveable { mutableStateOf(false) }
    var showActions by remember { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showAuthors by rememberSaveable { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<BookSummary?>(null) }
    var contentMatches by remember { mutableStateOf(emptySet<String>()) }
    var searchingContents by remember { mutableStateOf(false) }
    fun update(value: LibraryOptions) { options = value; store.write(value) }
    LaunchedEffect(options.query, allBooks) {
        contentMatches = emptySet()
        searchingContents = options.query.isNotBlank()
        if (searchingContents) {
            delay(250)
            contentMatches = AppGraph.offlineBookCache.findContentMatches(books.map { it.coordinate }, options.query)
            searchingContents = false
        }
    }
    val visible = remember(allBooks, options, labelsByBook, presentations, readingProgress, contentMatches, audiobookOpenedAt) {
        projectMyBooks(allBooks, options, labelsByBook, presentations, readingProgress, contentMatches, audiobookOpenedAt)
    }
    val groups = if (options.groupLabels) {
        val names = visible.flatMap { labelsByBook[it.coordinate].orEmpty() }.distinct().sortedBy { it.lowercase() }
        names.map { name -> name to visible.filter { name in labelsByBook[it.coordinate].orEmpty() } } +
            listOf("Unlabeled" to visible.filter { labelsByBook[it.coordinate].isNullOrEmpty() }).filter { it.second.isNotEmpty() }
    } else listOf("" to visible)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                Column { Text(if (searchingContents) "Searching saved chapter contents…" else "No books match your filters."); TextButton(onClick = { update(options.clearFilters()) }) { Text("Clear filters") } }
            }
            groups.forEachIndexed { index, (name, groupBooks) ->
                if (options.groupLabels && groupBooks.isNotEmpty()) item(key = "group:$index:$name") {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                items(groupBooks, key = { "saved:$index:${it.coordinate}" }) { book ->
                    val epub = epubByCoordinate[book.coordinate]
                    val labels = labelsByBook[book.coordinate].orEmpty().sortedBy { it.lowercase() }
                    SwipeToRemove(label = "Remove ${book.title} from My Books", onRemove = { pendingRemoval = book }, swipeThresholdFraction = 0.75f) {
                        BookCard(book, epub != null || savedCoordinates.contains(book.coordinate), { if (epub != null) { if (onOpenEpub != null) onOpenEpub(epub) else context.startActivity(EpubReaderActivity.intent(context, epub.id)) } else onOpen(book) }, { if (epub == null) onLongPress(book) }, statusLabel = if (epub != null) "Local copy" else null, localCoverPath = epub?.coverPath, footer = {
                            if (labels.isNotEmpty()) FlowRow(
                                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                labels.forEach { label -> AssistChip(onClick = { onEditLabels(book) }, label = { Text(label) }, modifier = Modifier.semantics { contentDescription = "$label, edit labels for ${book.title}" }) }
                            }
                        })
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
            FloatingActionButton(onClick = { showActions = true }) {
                BadgedBox(badge = { if (options.hasFilters) Badge() }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = if (options.hasFilters) "My Books actions, filters active" else "My Books actions")
                }
            }
            DropdownMenu(
                expanded = showActions,
                onDismissRequest = { showActions = false },
                shape = MaterialTheme.shapes.medium,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                val actionColors = MenuDefaults.itemColors(
                    textColor = MaterialTheme.colorScheme.onSurface,
                    leadingIconColor = MaterialTheme.colorScheme.primary,
                )
                DropdownMenuItem(
                    text = { Text("Filter & sort") },
                    leadingIcon = { Icon(Icons.Outlined.FilterList, contentDescription = null) },
                    colors = actionColors,
                    onClick = { showActions = false; showMenu = true },
                )
                DropdownMenuItem(
                    text = { Text("Search") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    colors = actionColors,
                    onClick = { showActions = false; showSearch = true },
                )
                DropdownMenuItem(
                    text = { Text(if (importing) "Importing EPUB…" else "Import EPUB") },
                    leadingIcon = { Icon(Icons.Outlined.FileUpload, contentDescription = null) },
                    colors = actionColors,
                    enabled = !importing,
                    onClick = { showActions = false; picker.launch(arrayOf("application/epub+zip")) },
                )
            }
        }
    }
    pendingRemoval?.let { book ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Remove from My Books?") },
            text = { Text(if (book.coordinate in epubByCoordinate) "Remove ${book.title} and delete its local EPUB file?" else "Remove ${book.title} from My Books?") },
            confirmButton = { TextButton(onClick = { pendingRemoval = null; val epub = epubByCoordinate[book.coordinate]; if (epub != null) { epubRepository.remove(epub.id); epubBooks = epubRepository.books() } else onRemove(book) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Cancel") } },
        )
    }
    if (showSearch) ModalBottomSheet(onDismissRequest = { showSearch = false }) {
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
    if (showMenu) ModalBottomSheet(onDismissRequest = { showMenu = false }) {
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

@Composable
private fun SelectionRow(label: String, selected: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = selected, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = label })
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
