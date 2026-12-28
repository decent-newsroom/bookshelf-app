@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package eu.decentnewsroom.bookshelf.ui.epub

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

/** Hosts Readium's EPUB navigator. The imported archive remains in app-private storage. */
class EpubReaderActivity : FragmentActivity() {
    private var publication: Publication? = null
    private var navigator: EpubNavigatorFragment? = null
    private lateinit var status: TextView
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
        val repository = EpubRepository(applicationContext)
        val book = repository.books().firstOrNull { it.id == bookId }
        if (book == null) { finish(); return }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { action() }
            controls.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        button("Back") { finish() }
        button("Contents") { showContents() }
        button("Previous") { navigator?.goBackward() }
        button("Next") { navigator?.goForward() }
        status = TextView(this).apply { text = "Opening ${book.title}…"; setTextColor(Color.BLACK); setPadding(12, 4, 12, 4) }
        val container = FrameLayout(this).apply { id = CONTAINER_ID }
        root.addView(controls)
        root.addView(status)
        root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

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
                status.text = book.title
                lifecycleScope.launch {
                    reader.currentLocator.collect { locator ->
                        preferences.edit().putString("$bookId.locator", locator.toJSON().toString()).apply()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.text = "Could not open EPUB: ${e.message ?: "invalid publication"}"
            }
        }
    }

    private fun showContents() {
        val opened = publication ?: return
        val entries = mutableListOf<Pair<Int, Link>>()
        fun collect(links: List<Link>, depth: Int) {
            for (link in links) {
                entries.add(depth to link)
                collect(link.children, depth + 1)
            }
        }
        collect(opened.tableOfContents.ifEmpty { opened.readingOrder }, 0)
        if (entries.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Contents")
            .setItems(entries.map { (depth, link) -> "  ".repeat(depth.coerceAtMost(8)) + (link.title ?: link.href.toString()) }.toTypedArray()) { _, index ->
                navigator?.go(entries[index].second)
            }.show()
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
