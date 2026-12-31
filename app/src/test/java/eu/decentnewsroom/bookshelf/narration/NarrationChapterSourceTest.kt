package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.EpubOutlineEntry
import eu.decentnewsroom.bookshelf.data.epub.EpubPackage
import eu.decentnewsroom.bookshelf.data.epub.EpubResource
import eu.decentnewsroom.bookshelf.data.epub.EpubSpineOccurrence
import eu.decentnewsroom.bookshelf.data.epub.EpubTarget
import eu.decentnewsroom.bookshelf.data.mercury.ChapterEventSource
import eu.decentnewsroom.bookshelf.data.mercury.MercuryApiClient
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.reader.OfflineBookCache
import eu.decentnewsroom.bookshelf.data.reader.ReaderContentCoordinator
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCache
import eu.decentnewsroom.bookshelf.data.rendering.ChapterRenderer
import eu.decentnewsroom.bookshelf.data.rendering.RenderedChapter
import eu.decentnewsroom.bookshelf.data.rendering.parseNormalizedChapter
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import eu.decentnewsroom.bookshelf.domain.PublicationChildReference
import eu.decentnewsroom.bookshelf.domain.PublicationOutlineNode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NarrationChapterSourceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val author = "1".repeat(64)

    @Test
    fun followsRepeatedCoordinatesAcrossDivisionBoundariesWithoutSkippingHoles() = runBlocking {
        val detail = book(2)
        val first = detail.chapters.first().copy(occurrenceKey = "a")
        val second = first.copy(occurrenceKey = "b", position = 2)
        val leaf = PublicationChildReference.fromChapter(first.reference)
        val outline = listOf(
            division("part-a"),
            PublicationOutlineNode("a", "part-a", leaf, depth = 1, chapterIndex = 0),
            division("part-b"),
            PublicationOutlineNode("b", "part-b", leaf, depth = 1, chapterIndex = 1),
        )
        val nested = detail.copy(
            summary = detail.summary.copy(chapterRefs = listOf(first.reference, second.reference)),
            chapters = listOf(first, second),
            outline = outline,
        )
        val source = sources().nostr(nested)
        val next = requireNotNull(source.next(source.at("a")))
        assertEquals("b", next.occurrence)
        assertSame(source, next.source)
        assertNull(source.next(next))

        val hole = nested.copy(
            outline = outline.take(2) + division("missing").copy(resolution = OutlineResolution.TIMEOUT) + outline.drop(2),
            summary = nested.summary.copy(sectionStreamKnown = false),
        )
        val blocked = sources().nostr(hole)
        unavailable { blocked.next(blocked.at("a")) }
        unavailable { blocked.next(blocked.at("b")) }
        unavailable { blocked.at("missing") }
    }

    @Test
    fun usesOnlyMatchingEditionFromReaderCacheWhenOffline() = runBlocking {
        val root = temporary.newFolder()
        val cache = OfflineBookCache(root)
        val detail = book(2, deferred = true)
        val source = sources(cache).nostr(detail)
        val complete = book(2)
        val first = source.at(detail.chapters.first().occurrenceKey)
        cache.save(complete.copy(summary = complete.summary.copy(id = "f".repeat(64))))
        unavailable { source.next(first) }
        cache.save(complete)
        val second = requireNotNull(source.next(first))
        assertEquals("<p>Text 1</p>", second.html)
        assertEquals(complete.chapters[1].id, second.revision)
    }

    @Test
    fun retainsOneFetchedPageWithoutWritingTheReaderSnapshot() = runBlocking {
        val cache = OfflineBookCache(temporary.newFolder())
        val online = MutableStateFlow(true)
        val requests = mutableListOf<Int>()
        val detail = book(53, deferred = true)
        val source = sources(cache, online) { references ->
            requests += references.size
            references.map { ref ->
                NostrEvent(
                    id = ref.identifier.toInt().toString(16).padStart(64, '0'),
                    pubkey = author, kind = BookKinds.PUBLICATION_CONTENT, createdAt = 1L,
                    tags = listOf(listOf("d", ref.identifier)), content = "Body ${ref.identifier}",
                )
            }
        }.nostr(detail)
        val first = source.at(detail.chapters[0].occurrenceKey)
        val second = requireNotNull(source.next(first))
        assertEquals("<p>Body 1</p>", second.html)
        online.value = false
        assertEquals("<p>Body 2</p>", source.next(second)?.html)
        unavailable { source.at(detail.chapters[50].occurrenceKey) }
        assertEquals(listOf(49), requests)
        online.value = true
        assertEquals("<p>Body 52</p>", source.at(detail.chapters.last().occurrenceKey).html)
        assertEquals(listOf(49, 3), requests)
        assertNull(cache.load(detail.summary.coordinate))
    }

    @Test
    fun disconnectCancelsAnInFlightPageAndReportsUnavailable() = runBlocking {
        val online = MutableStateFlow(true)
        val requested = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val source = sources(online = online) {
            requested.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }.nostr(book(2, deferred = true))
        withTimeout(5_000) {
            val result = async { unavailable { source.at("30041:$author:1") } }
            requested.await()
            online.value = false
            cancelled.await()
            result.await()
        }
    }

    @Test
    fun epubUsesLinearSpineOrderAndOccurrenceIdentityEvenForRepeatedDocuments() = runBlocking {
        val book = EpubBook("hash", "Book", "Author", language = "de")
        val first = EpubSpineOccurrence(0, "body.xhtml", true, "one")
        val note = EpubSpineOccurrence(1, "note.xhtml", false, "note")
        val second = EpubSpineOccurrence(2, "body.xhtml", true, "two")
        val linked = EpubResource("footnotes.xhtml", "application/xhtml+xml", emptySet())
        val index = EpubPackage(
            book.id, temporary.newFile(), mapOf(linked.path to linked), listOf(first, note, second),
            listOf(EpubOutlineEntry("start", null, 0, "Opening", EpubTarget(first))),
        )
        val loaded = mutableListOf<String>()
        val source = EpubNarrationSource(book, index) {
            loaded += it.key
            parseNormalizedChapter(Jsoup.parseBodyFragment("<p>Text</p>").body())
        }
        val chapter = source.at("one")
        assertEquals("Opening", chapter.chapterTitle)
        val next = requireNotNull(source.next(chapter))
        assertEquals("two", next.occurrence)
        assertEquals("Section 2", next.chapterTitle)
        assertEquals("de", next.language)
        assertSame(source, next.source)
        assertNull(source.next(next))
        unavailable { source.next(next.copy(revision = "other")) }
        assertEquals(listOf("one", "two"), loaded)

        assertNull(source.at("note").source)
        val footnote = source.at("hash:-1:footnotes.xhtml")
        assertNull(footnote.source)
        assertEquals("Note", footnote.chapterTitle)
        unavailable { source.at("other:-1:footnotes.xhtml") }
        unavailable { source.at("hash:-1:missing.xhtml") }
        assertEquals(listOf("one", "two", "note", "hash:-1:footnotes.xhtml"), loaded)
    }

    private suspend fun unavailable(action: suspend () -> Any?) {
        val failure = runCatching { action() }.exceptionOrNull()
        assertTrue(failure is NarrationException && failure.reason == NarrationError.ChapterUnavailable)
    }

    private fun sources(
        cache: OfflineBookCache = OfflineBookCache(temporary.newFolder()),
        online: MutableStateFlow<Boolean> = MutableStateFlow(false),
        fetch: suspend (List<ChapterReference>) -> List<NostrEvent> = { error("No network expected") },
    ): NarrationChapterSources {
        val events = object : ChapterEventSource {
            override suspend fun fetchChapters(references: List<ChapterReference>) = fetch(references)
        }
        val client = OkHttpClient.Builder().addInterceptor { error("No HTTP expected") }.build()
        val repository = MercuryBookRepository(MercuryApiClient(client, "https://example.test"), chapterEventSource = events)
        val html = ChapterHtmlCache(temporary.newFolder(), object : ChapterRenderer {
            override suspend fun render(source: String) = RenderedChapter.Html("<p>$source</p>")
        })
        return NarrationChapterSources(ReaderContentCoordinator(repository, cache, html) { online.value }, html, online)
    }

    private fun division(id: String) = PublicationOutlineNode(
        id, reference = PublicationChildReference(BookKinds.PUBLICATION_INDEX, "30040:$author:$id", author, id),
    )

    private fun book(count: Int, deferred: Boolean = false): BookDetail {
        val chapters = List(count) { index ->
            val available = !deferred || index == 0
            val ref = ChapterReference("30041:$author:$index", author, index.toString(), null, null)
            BookChapter(
                ref, index + 1, available, "Chapter $index", null, "Text $index".takeIf { available },
                index.toString(16).padStart(64, '0').takeIf { available }, 1L.takeIf { available },
                isDeferred = !available,
            )
        }
        val summary = BookSummary(
            id = "a".repeat(64), coordinate = "30040:$author:book", pubkey = author, identifier = "book",
            title = "Book", summary = null, authors = emptyList(), coverImageUrl = null, sourceUrl = null,
            language = "en", releaseDate = null, version = null, type = "book", topics = emptyList(), relay = null,
            createdAt = 1, chapterCount = count, chapterRefs = chapters.map { it.reference },
        )
        val available = chapters.count { it.available }
        return BookDetail(summary, chapters, available, count - available, deferred)
    }
}
