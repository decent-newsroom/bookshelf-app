package eu.decentnewsroom.bookshelf

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.narration.NarrationChapterSources
import eu.decentnewsroom.bookshelf.ui.ReaderResources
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
import eu.decentnewsroom.bookshelf.ui.settings.SettingsPublications
import eu.decentnewsroom.bookshelf.ui.settings.SettingsStorage
import eu.decentnewsroom.bookshelf.ui.settings.SettingsViewModel
import eu.decentnewsroom.bookshelf.ui.shell.BookshelfHost
import eu.decentnewsroom.bookshelf.ui.shell.ShellViewModel

private inline fun <reified T : ViewModel> ViewModelStoreOwner.retained(
    noinline create: CreationExtras.() -> T,
): T = ViewModelProvider(this, viewModelFactory { initializer<T>(create) })[T::class.java]

/** Only features involved in cross-screen actions need to be ready before the first intent. */
internal fun AppGraph.createHost(owner: ViewModelStoreOwner): BookshelfHost {
    val online = connectivity.online
    val signer = relaySync.activeSession
    val shell = owner.retained {
        ShellViewModel(createSavedStateHandle(), mercuryBooks, online) { audiobookDownloads.snapshot(it)?.summary }
    }
    return BookshelfHost(
        shell = shell,
        account = owner.retained {
            AccountViewModel(relaySync, localRelaySettings, localBookshelf, nostrProfiles, mercuryBooks, readerContent)
        },
        labels = owner.retained {
            LabelViewModel(
                signer, readingOwner, personalLabels, labelOutbox, labelDispatcher,
                personalLabelRelayClient::fetchPersonalLabelHistory, readingState, connectivity, shell::message,
            )
        },
        reading = owner.retained { ReadingActionsViewModel(readingState, signer, readingOwner, shell::message) },
        search = owner.retained { SearchViewModel(mercuryBooks, online) },
        home = owner.retained {
            HomeViewModel(
                discoverySettings, curatedShelves, communityShelves, nostrProfiles, connectivity, shell::removeCommunity,
            )
        },
        details = owner.retained {
            BookDetailsViewModel(
                nostrProfiles, bookRecommendations, bookRatings, reviewOutbox, reviewOutboxDispatcher,
                relaySync, connectivity, shell::message,
            )
        },
        highlights = owner.retained {
            HighlightViewModel(highlights, epubReadingStore, highlightOutbox, highlightDispatcher, signer, online, shell::message)
        },
        reader = owner.retained {
            ReaderViewModel(
                mercuryBooks, readerContent, localBookshelf, readerSettings, readingState, audiobookDownloads,
                audiobookPlayback, connectivity, signer, shell::message, shell::openFailed,
            )
        },
    )
}

/** Compose requests each tab's retained model on its first visit. */
internal fun AppGraph.tabFactory(appContext: Context): ViewModelProvider.Factory = viewModelFactory {
    initializer {
        MyBooksViewModel(
            appContext, createSavedStateHandle(), epubRepository, epubReadingStore,
            offlineBookCache, mercuryBooks, nostrProfiles,
            onEpubRemoved = { id ->
                val narration = audiobookPlayback.narration
                val publication = ReaderPublicationId.LocalEpub(id)
                if (narration.state.value.publication == publication) narration.stop()
                narration.bookmarks.forget(publication)
            },
        )
    }
    initializer {
        SettingsViewModel(
            defaultRelays, readerSettings, discoverySettings, chapterSourceSettings,
            localRelaySettings, relaySync, connectivity.online, localBookshelf.savedBooks, readingState,
            SettingsStorage(epubCache, chapterHtmlCache, offlineBookCache, bookRecommendations, bookRatings, audiobookDownloads),
            SettingsPublications(highlightOutbox, highlightDispatcher, reviewOutbox, reviewOutboxDispatcher),
        )
    }
}

internal fun AppGraph.readerResources() = ReaderResources(
    preferences = readerSettings,
    narrationSources = NarrationChapterSources(readerContent, chapterHtmlCache, connectivity.online),
    onboarding = onboardingTips,
    media = ReaderMedia(chapterImageLoader, { connectivity.isOnline }, audiobookPlayback::pause),
    epubRepository = epubRepository,
    epubCache = epubCache,
    epubReadingStore = epubReadingStore,
)
