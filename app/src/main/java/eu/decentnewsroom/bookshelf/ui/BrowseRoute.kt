package eu.decentnewsroom.bookshelf.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.reader.BookReadingPresentation
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.audiobook.AudiobooksScreen
import eu.decentnewsroom.bookshelf.ui.home.CommunityShelfScreen
import eu.decentnewsroom.bookshelf.ui.home.HomeScreen
import eu.decentnewsroom.bookshelf.ui.library.MyBooksRoute
import eu.decentnewsroom.bookshelf.ui.search.SearchScreen
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.Destination
import eu.decentnewsroom.bookshelf.ui.shell.ExternalSignerActions

@Composable
internal fun BrowseRoute(
    host: BookshelfHost,
    destination: Destination.Browse,
    homeListState: LazyListState,
    activeReading: ReadingState,
    presentations: Map<String, BookReadingPresentation>,
    personalLabels: Map<String, Set<String>>,
    editLabels: ((BookSummary) -> Unit)?,
    signer: ExternalSignerActions,
    error: String?,
) {
    val home by host.home.uiState.collectAsStateWithLifecycle()
    val account by host.account.uiState.collectAsStateWithLifecycle()
    val online by host.online.collectAsStateWithLifecycle()
    val search by host.search.uiState.collectAsStateWithLifecycle()
    val progress by host.preferences.progress.collectAsStateWithLifecycle()
    val openedAt by host.preferences.audiobookOpenedAt.collectAsStateWithLifecycle()
    val audioDownloads by host.reader.audiobookDownloadState.collectAsStateWithLifecycle()
    when {
        destination == Destination.Search -> SearchScreen(
            state = search,
            savedCoordinates = account.savedCoordinates,
            error = error,
            onQueryChanged = host.search::updateQuery,
            onSearch = host::submitSearch,
            onSearchBookContentsChanged = host.search::setSearchBookContents,
            onPreferAudiobooksChanged = host.search::setPreferAudiobooks,
            onOpenMatch = host::openMatchingChapter,
            onOpen = host::openBook,
            onLongPress = host.details::showBookActions,
        )

        destination == Destination.Community && home.openCommunityShelf != null -> CommunityShelfScreen(
            shelf = checkNotNull(home.openCommunityShelf),
            books = home.communityDetailBooks,
            loading = home.communityDetailLoading,
            online = online,
            savedCoordinates = account.savedCoordinates,
            onBack = host::back,
            onRetry = host.home::retryCommunityShelf,
            onOpen = host::openBook,
            onLongPress = host.details::showBookActions,
            followRelayHints = home.discoverySettings.followRelayHints,
            hintMessage = home.communityHintMessage,
            onLoadFromHint = host.home::loadCommunityBookFromHint,
        )

        destination.tab == BookshelfTab.Home -> HomeScreen(
            shelves = if (home.discoverySettings.showDefaultShelves) home.curatedShelves else emptyList(),
            communityShelves = home.communityShelves,
            isLoadingCommunity = home.isLoadingCommunityShelves,
            communityMessage = home.communityShelfMessage,
            onOpenCommunityShelf = host::openCommunityShelf,
            isLoading = home.discoverySettings.showDefaultShelves && home.isLoadingShelves,
            continueReading = mostRecentlyOpenedSavedBook(
                savedBooks = account.savedBooks,
                readingProgress = progress,
                finishedCoordinates = activeReading.finished.map { it.bookCoordinate }.toSet(),
                rereadingCoordinates = presentations.filterValues { it.hasStarted && !it.isMarkedFinished }.keys,
            ),
            message = home.shelfMessage.takeIf { home.discoverySettings.showDefaultShelves },
            profileName = account.nostrProfile?.preferredName,
            listState = homeListState,
            onSearch = host::openSearch,
            onRetry = host.home::retryShelves,
            onOpen = host::openBook,
            onLongPress = host.details::showBookActions,
            readingNow = activeReading.tracked,
            finishedBooks = activeReading.finished,
            onResolveReading = host::openReadingCoordinate,
        )

        destination.tab == BookshelfTab.MyBooks -> MyBooksRoute(
            viewModel = host.myBooks,
            books = account.savedBooks,
            savedCoordinates = account.savedCoordinates,
            onOpen = host::openBook,
            error = error,
            onLongPress = host.details::showBookActions,
            onRemove = host::toggleSaved,
            presentations = presentations,
            readingProgress = progress,
            audiobookOpenedAt = openedAt,
            labelsByBook = personalLabels,
            onEditLabels = { editLabels?.invoke(it) },
            onOpenEpub = host::openEpub,
            onImportNostrBook = host::saveAndOpenBook,
            onSyncLabels = if (editLabels != null && account.signerSession != null && online) host.labels::refreshPersonalLabels else null,
        )

        destination.tab == BookshelfTab.Audiobooks -> AudiobooksScreen(
            downloads = audioDownloads.values,
            playback = host.reader.audiobookPlayback,
            savedCoordinates = account.savedCoordinates,
            error = error,
            onOpen = host::openBook,
            onOpenDownload = host::openDownloadedAudiobook,
            onBookActions = host.details::showBookActions,
            onCancelDownload = host.reader::cancelAudiobookDownload,
            onRetryDownload = host.reader::retryAudiobookDownload,
            onRemoveDownload = host.reader::removeAudiobookDownload,
        )
        else -> SettingsRoute(host, signer, activeReading)
    }
}
