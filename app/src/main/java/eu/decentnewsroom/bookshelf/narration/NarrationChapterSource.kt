package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.EpubDocumentSource
import eu.decentnewsroom.bookshelf.data.epub.EpubPackage
import eu.decentnewsroom.bookshelf.data.epub.EpubReference
import eu.decentnewsroom.bookshelf.data.epub.EpubSpineOccurrence
import eu.decentnewsroom.bookshelf.data.mercury.BOOK_CHAPTER_BATCH_SIZE
import eu.decentnewsroom.bookshelf.data.reader.ReaderContentCoordinator
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCache
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterDocument
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import eu.decentnewsroom.bookshelf.domain.effectiveOutline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The caller owns prefetch and its cancellation. Only a verified end returns null. */
internal fun interface NarrationChapterSource {
    suspend fun next(chapter: NarrationChapter): NarrationChapter?
    suspend fun at(occurrence: String): NarrationChapter = unavailable()
}

/** Process dependencies only. Each source follows the edition the user chose in the reader. */
internal class NarrationChapterSources(
    private val content: ReaderContentCoordinator,
    private val html: ChapterHtmlCache,
    private val online: StateFlow<Boolean>,
) {
    fun nostr(detail: BookDetail): NarrationChapterSource =
        NostrNarrationSource(detail, content, html, online)

    fun epub(book: EpubBook, source: EpubDocumentSource): NarrationChapterSource =
        EpubNarrationSource(book, source.packageIndex, source::load)
}

private class NostrNarrationSource(
    detail: BookDetail,
    private val content: ReaderContentCoordinator,
    private val html: ChapterHtmlCache,
    private val online: StateFlow<Boolean>,
) : NarrationChapterSource {
    private val publication = ReaderPublicationId.Nostr(detail.summary.coordinate)
    private val outline = detail.effectiveOutline()
    private val book = detail.copy(chapters = detail.chapters.map { it.forNarration() })
    private val loading = Mutex()
    private var page = emptyMap<String, BookChapter>()

    override suspend fun next(chapter: NarrationChapter): NarrationChapter? = readSection {
        if (chapter.publication != publication || book.summary.isAudiobook ||
            chapter.summary?.id?.let { it != book.summary.id } == true
        ) unavailable()
        val position = outline.indexOfFirst { it.occurrenceKey == chapter.occurrence }
        val index = outline.getOrNull(position)?.chapterIndex ?: unavailable()
        val current = book.chapters.getOrNull(index) ?: unavailable()
        if (current.occurrenceKey != chapter.occurrence ||
            (current.id != null && current.id != chapter.revision)
        ) unavailable()
        // The flat chapter list omits unresolved divisions. Stepping through the displayed
        // outline instead prevents silently jumping across a missing branch.
        for (i in position + 1 until outline.size) {
            val node = outline[i]
            if (node.isDivision) {
                val hasCachedChildren = node.resolution == OutlineResolution.STALE &&
                    (outline.getOrNull(i + 1)?.depth ?: -1) > node.depth
                if (node.resolution != OutlineResolution.RESOLVED && !hasCachedChildren) unavailable()
                continue
            }
            if (node.chapterIndex != index + 1) unavailable()
            return@readSection at(node.occurrenceKey)
        }
        if (!book.summary.sectionStreamKnown || book.summary.chapterRefs.size != book.summary.chapterCount ||
            index != book.chapters.lastIndex ||
            index + 1 != book.summary.chapterCount
        ) unavailable()
        null
    }

    override suspend fun at(occurrence: String): NarrationChapter = readSection {
        val node = outline.firstOrNull { it.occurrenceKey == occurrence } ?: unavailable()
        val index = node.chapterIndex ?: unavailable()
        val original = book.chapters.getOrNull(index) ?: unavailable()
        if (book.summary.isAudiobook || original.occurrenceKey != occurrence ||
            original.reference.coordinate != node.reference.coordinate
        ) unavailable()
        val chapter = if (original.available) original else loading.withLock {
            page[occurrence] ?: loadPage(index)
        }
        val rendered = chapter.renderedHtml?.takeIf(String::isNotBlank)
            ?: html.renderBook(book.copy(chapters = listOf(chapter))).chapters.single().renderedHtml
        NarrationChapter(
            publication = publication,
            bookTitle = book.summary.title,
            chapterTitle = chapter.title,
            occurrence = occurrence,
            revision = chapter.id ?: unavailable(),
            language = book.summary.languages.firstOrNull(),
            html = rendered?.takeIf(String::isNotBlank) ?: unavailable(),
            summary = book.summary,
            source = this,
        )
    }

    /** Keep at most one additional page. The visible reader may already have cached it. */
    private suspend fun loadPage(index: Int): BookChapter {
        val start = index / BOOK_CHAPTER_BATCH_SIZE * BOOK_CHAPTER_BATCH_SIZE
        val end = minOf(start + BOOK_CHAPTER_BATCH_SIZE, book.chapters.size)
        fun matchingPage(snapshot: BookDetail): Map<String, BookChapter> {
            if (snapshot.summary.id != book.summary.id || snapshot.summary.coordinate != book.summary.coordinate ||
                snapshot.summary.structureFingerprint != book.summary.structureFingerprint || snapshot.summary.isAudiobook
            ) return emptyMap()
            return buildMap {
                for (i in start until end) {
                    val wanted = book.chapters[i]
                    if (wanted.available) continue
                    val candidate = snapshot.chapters.getOrNull(i) ?: continue
                    if (!candidate.available || candidate.id == null || candidate.occurrenceKey != wanted.occurrenceKey ||
                        candidate.reference.coordinate != wanted.reference.coordinate ||
                        (wanted.id != null && wanted.id != candidate.id)
                    ) continue
                    put(candidate.occurrenceKey, candidate.forNarration())
                }
            }
        }
        val key = book.chapters[index].occurrenceKey
        val cached = content.cached(book.summary, isSaved = false)?.let(::matchingPage).orEmpty()
        if (key in cached) {
            page = cached
        } else {
            // No reader progress, publication refresh or durable snapshot writes from the service.
            val remote = fetchWhileOnline(index)
            page = matchingPage(remote) + cached
        }
        return page[key] ?: unavailable()
    }

    private suspend fun fetchWhileOnline(index: Int): BookDetail = coroutineScope {
        if (!online.value) unavailable()
        val request = async(start = CoroutineStart.LAZY) {
            content.loadChapterBatch(book, index, isSaved = false).detail
        }
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            online.first { !it }
            request.cancel()
        }
        try {
            request.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            unavailable()
        } finally {
            watcher.cancel()
        }
    }

    private fun BookChapter.forNarration() = copy(
        sourceEvent = null,
        renderedHtmlCachePath = null,
        content = this.content.takeIf { renderedHtml.isNullOrBlank() },
    )
}

