package eu.decentnewsroom.bookshelf

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import eu.decentnewsroom.bookshelf.playback.AudiobookPlayback
import eu.decentnewsroom.bookshelf.ui.BookshelfApp
import eu.decentnewsroom.bookshelf.ui.BookshelfViewModel
import eu.decentnewsroom.bookshelf.ui.theme.applyBookshelfEdgeToEdge

class MainActivity : ComponentActivity() {
    private val bookshelfViewModel by lazy {
        ViewModelProvider(this)[BookshelfViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.initialize(applicationContext)
        applyBookshelfEdgeToEdge(AppGraph.readerSettings.readerPreferences.value.theme)
        when (intent.action) {
            Intent.ACTION_VIEW -> bookshelfViewModel.openInitialBookLink(intent.dataString)
            AudiobookPlayback.OPEN_PLAYER_ACTION -> if (savedInstanceState == null) bookshelfViewModel.reopenActiveAudiobook()
        }
        setContent {
            BookshelfApp(viewModel = bookshelfViewModel)
        }
    }

    override fun onStart() {
        super.onStart()
        bookshelfViewModel.resumeAudiobookDownloads()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.action) {
            Intent.ACTION_VIEW -> bookshelfViewModel.openBookLink(intent.dataString)
            AudiobookPlayback.OPEN_PLAYER_ACTION -> bookshelfViewModel.reopenActiveAudiobook()
        }
    }
}
