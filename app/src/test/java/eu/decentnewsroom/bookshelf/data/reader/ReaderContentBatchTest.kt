package eu.decentnewsroom.bookshelf.data.reader

import eu.decentnewsroom.bookshelf.data.mercury.ChapterEventSource
import eu.decentnewsroom.bookshelf.data.mercury.MercuryApiClient
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.rendering.ChapterHtmlCache
import eu.decentnewsroom.bookshelf.data.rendering.PlainTextChapterRenderer
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.PublicationChildReference
import eu.decentnewsroom.bookshelf.domain.PublicationOutlineNode
import eu.decentnewsroom.bookshelf.domain.publicationOccurrenceKey
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Files

class ReaderContentBatchTest {
    @Test
    fun detectsPublicationRevisionsWithoutTreatingRenderingOrAvailabilityAsChanges() {
        val cached = largeBook()
        val rendered = cached.copy(chapters = cached.chapters.mapIndexed { index, chapter ->
            if (index == 0) chapter.copy(renderedHtml = "<p>New rendering</p>")
            else if (index == 50) chapter.copy(available = true, isDeferred = false, id = "b".repeat(64))
            else chapter
        })
        assertFalse(hasReaderPublicationChanges(cached, rendered))
        assertTrue(hasReaderPublicationChanges(cached, cached.copy(summary = cached.summary.copy(id = "b".repeat(64)))))
        assertTrue(hasReaderPublicationChanges(cached, cached.copy(chapters = cached.chapters.mapIndexed { index, chapter ->
            if (index == 0) chapter.copy(id = "c".repeat(64)) else chapter
        })))
    }

    @Test
    fun cachedSnapshotLoadsWithoutStartingRemoteRequests() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-first").toFile()
        try {
            val book = largeBook()
            var requests = 0
            val source = object : ChapterEventSource {
                override suspend fun fetchChapters(references: List<ChapterReference>): List<NostrEvent> {
                    requests++
                    error("Cached opening must not fetch chapters")
                }
            }
            val client = OkHttpClient.Builder().addInterceptor { error("Cached opening must not fetch HTTP") }.build()
            val repository = MercuryBookRepository(MercuryApiClient(client, "https://example.test"), chapterEventSource = source)
            val cache = OfflineBookCache(root)
            val coordinator = ReaderContentCoordinator(repository, cache, ChapterHtmlCache(root, PlainTextChapterRenderer())) { true }
            cache.save(book)

            val cached = requireNotNull(coordinator.cached(book.summary, isSaved = true))
            assertEquals(book.chapters[0].content, cached.chapters[0].content)
            assertEquals(book.chapters[0].renderedHtml, cached.chapters[0].renderedHtml)
            assertEquals(0, requests)
            assertEquals(book.chapters[0].content, coordinator.cached(book.summary, isSaved = false)?.chapters?.get(0)?.content)
            val offline = ReaderContentCoordinator(repository, cache, ChapterHtmlCache(root, PlainTextChapterRenderer())) { false }
            assertEquals(book.chapters[0].content, offline.open(book.summary, isSaved = false).chapters[0].content)
            assertEquals(0, requests)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun savesSeparateBatchesThenDownloadsRemainingForOfflineReading() = runBlocking {
        val root = Files.createTempDirectory("reader-batch-offline").toFile()
        try {
            val book = largeBook()
            val requests = mutableListOf<List<String>>()
            val source = object : ChapterEventSource {
                override suspend fun fetchChapters(references: List<ChapterReference>): List<NostrEvent> {
                    requests.add(references.map { it.identifier })
                    return references.map { ref ->
                        NostrEvent(id = ref.identifier.removePrefix("chapter-").toInt().toString(16).padStart(64, '0'),
                            pubkey = ref.pubkey, kind = 30041, createdAt = 1,
                            tags = listOf(listOf("d", ref.identifier)), content = "Text ${ref.identifier}")
                    }
                }
            }
            val client = OkHttpClient.Builder().addInterceptor { error("No HTTP fallback expected") }.build()
            val repository = MercuryBookRepository(MercuryApiClient(client, "https://example.test"),
                chapterEventSource = source)
            val cache = OfflineBookCache(root)
            val html = ChapterHtmlCache(root, PlainTextChapterRenderer())
            val coordinator = ReaderContentCoordinator(repository, cache, html) { true }
            cache.save(book)

            val lastBatch = coordinator.loadChapterBatch(book, 550, isSaved = true)
            assertTrue(lastBatch.saved)
            val partial = requireNotNull(cache.load(book.summary.coordinate))
            assertTrue(partial.chapters[0].available)
            assertTrue(partial.chapters[550].available)
            assertTrue(partial.chapters[250].isDeferred)
            assertEquals(100, partial.availableChapterCount)

            // A later save of a windowed reader must preserve other downloaded batches.
            val windowed = lastBatch.detail.copy(chapters = lastBatch.detail.chapters.mapIndexed { index, chapter ->
                if (index < 50) chapter.copy(available = false, isDeferred = true, content = null,
                    renderedHtml = null, id = null, createdAt = null) else chapter
            }, availableChapterCount = 50, missingChapterCount = 551)
            coordinator.cacheOpenedBook(windowed)
            assertTrue(requireNotNull(cache.load(book.summary.coordinate)).chapters[0].available)

            val download = coordinator.downloadRemainingChapters(windowed)
            assertEquals(0, download.missing)
            val saved = requireNotNull(cache.load(book.summary.coordinate))
            assertEquals(601, saved.chapters.size)
            assertTrue(saved.chapters.all { it.available })
            assertTrue(requests.all { it.size <= 50 })
            val offline = ReaderContentCoordinator(repository, cache, html) { false }
            val reopened = offline.open(book.summary, isSaved = true)
            assertEquals("Text chapter-600", reopened.chapters[600].content)
            assertTrue(reopened.chapters.all { it.available })
        } finally { root.deleteRecursively() }
    }

    private fun largeBook(): BookDetail {
        val author = "1".repeat(64)
        val coordinate = "30040:$author:large"
        val chapters = (0 until 601).map { index ->
            val identifier = "chapter-$index"
            val ref = ChapterReference("30041:$author:$identifier", author, identifier, null, null)
            val loaded = index < 50
            BookChapter(ref, index + 1, loaded, identifier, null,
                if (loaded) "Text $identifier" else null, if (loaded) "a".repeat(64) else null,
                if (loaded) 1 else null, if (loaded) "<p>Text $identifier</p>" else null,
                occurrenceKey = publicationOccurrenceKey(coordinate, ref.coordinate), isDeferred = !loaded)
        }
        val summary = BookSummary(
            id = "a".repeat(64), coordinate = coordinate, pubkey = author, identifier = "large",
            title = "Large book", summary = null, authors = emptyList(), coverImageUrl = null,
            sourceUrl = null, language = null, releaseDate = null, version = null, type = "book",
            topics = emptyList(), relay = null, createdAt = 1, chapterCount = chapters.size,
            chapterRefs = chapters.map { it.reference },
        )
        val outline = chapters.mapIndexed { index, chapter ->
            PublicationOutlineNode(chapter.occurrenceKey, reference = PublicationChildReference.fromChapter(chapter.reference),
                title = chapter.title, chapterIndex = index)
        }
        return BookDetail(summary, chapters, 50, 551, true, outline)
    }
}
