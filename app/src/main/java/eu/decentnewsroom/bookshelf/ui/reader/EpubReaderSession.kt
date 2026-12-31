package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.decentnewsroom.bookshelf.data.epub.EPUB_NORMALIZATION_VERSION
import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.EpubDerivativeCache
import eu.decentnewsroom.bookshelf.data.epub.EpubDocumentSource
import eu.decentnewsroom.bookshelf.data.epub.EpubPosition
import eu.decentnewsroom.bookshelf.data.epub.EpubPrivateHighlight
import eu.decentnewsroom.bookshelf.data.epub.EpubReadingStore
import eu.decentnewsroom.bookshelf.data.epub.EpubReference
import eu.decentnewsroom.bookshelf.data.epub.EpubRepository
import eu.decentnewsroom.bookshelf.data.epub.EpubSpineOccurrence
import eu.decentnewsroom.bookshelf.data.epub.EpubTarget
import eu.decentnewsroom.bookshelf.data.epub.EpubTextAnchor
import eu.decentnewsroom.bookshelf.data.highlights.EpubCitation
import eu.decentnewsroom.bookshelf.data.highlights.EpubHighlightSource
import eu.decentnewsroom.bookshelf.data.highlights.HighlightAnchors
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.data.rendering.isReaderTextBoundary
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class EpubJump(
    val target: EpubTarget,
    val position: EpubPosition? = null,
    val anchor: EpubTextAnchor? = position?.anchor,
)

internal sealed interface EpubSection {
    data class Ready(val document: ReaderChapterDocument) : EpubSection
    data class Unavailable(val explanation: String) : EpubSection
}

/** A local reader holds only the visible spine occurrence and its immediate neighbors. */
internal class EpubSectionWindow(
    val spine: List<EpubSpineOccurrence>,
    prior: EpubPosition?,
    private val loadDocument: suspend (EpubSpineOccurrence) -> ReaderChapterDocument,
) {
    val spineIndexes = spine.mapIndexed { i, occurrence -> occurrence.key to i }.toMap()
    private val loaded = mutableStateMapOf<String, EpubSection>()
    val sections: Map<String, EpubSection> get() = loaded
    private val linearOrdinals = spine.mapTo(mutableSetOf()) { it.ordinal }
    private val verified = mutableStateMapOf<Int, Boolean>().apply {
        prior?.takeIf { it.normalizationVersion == EPUB_NORMALIZATION_VERSION }
            ?.verifiedOrdinals?.forEach { put(it, true) }
    }
    val verifiedOrdinals by derivedStateOf {
        verified.filter { (ordinal, ready) -> ready && ordinal in linearOrdinals }.keys.sorted()
    }

    suspend fun load(occurrence: EpubSpineOccurrence): EpubSection {
        loaded[occurrence.key]?.let { return it }
        val state = try {
            val document = loadDocument(occurrence)
            if (document.blocks.isEmpty()) EpubSection.Unavailable("This EPUB section has no readable content.")
            else EpubSection.Ready(document)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            EpubSection.Unavailable(error.message ?: "This EPUB section could not be read.")
        }
        currentCoroutineContext().ensureActive()
        loaded[occurrence.key] = state
        if (occurrence.linear) verified[occurrence.ordinal] = state is EpubSection.Ready
        return state
    }

    fun retry(occurrence: EpubSpineOccurrence) {
        loaded.remove(occurrence.key)
    }

    suspend fun focus(active: EpubSpineOccurrence) {
        val ordinal = spineIndexes[active.key]
        val adjacent = if (ordinal == null) emptyList() else listOfNotNull(
            spine.getOrNull(ordinal + 1), spine.getOrNull(ordinal - 1),
        )
        val keep = (adjacent + active).mapTo(mutableSetOf()) { it.key }
        loaded.keys.toList().filterNot(keep::contains).forEach { loaded.remove(it) }
        load(active)
        for (next in adjacent) load(next)
    }
}

/**
 * Scoped to a single imported copy. Composition owns measurement and scrolling.
 * Every write carries the original import generation so a late callback
 * cannot recreate data after removal or attach it to a new import of the file.
 */
