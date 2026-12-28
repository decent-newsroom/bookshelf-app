@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package eu.decentnewsroom.bookshelf.ui.epub

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.data.reader.ReaderTheme
import eu.decentnewsroom.bookshelf.ui.components.EmptyScreen
import eu.decentnewsroom.bookshelf.ui.components.LoadingScreen
import eu.decentnewsroom.bookshelf.ui.theme.BookshelfTheme
import eu.decentnewsroom.bookshelf.ui.theme.readerColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.Color as ReadiumColor
import org.readium.r2.navigator.preferences.Theme as ReadiumTheme
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.presentation.presentation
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
    private var openingError by mutableStateOf<String?>(null)
    private var ready by mutableStateOf(false)
    private var progress by mutableStateOf<Double?>(null)
    private var contents by mutableStateOf(EpubReaderContents())
    private var currentIndex by mutableStateOf(-1)
    private var contentsOpen by mutableStateOf(false)
    private var controlsVisible by mutableStateOf(true)
    private val pageInput = object : InputListener {
        override fun onTap(event: TapEvent): Boolean {
            if (!ready || contentsOpen) return false
            controlsVisible = !controlsVisible
            return true
        }
    }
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
        val file = repository.file(book)
        val readerPreferences = AppGraph.readerSettings.readerPreferences.value
        val readerTheme = readerPreferences.theme
        val colors = readerTheme.readerColors
        val root = FrameLayout(this).apply {
            setBackgroundColor(colors.background.toArgb())
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val padding = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
                WindowInsetsCompat.CONSUMED
            }
        }
        fun composeView(content: @Composable () -> Unit) = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent { BookshelfTheme(readerTheme, content) }
        }
        val header = composeView {
            EpubBarVisibility(visible = controlsVisible, atTop = true) {
                EpubReaderHeader(
                    title = book.title,
                    contentsEnabled = contents.entries.isNotEmpty(),
                    colors = colors,
                    onBack = ::finish,
                    onContents = { contentsOpen = true },
                )
            }
            if (contentsOpen) {
                EpubContentsSheet(
                    entries = contents.entries,
                    currentIndex = currentIndex,
                    colors = colors,
                    onDismiss = { contentsOpen = false },
                    onSelect = { index ->
                        val link = contents.linkAt(index)
                        if (link != null && navigator?.go(link) == true) {
                            currentIndex = index
                            contentsOpen = false
                        } else {
                            Toast.makeText(this, "Could not open this section", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
        val container = FrameLayout(this).apply {
            id = CONTAINER_ID
            addView(composeView {
                if (!ready) {
                    Surface(color = colors.background, contentColor = colors.text) {
                        val error = openingError
                        if (error == null) LoadingScreen("Opening book…")
                        else EmptyScreen("Could not open EPUB", error)
                    }
                }
            })
        }
        val footer = composeView {
            EpubBarVisibility(visible = controlsVisible, atTop = false) {
                EpubReaderFooter(
                    ready = ready,
                    progress = progress,
                    chapterTitle = contents.entries.getOrNull(currentIndex)?.title,
                    contentsEnabled = contents.entries.isNotEmpty(),
                    colors = colors,
                    onPrevious = { navigator?.goBackward() },
                    onNext = { navigator?.goForward() },
                    onContents = { contentsOpen = true },
                )
            }
        }
        // Match the regular reader's 18 dp vertical padding independently of the overlay controls.
        val pageMargin = (18 * resources.displayMetrics.density).roundToInt()
        root.addView(container, FrameLayout.LayoutParams(-1, -1).apply {
            topMargin = pageMargin
            bottomMargin = pageMargin
        })
        root.addView(header, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.addView(footer, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        root.requestApplyInsets()

        lifecycleScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    val httpClient = DefaultHttpClient()
                    val retriever = AssetRetriever(contentResolver, httpClient)
                    val opener = PublicationOpener(DefaultPublicationParser(applicationContext, httpClient, retriever, null))
                    val asset = retriever.retrieve(file.toUrl())
                        .getOrElse { error("Could not access EPUB") }
                    opener.open(asset, allowUserInteraction = false)
                        .getOrElse { error("Could not parse EPUB") }
                }
                publication = opened
                require(opened.conformsTo(Publication.Profile.EPUB) && opened.readingOrder.isNotEmpty()) { "Not a readable EPUB" }
                val saved = preferences.getString("$bookId.locator", null)?.let {
                    runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull()
                }
                val factory = EpubNavigatorFactory(opened).createFragmentFactory(
                    initialLocator = saved,
                    initialPreferences = readerPreferences.epubTypography(
                        density = Density(this@EpubReaderActivity),
                        layout = opened.metadata.presentation.layout,
                    ).copy(
                        theme = when (readerTheme) {
                            ReaderTheme.Paper -> ReadiumTheme.LIGHT
                            ReaderTheme.Sepia -> ReadiumTheme.SEPIA
                            ReaderTheme.Night -> ReadiumTheme.DARK
                        },
                        backgroundColor = ReadiumColor(colors.background.toArgb()),
                        textColor = ReadiumColor(colors.text.toArgb()),
                    ),
                    configuration = EpubNavigatorFragment.Configuration(shouldApplyInsetsPadding = false),
                )
                supportFragmentManager.fragmentFactory = factory
                supportFragmentManager.beginTransaction()
                    .add(CONTAINER_ID, EpubNavigatorFragment::class.java, Bundle(), NAVIGATOR_TAG)
                    .commitNow()
                val reader = supportFragmentManager.findFragmentByTag(NAVIGATOR_TAG) as EpubNavigatorFragment
                navigator = reader
                reader.addInputListener(pageInput)
                ready = true
                // Optional archive recovery must not delay page turns or saving the initial position.
                val readingOrder = opened.readingOrder
                val toc = opened.tableOfContents
                lifecycleScope.launch {
                    contents = withContext(Dispatchers.IO) { loadEpubReaderContents(file, readingOrder, toc) }
                    currentIndex = contents.currentIndex(reader.currentLocator.value, -1)
                }
                lifecycleScope.launch {
                    reader.currentLocator.collect { locator ->
                        currentIndex = contents.currentIndex(locator, currentIndex)
                        progress = locator.locations.totalProgression
                        preferences.edit().putString("$bookId.locator", locator.toJSON().toString()).apply()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                openingError = e.message ?: "Invalid publication"
            }
        }
    }

    override fun onDestroy() {
        navigator?.removeInputListener(pageInput)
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
