@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package eu.decentnewsroom.bookshelf.ui.epub

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.ui.theme.BookshelfTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import kotlin.math.roundToInt

/** Hosts Readium's EPUB navigator. The imported archive remains in app-private storage. */
class EpubReaderActivity : FragmentActivity() {
    private var publication: Publication? = null
    private var navigator: EpubNavigatorFragment? = null
    private var title by mutableStateOf("")
    private var status by mutableStateOf<String?>(null)
    private var ready by mutableStateOf(false)
    private var progress by mutableStateOf<Double?>(null)
    private var contents by mutableStateOf<List<Pair<Int, Link>>>(emptyList())
    private var contentsOpen by mutableStateOf(false)
    private var bookId = ""
    private val preferences by lazy { getSharedPreferences("epub-reading-v1", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        // A Publication cannot be restored synchronously after process death. Install Readium's
        // dummy factory before FragmentActivity restores its fragment, and remove it immediately.
        supportFragmentManager.fragmentFactory = EpubNavigatorFragment.createDummyFactory()
        super.onCreate(savedInstanceState)
        supportFragmentManager.findFragmentByTag(NAVIGATOR_TAG)?.let {
            supportFragmentManager.beginTransaction().remove(it).commitNow()
        }
        bookId = intent.getStringExtra(EXTRA_BOOK_ID).orEmpty()
        if (!bookId.matches(Regex("[0-9a-f]{64}"))) { finish(); return }
        // Android can restore this activity directly after process death.
        AppGraph.initialize(applicationContext)
        val repository = EpubRepository(applicationContext)
        val book = repository.books().firstOrNull { it.id == bookId }
        if (book == null) { finish(); return }
        title = book.title
        status = "Opening book…"
        val readerTheme = AppGraph.readerSettings.readerPreferences.value.theme
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // BookshelfTheme draws edge-to-edge, so keep both controls and the navigator
            // clear of system bars and display cutouts.
            setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION")
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                @Suppress("DEPRECATION")
                insets.consumeSystemWindowInsets()
            }
        }
        fun composeView(content: @Composable () -> Unit) = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent { BookshelfTheme(readerTheme, content) }
        }
        val header = composeView {
            EpubReaderHeader(
                title = title,
                status = status,
                contentsEnabled = ready && contents.isNotEmpty(),
                onBack = ::finish,
                onContents = { contentsOpen = true },
            )
            if (contentsOpen) {
                BackHandler { contentsOpen = false }
                EpubContentsDialog(contents, onDismiss = { contentsOpen = false }) { link ->
                    contentsOpen = false
                    navigator?.go(link)
                }
            }
        }
        val container = FrameLayout(this).apply { id = CONTAINER_ID }
        val footer = composeView {
            EpubReaderFooter(ready, progress, onPrevious = { navigator?.goBackward() }, onNext = { navigator?.goForward() })
        }
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(footer, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        root.requestApplyInsets()

        lifecycleScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    val httpClient = DefaultHttpClient()
                    val retriever = AssetRetriever(contentResolver, httpClient)
                    val opener = PublicationOpener(DefaultPublicationParser(applicationContext, httpClient, retriever, null))
                    val asset = retriever.retrieve(repository.file(book).toUrl())
                        .getOrElse { error("Could not access EPUB") }
                    opener.open(asset, allowUserInteraction = false)
                        .getOrElse { error("Could not parse EPUB") }
                }
                publication = opened
                require(opened.conformsTo(Publication.Profile.EPUB) && opened.readingOrder.isNotEmpty()) { "Not a readable EPUB" }
                val saved = preferences.getString("$bookId.locator", null)?.let {
                    runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull()
                }
                val factory = EpubNavigatorFactory(opened).createFragmentFactory(initialLocator = saved)
                supportFragmentManager.fragmentFactory = factory
                supportFragmentManager.beginTransaction()
                    .add(CONTAINER_ID, EpubNavigatorFragment::class.java, Bundle(), NAVIGATOR_TAG)
                    .commitNow()
                val reader = supportFragmentManager.findFragmentByTag(NAVIGATOR_TAG) as EpubNavigatorFragment
                navigator = reader
                contents = flattenContents(opened.tableOfContents.ifEmpty { opened.readingOrder })
                ready = true
                status = null
                lifecycleScope.launch {
                    reader.currentLocator.collect { locator ->
                        progress = locator.locations.totalProgression
                        preferences.edit().putString("$bookId.locator", locator.toJSON().toString()).apply()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Could not open EPUB: ${e.message ?: "invalid publication"}"
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        publication?.close()
        publication = null
    }

    companion object {
        private const val EXTRA_BOOK_ID = "book_id"
        private const val NAVIGATOR_TAG = "readium-epub-navigator"
        private const val CONTAINER_ID = 0x00b00501
        fun intent(context: Context, id: String) = Intent(context, EpubReaderActivity::class.java).putExtra(EXTRA_BOOK_ID, id)
    }
}

private fun flattenContents(links: List<Link>): List<Pair<Int, Link>> = buildList {
    fun collect(items: List<Link>, depth: Int) {
        for (link in items) {
            add(depth to link)
            collect(link.children, depth + 1)
        }
    }
    collect(links, 0)
}

@Composable
private fun EpubReaderHeader(title: String, status: String?, contentsEnabled: Boolean, onBack: () -> Unit, onContents: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to My Books") }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            IconButton(onClick = onContents, enabled = contentsEnabled) { Icon(Icons.Outlined.MenuBook, contentDescription = "Contents") }
        }
    }
}

@Composable
private fun EpubReaderFooter(ready: Boolean, progress: Double?, onPrevious: () -> Unit, onNext: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onPrevious, enabled = ready) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Previous page", modifier = Modifier.size(28.dp)) }
            Text(progress?.let { "${(it.coerceIn(0.0, 1.0) * 100).roundToInt()}%" } ?: "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = onNext, enabled = ready) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Next page", modifier = Modifier.size(28.dp)) }
        }
    }
}

@Composable
private fun EpubContentsDialog(entries: List<Pair<Int, Link>>, onDismiss: () -> Unit, onSelect: (Link) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Contents") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                itemsIndexed(entries) { index, (depth, link) ->
                    Text(
                        text = link.title ?: link.href.toString(),
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(link) }
                            .padding(start = (depth.coerceAtMost(4) * 16).dp, top = 14.dp, bottom = 14.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (index < entries.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