internal class EpubReaderSession private constructor(
    val book: EpubBook,
    val generation: Long,
    val source: EpubDocumentSource,
    private val store: EpubReadingStore,
    position: EpubPosition?,
    initialHighlights: List<EpubPrivateHighlight>,
    val initialHighlightRevision: Long,
    val initialTarget: EpubTarget?,
) {
    val window = EpubSectionWindow(source.packageIndex.spine.filter { it.linear }, position, source::load)
    private val returns = mutableStateListOf<EpubJump>()
    val canReturn get() = returns.isNotEmpty()
    private val highlightMutex = Mutex()
    private val citation by lazy { EpubCitation.from(book, source.packageIndex.isbn) }
    val contentsByOccurrence by lazy { source.packageIndex.contents.groupBy { it.target?.occurrence?.key } }
    var highlights by mutableStateOf(initialHighlights)
        private set
    val readerHighlights by derivedStateOf {
        highlights.mapIndexed { index, saved ->
            val chapter = saved.chapterTitle.ifBlank {
                // Older records lack a heading. Avoid attributing a passage to an arbitrary subchapter.
                val entries = contentsByOccurrence[saved.anchor.occurrenceKey].orEmpty()
                val section = entries.singleOrNull() ?: entries.firstOrNull { it.target?.fragment == null }
                section?.title ?: entries.firstOrNull()?.target?.occurrence?.let { "Section ${it.ordinal + 1}" }.orEmpty()
            }
            val metadata = citation.copy(chapter = EpubCitation.field(chapter).ifBlank { "EPUB section" }).withoutQuote(saved.quote)
            saved.asReaderHighlight(EpubHighlightSource(book.id, generation, metadata), index)
        }
    }
    var lastPosition by mutableStateOf(position)
        private set

    fun initialJump(): EpubJump = initialTarget?.let { EpubJump(it) } ?: resume()

    private fun resume(): EpubJump {
        val prior = lastPosition
        val occurrence = prior?.anchor?.occurrenceKey?.let(window.spineIndexes::get)?.let(window.spine::get)
        return EpubJump(EpubTarget(occurrence ?: window.spine.first()), prior.takeIf { occurrence != null })
    }

    fun navigate(target: EpubTarget, returnTo: EpubJump?, anchor: EpubTextAnchor?): EpubJump {
        if (returnTo != null && returns.size < 16) returns.add(returnTo)
        else if (target.occurrence.linear) returns.clear()
        return EpubJump(target, anchor = anchor)
    }

    fun returnFromNote(): EpubJump = returns.removeLastOrNull() ?: resume()

    fun record(position: EpubPosition) {
        lastPosition = position.copy(updatedAtMillis = System.currentTimeMillis())
    }

    fun flush() {
        lastPosition?.let { store.queuePosition(book.id, generation, it) }
    }

    suspend fun refreshHighlights() = highlightMutex.withLock {
        highlights = store.highlights(book.id, generation)
    }

    suspend fun saveHighlight(
        occurrence: EpubSpineOccurrence,
        document: ReaderChapterDocument,
        blockKey: String,
        start: Int,
        end: Int,
    ): Boolean = highlightMutex.withLock {
        val text = document.displayedText
        require(end > start && text.isReaderTextBoundary(start) && text.isReaderTextBoundary(end)) {
            "Select text within this chapter."
        }
        val quote = text.substring(start, end)
        require(quote.isNotBlank() && quote.length <= 16_384) { "Select a passage of up to 16,384 characters." }
        val entries = contentsByOccurrence[occurrence.key].orEmpty()
        val key = activeEpubContentsKey(entries, document, start)
        val chapter = entries.firstOrNull { it.key == key }?.title
            ?: if (occurrence.ordinal >= 0) "Section ${occurrence.ordinal + 1}" else "EPUB note"
        val context = HighlightAnchors.context(text, start, end).takeIf {
            it != quote && it.toByteArray(Charsets.UTF_8).size <= NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH
        }.orEmpty()
        val highlight = EpubPrivateHighlight(
            id = UUID.randomUUID().toString(),
            anchor = EpubTextAnchor.capture(occurrence.key, document, blockKey, start),
            quote = quote, resourcePath = occurrence.path, createdAtMillis = System.currentTimeMillis(),
            chapterTitle = chapter, context = context,
        )
        highlights = store.updateHighlights(book.id, generation) { saved ->
            if (saved.any { it.anchor.occurrenceKey == occurrence.key && it.quote == quote && it.range(document)?.first == start }) saved
            else saved + highlight
        } ?: error("This EPUB is no longer in My Books.")
        highlights.any { it.id == highlight.id }
    }

    companion object {
        suspend fun open(
            bookId: ReaderPublicationId.LocalEpub,
            repository: EpubRepository,
            cache: EpubDerivativeCache,
            store: EpubReadingStore,
            initialReference: EpubReference?,
            highlightRevision: Long,
        ): EpubReaderSession {
            val book = repository.book(bookId.sha256)
                ?: error("This EPUB is no longer in My Books.")
            val generation = withContext(Dispatchers.IO) { repository.importGeneration(book.id) }
                ?: error("This EPUB is no longer in My Books.")
            val index = repository.openPackage(book)
            val position = store.position(book.id)
            val highlights = store.highlights(book.id, generation)
            check(withContext(Dispatchers.IO) { repository.importGeneration(book.id) } == generation) {
                "This EPUB changed while opening. Try again."
            }
            return EpubReaderSession(
                book, generation, EpubDocumentSource(index, cache, repository, generation), store,
                position, highlights, highlightRevision, initialReference?.let { index.target(it) },
            )
        }
    }
}

/** A presentation only. The EPUB anchor and private record stay in the per-import store. */
internal fun EpubPrivateHighlight.asReaderHighlight(source: EpubHighlightSource, index: Int) = ReaderHighlight(
    id = id,
    bookCoordinate = "",
    chapterCoordinate = anchor.occurrenceKey,
    chapterTitle = source.metadata.chapter,
    quote = quote,
    context = context,
    startOffset = anchor.textOffset,
    endOffset = anchor.textOffset + quote.length,
    prefix = "",
    suffix = "",
    comment = comment,
    // Existing files stored highlights in insertion order without timestamps.
    createdAtMillis = createdAtMillis.takeIf { it > 0 } ?: index.toLong(),
    publishedEventId = publishedEventId,
    epubSource = source,
)