internal fun EpubPackage.narratedOccurrence(key: String): EpubSpineOccurrence? {
    spine.firstOrNull { it.key == key }?.let { return it }
    // A linked note outside the spine must resolve to the exact same XHTML resource
    // in the current package. Never construct a document directly from a saved path.
    val prefix = "$hash:-1:"
    if (!key.startsWith(prefix)) return null
    return target(EpubReference(key.removePrefix(prefix), null))?.occurrence?.takeIf { it.key == key }
}

/** Reuse the generation-checked local document loader, without retaining its UI window. */
internal class EpubNarrationSource(
    private val book: EpubBook,
    private val index: EpubPackage,
    private val load: suspend (EpubSpineOccurrence) -> ReaderChapterDocument,
) : NarrationChapterSource {
    private val publication = ReaderPublicationId.LocalEpub(book.id)
    private val spine = index.spine.filter { it.linear }
    private val titles = index.contents.groupBy { it.target?.occurrence?.key }
    private val revision = index.hash

    override suspend fun next(chapter: NarrationChapter): NarrationChapter? = readSection {
        if (chapter.publication != publication || chapter.revision != revision) unavailable()
        val position = spine.indexOfFirst { it.key == chapter.occurrence }
        if (position < 0) unavailable()
        spine.getOrNull(position + 1)?.let { at(it.key) }
    }

    override suspend fun at(occurrence: String): NarrationChapter = readSection {
        if (revision != book.id) unavailable()
        val entry = index.narratedOccurrence(occurrence) ?: unavailable()
        NarrationChapter(
            publication = publication,
            bookTitle = book.title,
            chapterTitle = titles[occurrence]?.firstOrNull()?.title
                ?: if (entry.linear) "Section ${spine.indexOf(entry) + 1}" else "Note",
            occurrence = occurrence,
            revision = revision,
            language = book.language.ifBlank { null },
            document = load(entry),
            source = if (entry.linear) this else null,
        )
    }
}

private suspend fun <T> readSection(load: suspend () -> T): T = withContext(Dispatchers.IO) {
    try {
        load()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        unavailable()
    }
}

private fun unavailable(): Nothing = throw NarrationException(NarrationError.ChapterUnavailable)
