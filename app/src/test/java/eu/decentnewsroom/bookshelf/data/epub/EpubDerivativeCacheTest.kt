package eu.decentnewsroom.bookshelf.data.epub

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EpubDerivativeCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun removesOnlySelectedBookAndRejectsLateWrites() = runBlocking {
        val directory = folder.newFolder()
        val firstBook = "a".repeat(64)
        val otherBook = "b".repeat(64)
        val path = "Text/chapter.xhtml"
        val markup = "<body><p>Chapter</p></body>".toByteArray()
        val cache = EpubDerivativeCache(directory)
        val initialGeneration = cache.snapshot()
        cache.write(firstBook, path, initialGeneration, markup)
        cache.write(otherBook, path, initialGeneration, markup)
        assertArrayEquals(markup, cache.read(firstBook, path, initialGeneration))

        EpubDerivativeCache(directory).remove(firstBook)
        cache.write(firstBook, path, initialGeneration, markup)
        val currentGeneration = cache.snapshot()
        assertNull(cache.read(firstBook, path, currentGeneration))
        assertArrayEquals(markup, cache.read(otherBook, path, currentGeneration))

        cache.clear()
        cache.write(otherBook, path, currentGeneration, markup)
        assertEquals(0L, cache.sizeBytes())
    }

    @Test
    fun discardsCorruptionAndBoundsTheNumberOfDerivatives() {
        val directory = folder.newFolder()
        val hash = "c".repeat(64)
        val cache = EpubDerivativeCache(directory)
        val generation = cache.snapshot()
        val markup = "<body><p>Local</p></body>".toByteArray()
        cache.write(hash, "book.xhtml", generation, markup)
        val entries = File(directory, "epub/$hash")
        val entry = entries.listFiles().orEmpty().single()
        entry.writeBytes(ByteArray(entry.length().toInt()))
        assertNull(cache.read(hash, "book.xhtml", generation))
        assertTrue(entries.listFiles().orEmpty().isEmpty())

        repeat(193) { index -> cache.write(hash, "section$index.xhtml", generation, markup) }
        assertEquals(192, entries.listFiles().orEmpty().size)
    }
}
