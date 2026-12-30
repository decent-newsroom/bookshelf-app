package eu.decentnewsroom.bookshelf.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.account.AccountUiState
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobookMiniPlayer
import eu.decentnewsroom.bookshelf.ui.narration.NarrationMiniPlayer
import eu.decentnewsroom.bookshelf.ui.books.BookOpeningScreen
import eu.decentnewsroom.bookshelf.ui.components.BookshelfBottomBar
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.Destination
import eu.decentnewsroom.bookshelf.ui.shell.ExternalSignerActions
import eu.decentnewsroom.bookshelf.ui.shell.SignerUiState
import eu.decentnewsroom.bookshelf.ui.shell.rememberBookShareActions
import eu.decentnewsroom.bookshelf.ui.shell.rememberExternalSignerActions
import eu.decentnewsroom.bookshelf.ui.shell.signerActions
import eu.decentnewsroom.bookshelf.ui.theme.BookshelfTheme
import kotlinx.coroutines.flow.StateFlow

/** Subscribe with the composition lifecycle, invalidating callers only when the selected value changes. */
@Composable
internal fun <T, R> StateFlow<T>.collectSelected(select: (T) -> R): State<R> {
    val source = collectAsStateWithLifecycle()
    return remember(source, select) { derivedStateOf(structuralEqualityPolicy()) { select(source.value) } }
}

@Composable
internal fun BookshelfHost.activeReading(): ReadingState {
    val signer by account.uiState.collectSelected { it.signerSession }
    val owner by reading.owner.collectAsStateWithLifecycle()
    val state by reading.state.collectAsStateWithLifecycle()
    return owner.visibleState(signer, state)
}

@Composable
internal fun BookshelfApp(host: BookshelfHost, resources: ReaderResources, tabs: ViewModelProvider.Factory) {
    val shell by host.shell.uiState.collectAsStateWithLifecycle()
    val destination = shell.destination
    val theme by resources.preferences.readerPreferences.collectSelected { it.theme }
    val account by host.account.uiState.collectAsStateWithLifecycle()
    val owner by host.reading.owner.collectAsStateWithLifecycle()
    val signer = account.signerSession
    val labelState by host.labels.labels.collectAsStateWithLifecycle()
    val labelOwner = signer?.pubkey?.lowercase() ?: "guest"
    val labelsReady = owner.matches(signer) && labelState.owner == labelOwner
    val personalLabels = remember(labelState, labelsReady) {
        if (labelsReady) labelState.labelsByBook.mapValues { it.value.toSet() } else emptyMap()
    }
    var editingLabels by remember(signer) { mutableStateOf<BookSummary?>(null) }
    val editLabels: ((BookSummary) -> Unit)? = if (labelsReady) ({ editingLabels = it }) else null
    val publishLabels by host.reading.state.collectSelected { it.preferences.publishLabels }
    val signerActions = rememberSignerActions(
        host, account,
        labelsReady && labelState.allowsPublication(signer?.pubkey, owner.pubkey, publishLabels),
    )
    val snackbars = remember { SnackbarHostState() }
    val share = rememberBookShareActions(snackbars)
    val startAudioDownload = rememberAudioDownload(host)
    val homeList = rememberLazyListState()
    BackHandler(enabled = destination != Destination.Tab(BookshelfTab.Home), onBack = host::back)
    LaunchedEffect(shell.notice) {
        val notice = shell.notice ?: return@LaunchedEffect
        snackbars.showSnackbar(notice.text, withDismissAction = true, duration = SnackbarDuration.Short)
        host.shell.dismiss(notice)
    }
    LaunchedEffect(account.syncMessage) {
        val message = account.syncMessage ?: return@LaunchedEffect
        snackbars.showSnackbar(message.text, withDismissAction = true, duration = SnackbarDuration.Short)
        host.account.dismissSyncMessage(message)
    }

    BookshelfTheme(theme = theme) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbars) },
            bottomBar = { BottomBar(host, destination) },
        ) { padding ->
            Surface(
                modifier = Modifier.fillMaxSize().padding(padding),
                color = MaterialTheme.colorScheme.background,
            ) {
                when (destination) {
                    is Destination.Reader -> ReaderRoute(host, destination, resources, startAudioDownload)
                    is Destination.Resolving -> BookOpeningScreen(destination.known)
                    is Destination.Browse -> BrowseRoute(
                        host, destination, homeList, resources.preferences, tabs,
                        personalLabels, editLabels, signerActions, shell.error ?: account.error,
                    )
                }
            }
        }
        BookSheets(host, resources.preferences, share, editLabels)
        if (labelsReady) editingLabels?.let { book ->
            key(labelOwner, book.coordinate) {
                EditLabels(host, book, labelOwner, personalLabels, labelState.error) { editingLabels = null }
            }
        }
    }
}

@Composable
private fun BottomBar(host: BookshelfHost, destination: Destination) {
    val playback = host.reader.audiobookPlayback
    if (destination is Destination.Reader) {
        if (destination.publication is ReaderPublicationId.LocalEpub) return
        val isAudiobook by host.reader.uiState.collectSelected { it.selectedBook?.summary?.isAudiobook }
        when (isAudiobook) {
            true -> return NarrationMiniPlayer(playback.narration, host::reopenPlayer, Modifier.navigationBarsPadding())
            false -> return // The text reader provides its own controls.
            null -> Unit
        }
    }
    Column {
        AudiobookMiniPlayer(playback, host::reopenPlayer)
        NarrationMiniPlayer(playback.narration, host::reopenPlayer)
        BookshelfBottomBar(selected = destination.tab, onSelected = host::selectTab)
    }
}

@Composable
private fun rememberSignerActions(
    host: BookshelfHost,
    account: AccountUiState,
    canPublishLabels: Boolean,
): ExternalSignerActions {
    val ratingRequest by host.details.uiState.collectSelected { it.pendingRatingSignRequest }
    val highlightRequest by host.highlights.uiState.collectSelected { it.pendingHighlightSignRequest }
    val readingRequest by host.reading.signRequest.collectAsStateWithLifecycle()
    val labelRequest by host.labels.signRequest.collectAsStateWithLifecycle()
    return rememberExternalSignerActions(
        SignerUiState(
            signerSession = account.signerSession,
            error = account.error,
            pendingNostrAuthSignRequest = account.pendingNostrAuthSignRequest,
            pendingDirectorySignRequest = account.pendingDirectorySignRequest,
            pendingRatingSignRequest = ratingRequest,
            pendingHighlightSignRequest = highlightRequest,
            pendingReadingSignRequest = readingRequest,
            pendingLabelSignRequest = labelRequest,
            canPublishLabels = canPublishLabels,
        ),
        remember(host) { host.signerActions() },
    )
}
