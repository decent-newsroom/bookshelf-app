package eu.decentnewsroom.bookshelf.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobookMiniPlayer
import eu.decentnewsroom.bookshelf.ui.books.BookOpeningScreen
import eu.decentnewsroom.bookshelf.ui.books.LocalBookReadingPresentations
import eu.decentnewsroom.bookshelf.ui.components.BookshelfBottomBar
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.Destination
import eu.decentnewsroom.bookshelf.ui.shell.ExternalSignerActions
import eu.decentnewsroom.bookshelf.ui.shell.SignerUiState
import eu.decentnewsroom.bookshelf.ui.shell.rememberBookShareActions
import eu.decentnewsroom.bookshelf.ui.shell.rememberExternalSignerActions
import eu.decentnewsroom.bookshelf.ui.shell.signerActions
import eu.decentnewsroom.bookshelf.ui.theme.BookshelfTheme

@Composable
internal fun BookshelfApp(host: BookshelfHost) {
    val shell by host.shell.uiState.collectAsStateWithLifecycle()
    val destination = shell.destination
    val preferences by host.preferences.readerPreferences.collectAsStateWithLifecycle()
    val account by host.account.uiState.collectAsStateWithLifecycle()
    val reading by host.reading.state.collectAsStateWithLifecycle()
    val owner by host.readingOwner.collectAsStateWithLifecycle()
    val signer = account.signerSession?.pubkey
    val activeReading = activeReadingState(reading, owner, signer)
    val labelState by host.labels.labels.collectAsStateWithLifecycle()
    val labelOwner = signer?.lowercase() ?: "guest"
    val labelsReady = owner == signer && labelState.owner == labelOwner
    val personalLabels = remember(labelState, labelsReady) {
        if (labelsReady) labelState.labelsByBook.mapValues { it.value.toSet() } else emptyMap()
    }
    var editingLabels by remember(signer) { mutableStateOf<BookSummary?>(null) }
    val editLabels: ((BookSummary) -> Unit)? = if (labelsReady) ({ editingLabels = it }) else null
    val signerActions = rememberSignerActions(host, labelState.allowsPublication(signer, owner, activeReading.preferences.publishLabels))
    val snackbars = remember { SnackbarHostState() }
    val share = rememberBookShareActions(snackbars)
    val startAudioDownload = rememberAudioDownload(host)
    val reader by host.reader.uiState.collectAsStateWithLifecycle()
    val homeList = rememberLazyListState()
    val presentations = readingPresentations(host, activeReading)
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

    CompositionLocalProvider(LocalBookReadingPresentations provides presentations) {
        BookshelfTheme(theme = preferences.theme) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbars) },
                bottomBar = {
                    if (reader.selectedBook == null && (destination as? Destination.Reader)?.publication !is ReaderPublicationId.LocalEpub) {
                        Column {
                            AudiobookMiniPlayer(host.reader.audiobookPlayback, host::reopenActiveAudiobook)
                            BookshelfBottomBar(selected = destination.tab, onSelected = host::selectTab)
                        }
                    }
                },
            ) { padding ->
                Surface(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    when (destination) {
                        is Destination.Reader -> ReaderRoute(host, destination, preferences, activeReading, startAudioDownload)
                        is Destination.Resolving -> BookOpeningScreen(destination.known)
                        is Destination.Browse -> BrowseRoute(
                            host, destination, homeList, activeReading, presentations,
                            personalLabels, editLabels, signerActions, shell.error ?: account.error,
                        )
                    }
                }
            }
            BookSheets(host, activeReading, share, editLabels)
            if (labelsReady) editingLabels?.let { book ->
                key(labelOwner, book.coordinate) {
                    EditLabels(host, book, labelOwner, personalLabels, labelState.error) { editingLabels = null }
                }
            }
        }
    }
}

@Composable
private fun rememberSignerActions(host: BookshelfHost, canPublishLabels: Boolean): ExternalSignerActions {
    val account by host.account.uiState.collectAsStateWithLifecycle()
    val reviews by host.details.uiState.collectAsStateWithLifecycle()
    val highlights by host.highlights.uiState.collectAsStateWithLifecycle()
    val readingRequest by host.reading.signRequest.collectAsStateWithLifecycle()
    val labelRequest by host.labels.signRequest.collectAsStateWithLifecycle()
    return rememberExternalSignerActions(
        SignerUiState(
            signerSession = account.signerSession,
            error = account.error,
            pendingNostrAuthSignRequest = account.pendingNostrAuthSignRequest,
            pendingDirectorySignRequest = account.pendingDirectorySignRequest,
            pendingRatingSignRequest = reviews.pendingRatingSignRequest,
            pendingHighlightSignRequest = highlights.pendingHighlightSignRequest,
            pendingReadingSignRequest = readingRequest,
            pendingLabelSignRequest = labelRequest,
            canPublishLabels = canPublishLabels,
        ),
        remember(host) { host.signerActions() },
    )
}

@Composable
private fun readingPresentations(host: BookshelfHost, activeReading: ReadingState): Map<String, BookReadingPresentation> {
    val progress by host.preferences.progress.collectAsStateWithLifecycle()
    val account by host.account.uiState.collectAsStateWithLifecycle()
    val home by host.home.uiState.collectAsStateWithLifecycle()
    val search by host.search.uiState.collectAsStateWithLifecycle()
    val reviews by host.details.uiState.collectAsStateWithLifecycle()
    val reader by host.reader.uiState.collectAsStateWithLifecycle()
    val summaries = remember(
        account.savedBooks, home.curatedShelves, home.communityShelves, home.communityDetailBooks,
        search.searchResults, activeReading.tracked, activeReading.finished, reviews.recommendationPage,
        reader.loadingBook, reviews.bookActions, reviews.bookDetails?.book, reader.selectedBook?.summary,
    ) {
        account.savedBooks + home.curatedShelves.flatMap { it.books } +
            home.communityShelves.flatMap { it.books } + home.communityDetailBooks +
            search.searchResults.map { it.book } + activeReading.tracked.mapNotNull { it.book } +
            activeReading.finished.mapNotNull { it.book } + reviews.recommendationPage?.result?.books.orEmpty() +
            listOfNotNull(reader.loadingBook, reviews.bookActions, reviews.bookDetails?.book, reader.selectedBook?.summary)
    }
    return remember(progress, activeReading, summaries) {
        bookReadingPresentations(progress, activeReading, summaries)
    }
}
