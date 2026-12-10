package eu.decentnewsroom.bookshelf.ui.audiobook

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadPhase
import eu.decentnewsroom.bookshelf.data.audiobook.AudiobookDownloadStatus
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.playback.AudiobookPlayback
import eu.decentnewsroom.bookshelf.ui.books.BookCover
import eu.decentnewsroom.bookshelf.ui.reader.ReaderMenuCard
import eu.decentnewsroom.bookshelf.ui.reader.ReaderNavigationCard
import eu.decentnewsroom.bookshelf.ui.reader.ReaderSaveAction
import eu.decentnewsroom.bookshelf.ui.theme.ReaderColors
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AudiobookScreen(
    detail: BookDetail,
    colors: ReaderColors,
    isSaved: Boolean,
    initialChapterIndex: Int?,
    playback: AudiobookPlayback,
    download: AudiobookDownloadStatus?,
    isDownloaded: (BookChapter) -> Boolean,
    isOnline: Boolean,
    isRefreshingPlaylist: Boolean,
    isRetryingChapters: Boolean,
    onBack: () -> Unit,
    onToggleSaved: () -> Unit,
    onBookActions: () -> Unit,
    onDownload: () -> Unit,
    onRetryDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onRefreshPlaylist: () -> Unit,
    onRetryChapters: () -> Unit,
) {
    val player by playback.state.collectAsStateWithLifecycle()
    var showPlaybackSettings by rememberSaveable { mutableStateOf(false) }
    val controlsActive = remember(detail, player.activeBook) {
        val active = player.activeBook
        active != null && active.summary.id == detail.summary.id && active.summary.coordinate == detail.summary.coordinate &&
            active.chapters.map { it.occurrenceKey to it.id } == detail.chapters.map { it.occurrenceKey to it.id }
    }
    val tracks = remember(detail.chapters) { detail.chapters.filter { it.audio != null } }
    val downloadedKeys = remember(detail.chapters, download) {
        tracks.filter(isDownloaded).mapTo(HashSet()) { it.occurrenceKey }
    }
    val requestedKey = initialChapterIndex?.let(detail.chapters::getOrNull)?.occurrenceKey
    val selection = remember(detail, requestedKey, player.activeBook, isOnline, download) {
        playback.initialSelection(detail, requestedKey)
    }
    val current = tracks.firstOrNull {
        it.occurrenceKey == if (controlsActive) player.activeChapterKey else selection.chapterKey
    } ?: tracks.firstOrNull()
    val positionMs = if (controlsActive) player.positionMs else selection.positionMs
    val durationMs = (if (controlsActive) player.durationMs else null)
        ?: current?.audio?.durationSeconds?.times(1_000)
    val totalTime = remember(detail, tracks) {
        detail.summary.audioDurationSeconds ?: tracks
            .takeIf { it.isNotEmpty() && detail.summary.sectionStreamKnown && !detail.truncated &&
                it.size == detail.chapters.size && it.all { chapter -> chapter.audio?.durationSeconds != null } }
            ?.sumOf { checkNotNull(it.audio?.durationSeconds) }
    }
    val currentIndex = tracks.indexOfFirst { it.occurrenceKey == current?.occurrenceKey }
    val currentPlayable = current != null && (isOnline || current.occurrenceKey in downloadedKeys)
    val canReplay = controlsActive && player.isEnded && (isOnline || downloadedKeys.isNotEmpty())
    val canToggle = controlsActive && player.playWhenReady || currentPlayable || canReplay
    val playbackError = player.error.takeIf { controlsActive }

    fun selectTrack(chapter: BookChapter) {
        if (controlsActive && player.activeChapterKey == chapter.occurrenceKey && !player.isEnded) {
            if (!player.playWhenReady) playback.toggle()
        } else {
            playback.play(detail, chapter.occurrenceKey, 0)
        }
    }

    if (showPlaybackSettings) {
        PlaybackSettingsSheet(
            speed = player.speed,
            autoPlay = player.autoPlay,
            onSpeedChanged = playback::setSpeed,
            onAutoPlayChanged = playback::setAutoPlay,
            onDismiss = { showPlaybackSettings = false },
        )
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        ReaderNavigationCard(
            colors = colors,
            onBack = onBack,
            onBookActions = onBookActions,
            settingsAction = {
                FilledTonalIconButton(
                    onClick = { showPlaybackSettings = true },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Filled.Speed, contentDescription = "Playback settings")
                }
            },
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            ReaderSaveAction(isSaved, onToggleSaved)
        }

        BoxWithConstraints(Modifier.weight(1f)) {
            val playerMaxHeight = maxHeight * 0.65f
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BookCover(detail.summary, Modifier.size(width = 94.dp, height = 132.dp), readingPresentation = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(detail.summary.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                            detail.summary.authors.takeIf { it.isNotEmpty() }?.let {
                                Text(it.joinToString(", "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            totalTime?.let {
                                Text("${audioTime(it)} total", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                if (current != null) {
                    stickyHeader(key = "audiobook-player") {
                        Box(
                            Modifier.fillMaxWidth()
                                .background(colors.background)
                                .padding(vertical = 4.dp),
                        ) {
                            AudiobookControls(
                                colors = colors,
                                chapter = current,
                                title = chapterTitle(detail.summary.title, current.title),
                                positionMs = positionMs,
                                durationMs = durationMs,
                                isPlaying = controlsActive && player.playWhenReady,
                                isBuffering = controlsActive && player.isBuffering,
                                isEnded = controlsActive && player.isEnded,
                                canToggle = canToggle,
                                canSeek = controlsActive && player.canSeek && currentPlayable,
                                previousEnabled = controlsActive && currentIndex > 0,
                                nextEnabled = controlsActive && currentIndex >= 0 && currentIndex < tracks.lastIndex,
                                onToggle = {
                                    when {
                                        canReplay -> {
                                            val first = tracks.firstOrNull { isOnline || it.occurrenceKey in downloadedKeys }
                                            if (first != null) playback.play(detail, first.occurrenceKey, 0)
                                        }
                                        playbackError != null -> playback.retry()
                                        controlsActive -> playback.toggle()
                                        else -> playback.play(detail, current.occurrenceKey, selection.positionMs)
                                    }
                                },
                                onSeek = playback::seekTo,
                                onSkip = playback::skipBy,
                                onPrevious = playback::previous,
                                onNext = playback::next,
                                modifier = Modifier.heightIn(max = playerMaxHeight),
                            )
                        }
                    }
                }
                if (playbackError != null || current != null && !currentPlayable) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                playbackError ?: "Connect to the internet to play this chapter.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (playbackError != null) {
                                TextButton(onClick = playback::retry, enabled = currentPlayable) { Text("Retry playback") }
                            }
                        }
                    }
                }
                if (tracks.isNotEmpty() || download != null) {
                    item {
                        AudiobookDownloadPanel(
                            detail, download, isOnline, isRefreshingPlaylist, isRetryingChapters, onDownload, onRetryDownload,
                            onCancelDownload, onRemoveDownload, onRefreshPlaylist,
                        )
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Chapters", Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        )
                        if (detail.hasRetryableChapters) {
                            OfflineAction(
                                icon = Icons.Outlined.Refresh,
                                label = if (isRetryingChapters) "Retrying missing chapters" else "Retry missing chapters",
                                enabled = isOnline && !isRefreshingPlaylist && !isRetryingChapters,
                                showSpinner = isRetryingChapters,
                                onClick = onRetryChapters,
                            )
                        }
                    }
                    val message = when {
                        detail.hasRetryableChapters || detail.truncated || !detail.summary.sectionStreamKnown ->
                            "Some chapters could not be loaded."
                        tracks.isEmpty() -> "No playable audio is available for this audiobook."
                        else -> null
                    }
                    message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(detail.chapters, key = { it.occurrenceKey }) { chapter ->
                    val local = chapter.occurrenceKey in downloadedKeys
                    ChapterRow(
                        chapter = chapter,
                        title = chapterTitle(detail.summary.title, chapter.title),
                        isCurrent = current?.occurrenceKey == chapter.occurrenceKey,
                        isDownloaded = local,
                        isEnabled = chapter.audio != null && (isOnline || local),
                        onClick = { selectTrack(chapter) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AudiobookControls(
    colors: ReaderColors,
    chapter: BookChapter,
    title: String,
    positionMs: Long,
    durationMs: Long?,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    canToggle: Boolean,
    canSeek: Boolean,
    previousEnabled: Boolean,
    nextEnabled: Boolean,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isSeeking by remember(chapter.occurrenceKey) { mutableStateOf(false) }
    var seekFraction by remember(chapter.occurrenceKey) { mutableFloatStateOf(0f) }
    val duration = durationMs?.takeIf { it > 0 }
    val displayPosition = if (isSeeking && duration != null) (seekFraction * duration).toLong() else positionMs

    ReaderMenuCard(colors, modifier) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            chapter.audio?.narrator?.let {
                Text("Read by $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Slider(
                value = if (isSeeking) seekFraction else duration?.let { (positionMs.toDouble() / it).toFloat().coerceIn(0f, 1f) } ?: 0f,
                onValueChange = {
                    isSeeking = true
                    seekFraction = it
                },
                onValueChangeFinished = {
                    if (isSeeking && duration != null) onSeek((seekFraction * duration).toLong())
                    isSeeking = false
                },
                enabled = canSeek && duration != null,
                modifier = Modifier.semantics { contentDescription = "Playback position" },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(audioTime(displayPosition / 1_000), style = MaterialTheme.typography.labelMedium)
                Text(duration?.let { audioTime(it / 1_000) } ?: "—", style = MaterialTheme.typography.labelMedium)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaybackControl(Icons.Default.SkipPrevious, "Previous chapter", previousEnabled, onPrevious)
                PlaybackControl(Icons.Default.FastRewind, "Back 15 seconds", canSeek) { onSkip(-15_000) }
                Surface(
                    modifier = Modifier.size(56.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    IconButton(enabled = canToggle, onClick = onToggle) {
                        val label = when {
                            isEnded -> "Replay audiobook"
                            isPlaying -> "Pause"
                            else -> "Play"
                        }
                        if (isBuffering && isPlaying) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(34.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                                Icon(Icons.Default.Pause, label, Modifier.size(20.dp))
                            }
                        } else Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, label, Modifier.size(32.dp))
                    }
                }
                PlaybackControl(Icons.Default.FastForward, "Forward 15 seconds", canSeek) { onSkip(15_000) }
                PlaybackControl(Icons.Default.SkipNext, "Next chapter", nextEnabled, onNext)
            }
        }
    }
}

@Composable
private fun PlaybackControl(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(icon, contentDescription = label) }
}

@Composable
private fun AudiobookDownloadPanel(
    detail: BookDetail,
    download: AudiobookDownloadStatus?,
    isOnline: Boolean,
    isRefreshing: Boolean,
    isRetryingChapters: Boolean,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onRefresh: () -> Unit,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    val inProgress = when (download?.phase) {
        AudiobookDownloadPhase.QUEUED, AudiobookDownloadPhase.DOWNLOADING, AudiobookDownloadPhase.WAITING_FOR_NETWORK -> true
        else -> false
    }
    val canDownload = detail.chapters.any { it.audio != null }
    val canUpdate = canDownload && detail.summary.sectionStreamKnown && !detail.truncated && detail.missingChapterCount == 0
    val isCurrent = remember(download?.playlistRevision, detail) { download?.isCurrent(detail) == true }
    val offersUpdate = download != null && !isCurrent && canUpdate
    val completedPlayable = download?.completedTrackCount ?: 0
    val remaining = detail.chapters.count { it.audio != null } - completedPlayable
    val playlistComplete = detail.summary.sectionStreamKnown && !detail.truncated && detail.chapters.all { it.audio != null }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Offline listening", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (!inProgress && (download == null && canDownload || offersUpdate)) {
                OfflineAction(
                    icon = Icons.Outlined.Download,
                    label = if (offersUpdate) "Update download" else "Download audiobook",
                    enabled = !offersUpdate || isOnline,
                    emphasized = true,
                    onClick = onDownload,
                )
            }
            if (download != null) {
                OfflineAction(
                    icon = Icons.Outlined.Refresh,
                    label = if (isRefreshing) "Refreshing playlist…" else "Refresh playlist",
                    enabled = isOnline && !inProgress && !isRefreshing && !isRetryingChapters,
                    showSpinner = isRefreshing,
                    onClick = onRefresh,
                )
                if (!inProgress) {
                    OfflineAction(
                        icon = Icons.Outlined.Delete,
                        label = "Remove download",
                        onClick = { confirmRemove = true },
                    )
                }
            }
        }
        if (download != null) {
            val label = when (download.phase) {
                AudiobookDownloadPhase.QUEUED -> "Download queued"
                AudiobookDownloadPhase.DOWNLOADING -> "Downloading audiobook"
                AudiobookDownloadPhase.WAITING_FOR_NETWORK -> "Waiting for internet"
                AudiobookDownloadPhase.COMPLETE -> if (playlistComplete && isCurrent) "Available offline" else "Downloaded chapters available offline"
                AudiobookDownloadPhase.PARTIAL -> if (isCurrent && remaining <= 0) "Downloaded chapters available offline" else "Partial download"
                AudiobookDownloadPhase.FAILED -> "Download interrupted"
            }
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text("${download.completedTrackCount} of ${download.totalTrackCount} chapters downloaded",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            download.failureMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (inProgress && download.totalTrackCount > 0) {
                LinearProgressIndicator(
                    progress = { (download.completedTrackCount.toFloat() / download.totalTrackCount).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
            }
            if (download.previousCopyAvailable) {
                Text("The previous download is available in Audiobooks.", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (inProgress) {
            TextButton(onClick = onCancel) { Text("Cancel download") }
        } else if (!offersUpdate && (download?.phase == AudiobookDownloadPhase.FAILED ||
                download?.phase == AudiobookDownloadPhase.PARTIAL && remaining > 0)
        ) {
            Button(onClick = onRetry) { Text("Retry download") }
        }
    }
    if (confirmRemove) {
        ConfirmAudiobookRemoval(
            onDismiss = { confirmRemove = false },
            onRemove = {
                confirmRemove = false
                onRemove()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    showSpinner: Boolean = false,
) {
    val content: @Composable () -> Unit = {
        if (showSpinner) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp).semantics { contentDescription = label },
                strokeWidth = 2.dp,
            )
        } else {
            Icon(icon, contentDescription = label)
        }
    }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(positioning = TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        val modifier = Modifier.size(48.dp)
        if (emphasized) {
            FilledTonalIconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
        } else {
            IconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
        }
    }
}

@Composable
internal fun ConfirmAudiobookRemoval(onDismiss: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove audiobook download?") },
        text = { Text("You’ll need an internet connection to listen again. Your listening position stays saved.") },
        confirmButton = { TextButton(onClick = onRemove) { Text("Remove") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ChapterRow(
    chapter: BookChapter,
    title: String,
    isCurrent: Boolean,
    isDownloaded: Boolean,
    isEnabled: Boolean,
    onClick: () -> Unit,
) {
    val media = chapter.audio
    val status = when {
        !chapter.available -> "Chapter not loaded"
        media == null -> "Audio unavailable"
        isDownloaded -> "Downloaded"
        !isEnabled -> "Internet required"
        else -> null
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().semantics { selected = isCurrent },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(enabled = isEnabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isCurrent) {
                Icon(Icons.Default.Headphones, contentDescription = null, modifier = Modifier.size(24.dp))
            } else {
                Text(chapter.position.toString(), modifier = Modifier.size(width = 24.dp, height = 20.dp),
                    style = MaterialTheme.typography.labelLarge)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium)
                media?.narrator?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            media?.durationSeconds?.let { Text(audioTime(it), style = MaterialTheme.typography.labelLarge) }
            if (isDownloaded) Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun AudiobookMiniPlayer(playback: AudiobookPlayback, onOpen: () -> Unit) {
    val player by playback.state.collectAsStateWithLifecycle()
    val book = player.activeBook ?: return
    val chapter = book.chapters.firstOrNull { it.occurrenceKey == player.activeChapterKey }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Column {
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BookCover(book.summary, Modifier.size(width = 32.dp, height = 44.dp), readingPresentation = null)
                    Column(Modifier.weight(1f)) {
                        Text(book.summary.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        chapter?.let {
                            Text(chapterTitle(book.summary.title, it.title), style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                IconButton(onClick = {
                    when {
                        player.isEnded -> onOpen()
                        player.error != null -> playback.retry()
                        else -> playback.toggle()
                    }
                }) {
                    Icon(
                        if (player.playWhenReady) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (player.playWhenReady) "Pause audiobook" else "Play audiobook",
                    )
                }
            }
        }
    }
}

internal fun audioTime(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    val hours = seconds / 3_600
    val minutes = seconds / 60 % 60
    return if (hours > 0) String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds % 60)
    else String.format(Locale.getDefault(), "%d:%02d", minutes, seconds % 60)
}

private fun chapterTitle(bookTitle: String, title: String): String =
    title.removePrefix("$bookTitle — ").removePrefix("$bookTitle – ").ifBlank { title }
