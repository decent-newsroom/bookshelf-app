package eu.decentnewsroom.bookshelf

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.decentnewsroom.bookshelf.ui.account.AccountViewModel
import eu.decentnewsroom.bookshelf.ui.account.LabelViewModel
import eu.decentnewsroom.bookshelf.ui.books.BookDetailsViewModel
import eu.decentnewsroom.bookshelf.ui.highlights.HighlightViewModel
import eu.decentnewsroom.bookshelf.ui.home.HomeViewModel
import eu.decentnewsroom.bookshelf.ui.library.MyBooksViewModel
import eu.decentnewsroom.bookshelf.ui.reader.ReaderMedia
import eu.decentnewsroom.bookshelf.ui.reader.ReaderViewModel
import eu.decentnewsroom.bookshelf.ui.reading.ReadingActionsViewModel
import eu.decentnewsroom.bookshelf.ui.search.SearchViewModel
import eu.decentnewsroom.bookshelf.ui.settings.SettingsViewModel
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.ShellViewModel

/** Activity-scoped features share process stores. Only Settings is constructed on first visit. */
internal fun AppGraph.createHost(owner: ViewModelStoreOwner, appContext: Context): BookshelfHost {
    val online = connectivity.online
    val signer = relaySync.activeSession
    val shell = ViewModelProvider(owner, viewModelFactory {
        initializer {
            ShellViewModel(createSavedStateHandle(), mercuryBooks, online) { audiobookDownloads.snapshot(it)?.summary }
        }
    })[ShellViewModel::class.java]
    val features = ViewModelProvider(owner, viewModelFactory {
        initializer {
            AccountViewModel(relaySync, localRelaySettings, localBookshelf, nostrProfiles, mercuryBooks, readerContent)
        }
        initializer {
            LabelViewModel(
                signer, readingOwner, personalLabels, labelOutbox, labelDispatcher,
                personalLabelRelayClient::fetchPersonalLabelHistory, readingState, connectivity, shell::message,
            )
        }
        initializer { ReadingActionsViewModel(readingState, signer, shell::message) }
        initializer { SearchViewModel(mercuryBooks, online) }
        initializer {
            HomeViewModel(
                discoverySettings, curatedShelves, communityShelves, nostrProfiles, connectivity, shell::removeCommunity,
            )
        }
        initializer {
            BookDetailsViewModel(
                nostrProfiles, bookRecommendations, bookRatings, reviewOutbox, reviewOutboxDispatcher,
                relaySync, connectivity, shell::message,
            )
        }
        initializer {
            HighlightViewModel(highlights, highlightOutbox, highlightDispatcher, signer, online, shell::message)
        }
        initializer {
            ReaderViewModel(
                mercuryBooks, readerContent, localBookshelf, readerSettings, readingState, audiobookDownloads,
                audiobookPlayback, connectivity, signer, shell::message, shell::openFailed,
            )
        }
        initializer {
            MyBooksViewModel(
                appContext, createSavedStateHandle(), epubRepository, epubReadingStore,
                offlineBookCache, mercuryBooks, nostrProfiles,
            )
        }
    })
    val settingsFactory = viewModelFactory {
        initializer {
            SettingsViewModel(
                epubCache, defaultRelays, readerSettings, discoverySettings, chapterSourceSettings,
                localRelaySettings, relaySync, connectivity, localBookshelf, chapterHtmlCache,
                offlineBookCache, bookRecommendations, bookRatings, highlightOutbox, highlightDispatcher,
                reviewOutbox, reviewOutboxDispatcher, readingState, audiobookDownloads,
            )
        }
    }
    return BookshelfHost(
        shell = shell,
        account = features[AccountViewModel::class.java],
        labels = features[LabelViewModel::class.java],
        reading = features[ReadingActionsViewModel::class.java],
        search = features[SearchViewModel::class.java],
        home = features[HomeViewModel::class.java],
        details = features[BookDetailsViewModel::class.java],
        highlights = features[HighlightViewModel::class.java],
        reader = features[ReaderViewModel::class.java],
        myBooks = features[MyBooksViewModel::class.java],
        settingsFactory = settingsFactory,
        preferences = readerSettings,
        onboarding = onboardingTips,
        media = ReaderMedia(chapterImageLoader, { connectivity.isOnline }, audiobookPlayback::pause),
        epubRepository = epubRepository,
        epubCache = epubCache,
        epubReadingStore = epubReadingStore,
        online = online,
        readingOwner = readingOwner,
        resolveReading = readingState::resolveBook,
    )
}
