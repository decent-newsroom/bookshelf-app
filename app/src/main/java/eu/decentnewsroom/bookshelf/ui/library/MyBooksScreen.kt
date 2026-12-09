package eu.decentnewsroom.bookshelf.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadPhase
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadStatus
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.audiobook.ConfirmAudiobookRemoval
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.components.Notice

@Composable
fun MyBooksScreen(
    books: List<BookSummary>,
    savedCoordinates: Set<String>,
    onOpen: (BookSummary) -> Unit,
    error: String?,
    onLongPress: (BookSummary) -> Unit,
    audiobookDownloads: List<AudiobookDownloadStatus>,
    onOpenDownload: (BookSummary) -> Unit,
    onCancelDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onRemoveDownload: (String) -> Unit,
) {
    var pendingRemoval by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("My Books", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            error?.let { Notice(it) }
        }
        item {
            Text("${books.size} books saved on this device.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (books.isEmpty()) item { Text("Save books from search results. They stay on this device even without a login.") }
        items(books, key = { "saved:${it.coordinate}" }) { book ->
            BookCard(book, savedCoordinates.contains(book.coordinate), { onOpen(book) }, { onLongPress(book) })
        }
        if (audiobookDownloads.isNotEmpty()) item {
            Text("Audiobook downloads", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        items(audiobookDownloads, key = { "download:${it.book.coordinate}" }) { download ->
            val book = download.book
            Column {
                BookCard(
                    book = book,
                    isSaved = book.coordinate in savedCoordinates,
                    onOpen = { if (download.canOpenOffline) onOpenDownload(book) else onOpen(book) },
                    onLongPress = { onLongPress(book) },
                )
                val progress = "${download.completedTrackCount}/${download.totalTrackCount} chapters downloaded"
                val status = when (download.phase) {
                    AudiobookDownloadPhase.QUEUED -> "$progress · Queued"
                    AudiobookDownloadPhase.DOWNLOADING -> "$progress · Downloading"
                    AudiobookDownloadPhase.WAITING_FOR_NETWORK -> "$progress · Waiting for internet"
                    AudiobookDownloadPhase.COMPLETE, AudiobookDownloadPhase.PARTIAL -> progress
                    AudiobookDownloadPhase.FAILED -> "$progress · Download interrupted"
                }
                Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (download.phase) {
                    AudiobookDownloadPhase.QUEUED, AudiobookDownloadPhase.DOWNLOADING, AudiobookDownloadPhase.WAITING_FOR_NETWORK ->
                        TextButton(onClick = { onCancelDownload(book.coordinate) }) { Text("Cancel download") }
                    AudiobookDownloadPhase.FAILED -> {
                        download.failureMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        TextButton(onClick = { onRetryDownload(book.coordinate) }) { Text("Retry download") }
                        TextButton(onClick = { pendingRemoval = book.coordinate }) { Text("Remove download") }
                    }
                    else -> TextButton(onClick = { pendingRemoval = book.coordinate }) { Text("Remove download") }
                }
            }
        }
    }
    pendingRemoval?.let { coordinate ->
        ConfirmAudiobookRemoval(
            onDismiss = { pendingRemoval = null },
            onRemove = {
                pendingRemoval = null
                onRemoveDownload(coordinate)
            },
        )
    }
}
