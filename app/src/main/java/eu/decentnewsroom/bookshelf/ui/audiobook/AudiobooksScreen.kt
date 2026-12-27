package eu.decentnewsroom.bookshelf.ui.audiobook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadPhase
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadStatus
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.playback.AudiobookListeningProgress
import eu.decentnewsroom.bookshelf.playback.AudiobookPlayback
import eu.decentnewsroom.bookshelf.ui.books.BookCard
import eu.decentnewsroom.bookshelf.ui.components.Notice
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.components.SwipeToRemove

@Composable
internal fun AudiobooksScreen(
    downloads: Collection<AudiobookDownloadStatus>,
    playback: AudiobookPlayback,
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
    val progressRevision by playback.listeningProgressChanges.collectAsStateWithLifecycle()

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
                val progress = remember(download.playbackPlaylist, progressRevision) {
                    playback.listeningProgress(download.playbackPlaylist)
                }
                val inProgress = download.phase in setOf(
                    AudiobookDownloadPhase.QUEUED,
                    AudiobookDownloadPhase.DOWNLOADING,
                    AudiobookDownloadPhase.WAITING_FOR_NETWORK,
                )
                val card: @Composable () -> Unit = { AudiobookDownloadCard(
                    download = download,
                    progress = progress,
                    isSaved = book.coordinate in savedCoordinates,
                    onOpen = { if (download.canOpenOffline) onOpenDownload(book) else onOpen(book) },
                    onBookActions = { onBookActions(book) },
                    onCancel = { onCancelDownload(book.coordinate) },
                    onRetry = { onRetryDownload(book.coordinate) },
                ) }
                if (inProgress) {
                    card()
                } else {
                    SwipeToRemove("Remove download for ${book.title}", onRemove = { pendingRemoval = book.coordinate }) { card() }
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

@Composable
private fun AudiobookDownloadCard(
    download: AudiobookDownloadStatus,
    progress: AudiobookListeningProgress?,
    isSaved: Boolean,
    onOpen: () -> Unit,
    onBookActions: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val inProgress = when (download.phase) {
        AudiobookDownloadPhase.QUEUED, AudiobookDownloadPhase.DOWNLOADING, AudiobookDownloadPhase.WAITING_FOR_NETWORK -> true
        AudiobookDownloadPhase.COMPLETE, AudiobookDownloadPhase.PARTIAL, AudiobookDownloadPhase.FAILED -> false
    }
    val count = "${download.completedTrackCount} of ${download.totalTrackCount} chapters downloaded"
    val status = when (download.phase) {
        AudiobookDownloadPhase.QUEUED -> "Queued"
        AudiobookDownloadPhase.DOWNLOADING -> "Downloading"
        AudiobookDownloadPhase.WAITING_FOR_NETWORK -> "Waiting for internet"
        AudiobookDownloadPhase.COMPLETE, AudiobookDownloadPhase.PARTIAL -> null
        AudiobookDownloadPhase.FAILED -> "Download interrupted"
    }

    BookCard(
        download.book,
        isSaved = isSaved,
        onOpen = onOpen,
        onLongPress = onBookActions,
        statusLabel = count,
        supportingContent = { ListeningProgress(progress) },
        footer = if (status != null || download.previousCopyAvailable || download.failureMessage != null || inProgress) {
            {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    status?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (download.previousCopyAvailable) {
                        Text("Previous copy available offline", style = MaterialTheme.typography.bodySmall)
                    }
                    download.failureMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (inProgress) {
                        SecondaryButton(onClick = onCancel) { Text("Cancel download") }
                    } else if (download.phase == AudiobookDownloadPhase.FAILED) {
                        SecondaryButton(onClick = onRetry) { Text("Retry download") }
                    }
                }
            }
        } else null,
    )
}

@Composable
private fun ListeningProgress(progress: AudiobookListeningProgress?) {
    val label = when {
        progress == null -> "Not started"
        progress.isFinished -> "Finished"
        progress.chapterNumber != null && progress.chapterCount != null ->
            "Chapter ${progress.chapterNumber} of ${progress.chapterCount} · ${audioTime(progress.positionMs / 1_000)}"
        progress.chapterTitle != null -> "${progress.chapterTitle} · ${audioTime(progress.positionMs / 1_000)}"
        else -> "In progress"
    }
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        progress?.fraction?.let { fraction ->
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(3.dp).semantics { contentDescription = "Listening progress" },
            )
        }
    }
}
