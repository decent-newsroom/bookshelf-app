package eu.decentnewsroom.bookshelf

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import eu.decentnewsroom.bookshelf.playback.AudiobookPlayback
import eu.decentnewsroom.bookshelf.ui.BookshelfApp
import eu.decentnewsroom.bookshelf.ui.theme.applyBookshelfEdgeToEdge

class MainActivity : ComponentActivity() {
    private val host by lazy { AppGraph.createHost(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.initialize(applicationContext)
        val readerUi = AppGraph.readerResources()
        val tabs = AppGraph.tabFactory(applicationContext)
        applyBookshelfEdgeToEdge(readerUi.preferences.readerPreferences.value.theme)
        when (intent.action) {
            Intent.ACTION_VIEW -> host.openBookLink(intent.dataString, initial = true)
            AudiobookPlayback.OPEN_PLAYER_ACTION -> if (savedInstanceState == null) host.reopenActiveAudiobook()
        }
        setContent {
            BookshelfApp(host, readerUi, tabs)
        }
    }

    override fun onStart() {
        super.onStart()
        host.reader.resumeAudiobookDownloads()
        host.setForeground(true)
    }

    override fun onStop() {
        host.setForeground(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.action) {
            Intent.ACTION_VIEW -> host.openBookLink(intent.dataString)
            AudiobookPlayback.OPEN_PLAYER_ACTION -> host.reopenActiveAudiobook()
        }
    }
}
