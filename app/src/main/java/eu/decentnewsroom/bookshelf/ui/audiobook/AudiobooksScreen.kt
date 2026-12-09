package eu.decentnewsroom.bookshelf.ui.audiobook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadPhase
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadStatus
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.components.Notice

@Composable
internal fun AudiobooksScreen(
    downloads: Collection<AudiobookDownloadStatus>,
    savedCoordinates: Set<String>,
    error: String?,
    onOpen: (BookSummary) -> Unit,
    onOpenDownload: (BookSummary) -> Unit,
    onBookActions: (BookSummary) -> Unit,
    onCancelDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onRemoveDownload: (String) -> Unit,
) {
    val (available, pending) = remember(downloads) {
        downloads.sortedBy { it.book.title }.partition(AudiobookDownloadStatus::canOpenOffline)
    }
    var pendingRemoval by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "Audiobooks",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            error?.let { Notice(it) }
        }
        if (downloads.isEmpty()) {
            item {
                Notice("Open an audiobook and tap Download audiobook to listen offline.")
            }
        }
        listOf("Available offline" to available, "Download activity" to pending).forEach { (title, entries) ->
            if (entries.isNotEmpty()) item {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
            items(entries, key = { it.book.coordinate }) { download ->
                val book = download.book
                AudiobookDownloadCard(
                    download = download,
                    isSaved = book.coordinate in savedCoordinates,
                    onOpen = { if (download.canOpenOffline) onOpenDownload(book) else onOpen(book) },
                    onBookActions = { onBookActions(book) },
                    onCancel = { onCancelDownload(book.coordinate) },
                    onRetry = { onRetryDownload(book.coordinate) },
                    onRemove = { pendingRemoval = book.coordinate },
                )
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

@Composable
private fun AudiobookDownloadCard(
    download: AudiobookDownloadStatus,
    isSaved: Boolean,
    onOpen: () -> Unit,
    onBookActions: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    val inProgress = when (download.phase) {
        AudiobookDownloadPhase.QUEUED, AudiobookDownloadPhase.DOWNLOADING, AudiobookDownloadPhase.WAITING_FOR_NETWORK -> true
        AudiobookDownloadPhase.COMPLETE, AudiobookDownloadPhase.PARTIAL, AudiobookDownloadPhase.FAILED -> false
    }
    val count = "${download.completedTrackCount} of ${download.totalTrackCount} chapters downloaded"
    val status = when (download.phase) {
        AudiobookDownloadPhase.QUEUED -> "$count · Queued"
        AudiobookDownloadPhase.DOWNLOADING -> "$count · Downloading"
        AudiobookDownloadPhase.WAITING_FOR_NETWORK -> "$count · Waiting for internet"
        AudiobookDownloadPhase.COMPLETE, AudiobookDownloadPhase.PARTIAL -> count
        AudiobookDownloadPhase.FAILED -> "$count · Download interrupted"
    }

    Column {
        BookCard(download.book, isSaved = isSaved, onOpen = onOpen, onLongPress = onBookActions)
        Column(Modifier.padding(horizontal = 14.dp)) {
            Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (download.previousCopyAvailable) {
                Text("Previous copy available offline", style = MaterialTheme.typography.bodySmall)
            }
            download.failureMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        Row {
            if (inProgress) {
                TextButton(onClick = onCancel) { Text("Cancel download") }
            } else {
                if (download.phase == AudiobookDownloadPhase.FAILED) {
                    TextButton(onClick = onRetry) { Text("Retry download") }
                }
                TextButton(onClick = onRemove) { Text("Remove download") }
            }
        }
    }
}
