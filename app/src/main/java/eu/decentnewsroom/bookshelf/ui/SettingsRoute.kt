package eu.decentnewsroom.bookshelf.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.ui.settings.AccountSettingsActions
import eu.decentnewsroom.bookshelf.ui.settings.AccountSettingsState
import eu.decentnewsroom.bookshelf.ui.settings.SettingsActions
import eu.decentnewsroom.bookshelf.ui.settings.SettingsScreen
import eu.decentnewsroom.bookshelf.ui.settings.SettingsViewModel
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.ExternalSignerActions
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialDestination

@Composable
internal fun SettingsRoute(host: BookshelfHost, signer: ExternalSignerActions, activeReading: ReadingState) {
    val account by host.account.uiState.collectAsStateWithLifecycle()
    val settingsViewModel: SettingsViewModel = viewModel(factory = host.settingsFactory)
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(settingsViewModel) { settingsViewModel.refreshStats() }
    SettingsScreen(
        state = settingsState.copy(readingState = activeReading, signerSession = account.signerSession),
        audiobookPlayback = host.reader.audiobookPlayback,
        actions = SettingsActions(
            setShowDefaultShelves = settingsViewModel::setShowDefaultShelves,
            setLoadCommunityShelves = settingsViewModel::setLoadCommunityShelves,
            setFollowRelayHints = settingsViewModel::setFollowRelayHints,
            setFontSize = settingsViewModel::setFontSize,
            setLineHeight = settingsViewModel::setLineHeight,
            setTheme = settingsViewModel::setTheme,
            setFont = settingsViewModel::setFont,
            setAlignment = settingsViewModel::setParagraphAlignment,
            addSource = settingsViewModel::addChapterSource,
            removeSource = settingsViewModel::removeChapterSource,
            restoreSources = settingsViewModel::restoreChapterSources,
            setLocalRelay = settingsViewModel::setLocalRelay,
            removeLocalRelay = settingsViewModel::removeLocalRelay,
            clearSelectedCaches = settingsViewModel::clearSelectedCaches,
            refreshStorage = settingsViewModel::refreshStats,
            setOfflineBookAllowanceMb = settingsViewModel::setOfflineBookAllowanceMb,
            clearPending = settingsViewModel::clearPendingPublications,
            setReadingPrivacy = settingsViewModel::setReadingPrivacy,
            setPublishLabels = settingsViewModel::setPublishLabels,
            retryLabelPublication = host.labels::onPersonalLabelsChanged,
        ),
        account = AccountSettingsState(
            profileName = account.nostrProfile?.preferredName,
            pubkey = account.signerSession?.pubkey,
            signerPackage = account.signerSession?.packageName,
            signerAvailable = signer.signerAvailable,
            syncState = account.syncState.settingsLabel(),
            isSyncing = account.isSyncingDirectory,
            isPublishing = account.isPublishingDirectory,
            userReadRelays = settingsState.relayConfiguration.userRead,
            userWriteRelays = settingsState.relayConfiguration.userWrite,
            pendingAuthRequest = account.pendingNostrAuthSignRequest != null,
            pendingHighlightCount = settingsState.pendingHighlightCount,
            pendingReviewCount = settingsState.pendingReviewCount,
        ),
        accountActions = AccountSettingsActions(
            login = signer.startLogin,
            signOut = host.account::signOut,
            syncToDirectory = host.account::syncToRelays,
            syncFromDirectory = host.account::syncFromRelays,
            retryNow = settingsViewModel::retryPendingPublications,
        ),
        onBackFromSettings = host::returnHome,
        onTutorialDestination = { destination ->
            when (destination) {
                TutorialDestination.Home -> host.returnHome()
                TutorialDestination.Search -> host.openSearch()
                TutorialDestination.MyBooks -> host.selectTab(BookshelfTab.MyBooks)
                TutorialDestination.Audiobooks -> host.selectTab(BookshelfTab.Audiobooks)
                TutorialDestination.Storage,
                TutorialDestination.ReadingProgress,
                TutorialDestination.Account -> Unit // Handled inside SettingsScreen.
            }
        },
        onRetryReading = host.reading::syncReading,
    )
}

private fun eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.settingsLabel(): String = when (this) {
    eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.NotConfigured -> "Not configured"
    eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.SignedOut -> "Signed out"
    is eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.Ready -> "Ready to sync"
    is eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.Syncing -> "Syncing"
    is eu.decentnewsroom.bookshelf.data.nostr.BookshelfSyncState.Failed -> "Sync failed: $message"
}
