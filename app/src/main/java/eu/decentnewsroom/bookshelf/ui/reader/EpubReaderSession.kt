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
import eu.decentnewsroom.bookshelf.data.epub.safeBoundary
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    private val generation: Long,
    val source: EpubDocumentSource,
    private val store: EpubReadingStore,
    position: EpubPosition?,
    initialHighlights: List<EpubPrivateHighlight>,
    val initialTarget: EpubTarget?,
) {
    val window = EpubSectionWindow(source.packageIndex.spine.filter { it.linear }, position, source::load)
    private val returns = mutableStateListOf<EpubJump>()
    val canReturn get() = returns.isNotEmpty()
    var highlights by mutableStateOf(initialHighlights)
        private set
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

    suspend fun removeHighlight(id: String) {
        store.updateHighlights(book.id, generation) { entries -> entries.filterNot { it.id == id } }
            ?.let { highlights = it }
    }

    suspend fun saveHighlight(
        occurrence: EpubSpineOccurrence,
        document: ReaderChapterDocument,
        blockKey: String,
        start: Int,
        end: Int,
    ) {
        val text = document.displayedText
        val safeStart = text.safeBoundary(start)
        val safeEnd = text.safeBoundary(end)
        val quote = if (safeEnd - safeStart in 1..4_000) text.substring(safeStart, safeEnd) else ""
        require(quote.isNotBlank()) { "Select a shorter passage to save a highlight." }
        val anchor = EpubTextAnchor.capture(occurrence.key, document, blockKey, safeStart)
        val highlight = EpubPrivateHighlight(UUID.randomUUID().toString(), anchor, quote, occurrence.path)
        store.updateHighlights(book.id, generation) { it + highlight }?.let { highlights = it }
    }

    companion object {
        suspend fun open(
            bookId: ReaderPublicationId.LocalEpub,
            repository: EpubRepository,
            cache: EpubDerivativeCache,
            store: EpubReadingStore,
            initialReference: EpubReference?,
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
                position, highlights, initialReference?.let { index.target(it) },
            )
        }
    }
}
