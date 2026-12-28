package eu.decentnewsroom.bookshelf.data.reader

import eu.decentnewsroom.bookshelf.domain.PublicationChildReference
import eu.decentnewsroom.bookshelf.domain.PublicationOutlineNode
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import eu.decentnewsroom.bookshelf.domain.publicationOccurrenceKey
import eu.decentnewsroom.bookshelf.domain.AudiobookTrack
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OfflineBookCacheTest {
    @Test
    fun contentSearchUsesAvailableCachedChapters() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-search").toFile()
        try {
            val cache = OfflineBookCache(root)
            val original = bookDetail()
            val book = original.copy(chapters = original.chapters.map { it.copy(content = "A hidden Needle in the text") })
            cache.save(book)
            assertEquals(setOf(book.summary.coordinate), cache.findContentMatches(listOf(book.summary.coordinate, "missing"), "needle"))
            assertTrue(cache.findContentMatches(listOf(book.summary.coordinate), "absent phrase").isEmpty())
            assertTrue(cache.findContentMatches(listOf(book.summary.coordinate), " ").isEmpty())
            cache.clear()
            assertTrue(cache.findContentMatches(listOf(book.summary.coordinate), "needle").isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
    @Test
    fun audiobookMetadataRoundTripsInDetachedAndSavedSnapshots() = runBlocking {
        val root = Files.createTempDirectory("audiobook-reader-snapshot").toFile()
        try {
            val book = nestedBook()
            val audio = AudiobookTrack("https://archive.org/audio.mp3", "audio/mpeg", 798, "Kristen McQuillin")
            val audiobook = book.copy(
                summary = book.summary.copy(type = "audiobook", audioDurationSeconds = 10_731),
                chapters = book.chapters.map { it.copy(content = null, renderedHtml = null, audio = audio) },
            )
            val cache = OfflineBookCache(root)
            cache.save(audiobook)

            val detached = OfflineBookCache.encodeDetail(audiobook)
            val loadedFromCache = requireNotNull(cache.load(audiobook.summary.coordinate))
            val loadedFromManifest = requireNotNull(OfflineBookCache.decodeDetail(detached, audiobook.summary.coordinate))
            assertEquals(loadedFromCache, loadedFromManifest)
            assertEquals(audiobook.outline, loadedFromManifest.outline)
            assertEquals(10_731L, loadedFromManifest.summary.audioDurationSeconds)
            assertEquals(audio, loadedFromManifest.chapters.single().audio)
            assertNull(loadedFromManifest.chapters.single().sourceEvent)
            assertNull(OfflineBookCache.decodeDetail(detached, "different-coordinate"))

            val legacy = audiobook.copy(
                summary = audiobook.summary.copy(audioDurationSeconds = null),
                chapters = audiobook.chapters.map { it.copy(audio = null) },
            )
            cache.save(legacy)
            val loadedLegacy = requireNotNull(cache.load(legacy.summary.coordinate))
            assertTrue(loadedLegacy.summary.isAudiobook)
            assertNull(loadedLegacy.summary.audioDurationSeconds)
            assertNull(loadedLegacy.chapters.single().audio)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyFiveHundredSectionPrefixRemainsReadableWithoutClaimingBookEnd() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-legacy-cap").toFile()
        try {
            val cache = OfflineBookCache(root)
            val book = bookWithSections(500)
            cache.store(book)
            removeKnownStreamFlag(root)

            val loaded = requireNotNull(cache.load(book.summary.coordinate))
            assertEquals(500, loaded.chapters.size)
            assertEquals("<p>cached</p>", loaded.chapters.first().renderedHtml)
            assertTrue(loaded.truncated)
            assertTrue(loaded.summary.sectionStreamKnown.not())

            cache.store(book)
            val refreshed = requireNotNull(cache.load(book.summary.coordinate))
            assertTrue(refreshed.summary.sectionStreamKnown)
            assertTrue(refreshed.truncated.not())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyShortBookKeepsKnownStreamCompatibility() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-legacy-short").toFile()
        try {
            val cache = OfflineBookCache(root)
            val book = bookWithSections(499)
            cache.store(book)
            removeKnownStreamFlag(root)

            val loaded = requireNotNull(cache.load(book.summary.coordinate))
            assertTrue(loaded.summary.sectionStreamKnown)
            assertTrue(loaded.truncated.not())
            assertEquals(499, loaded.chapters.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun roundTripOmitsSourceEventAndPreservesRenderedReaderContent() = runBlocking {
        val root = Files.createTempDirectory("reader-cache").toFile()
        try {
            val book = bookDetail()
            val cache = OfflineBookCache(root)

            cache.store(book)

            val loaded = cache.load(book.summary.coordinate)
            assertEquals(book.summary, loaded?.summary)
            assertEquals(book.chapters.size, loaded?.chapters?.size)
            assertEquals("<p>cached</p>", loaded?.chapters?.single()?.renderedHtml)
            assertNull(loaded?.chapters?.single()?.sourceEvent)
            assertEquals(1, cache.stats().entryCount)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun publicationLabelsRoundTripAndLegacySnapshotsKeepTheirLanguage() {
        val book = bookDetail()
        val labels = mapOf("ISO-639-1" to listOf("en", "es"), "license" to listOf("CC0-1.0"))
        val withLabels = book.copy(summary = book.summary.copy(labelsByNamespace = labels))
        val encoded = OfflineBookCache.encodeDetail(withLabels)
        val loaded = requireNotNull(OfflineBookCache.decodeDetail(encoded, book.summary.coordinate))
        assertEquals(labels, loaded.summary.labelsByNamespace)
        assertEquals(listOf("en", "es"), loaded.summary.languages)

        val snapshot = Json.parseToJsonElement(encoded.decodeToString()).jsonObject
        val legacySummary = JsonObject(snapshot.getValue("summary").jsonObject - "labelsByNamespace")
        val legacySnapshot = JsonObject(snapshot + ("summary" to legacySummary))
        val legacy = requireNotNull(
            OfflineBookCache.decodeDetail(legacySnapshot.toString().encodeToByteArray(), book.summary.coordinate),
        )
        assertTrue(legacy.summary.labelsByNamespace.isEmpty())
        assertEquals(listOf("en"), legacy.summary.languages)
    }

    @Test
    fun corruptDataIsAnUnreadableCacheMiss() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-corrupt").toFile()
        try {
            val cache = OfflineBookCache(root)
            val coordinate = bookDetail().summary.coordinate
            cache.store(bookDetail())
            val entry = root.resolve("bookshelf/reader-cache-v1").listFiles()!!.single()
            entry.writeText("not json")
            assertNull(cache.load(coordinate))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun temporarySnapshotsExpireAfterOneWeekButSavedSnapshotsRemain() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-expiry").toFile()
        try {
            var now = System.currentTimeMillis()
            val savedCoordinates = mutableSetOf<String>()
            val cache = OfflineBookCache(root, savedCoordinates = { savedCoordinates.toSet() }, nowMillis = { now })
            val template = bookDetail()
            val temporary = template.copy(summary = template.summary.copy(coordinate = "temporary"))
            val saved = template.copy(summary = template.summary.copy(coordinate = "saved"))
            cache.save(temporary)
            cache.save(saved)
            savedCoordinates.add(saved.summary.coordinate)

            now += OfflineBookCache.TEMPORARY_TTL_MILLIS - 1_000
            assertTrue(cache.load(temporary.summary.coordinate) != null)
            now += 2_000
            assertTrue(cache.load(temporary.summary.coordinate) != null) // Access extends the lifetime.
            now += OfflineBookCache.TEMPORARY_TTL_MILLIS + 1_000
            assertNull(cache.load(temporary.summary.coordinate))
            assertTrue(cache.load(saved.summary.coordinate) != null)
            assertEquals(1, cache.stats().entryCount)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun changingAllowanceAppliesOnSaveAndZeroDisablesByteEviction() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-allowance").toFile()
        try {
            val template = bookDetail()
            val first = template.copy(summary = template.summary.copy(coordinate = "first"))
            val second = template.copy(summary = template.summary.copy(coordinate = "second"))
            val size = OfflineBookCache.encodeDetail(first).size.toLong()
            val cache = OfflineBookCache(root, maxTotalBytes = 0)
            cache.save(first)
            cache.save(second)
            assertEquals(2, cache.stats().entryCount)
            cache.setStorageAllowanceBytes(size)
            cache.save(second)
            assertNull(cache.load(first.summary.coordinate))
            assertTrue(cache.load(second.summary.coordinate) != null)
            cache.setStorageAllowanceBytes(0)
            cache.save(first)
            assertEquals(2, cache.stats().entryCount)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun totalByteBudgetEvictsOldSnapshotsAndKeepsOversizeBook() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-budget").toFile()
        try {
            val template = bookDetail()
            val books = (1..3).map { index ->
                template.copy(summary = template.summary.copy(coordinate = "${template.summary.coordinate}-$index"))
            }
            val sizes = books.map { OfflineBookCache.encodeDetail(it).size.toLong() }
            val cache = OfflineBookCache(root, maxTotalBytes = sizes[0] + sizes[1])
            cache.save(books[0])
            root.resolve("bookshelf/reader-cache-v1").listFiles()!!.single().setLastModified(System.currentTimeMillis() - 10_000)
            cache.save(books[1])
            cache.save(books[2])
            assertNull(cache.load(books[0].summary.coordinate))
            assertTrue(cache.load(books[1].summary.coordinate) != null)
            assertTrue(cache.load(books[2].summary.coordinate) != null)
            assertTrue(cache.stats().sizeBytes <= sizes[0] + sizes[1])

            val tooLarge = books[2].copy(chapters = books[2].chapters.map {
                it.copy(content = "x".repeat((sizes.maxOrNull()!! + 1).toInt()))
            })
            cache.save(tooLarge)
            assertEquals(tooLarge.chapters.single().content,
                requireNotNull(cache.load(books[2].summary.coordinate)).chapters.single().content)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun removeAndClearAreIndependentAndAtomicTemporaryFilesDoNotCount() = runBlocking {
        val root = Files.createTempDirectory("reader-cache-clear").toFile()
        try {
            val cache = OfflineBookCache(root)
            val book = bookDetail()
            cache.store(book)
            val directory = root.resolve("bookshelf/reader-cache-v1")
            File(directory, "unrelated.tmp").writeText("temporary")
            assertEquals(1, cache.stats().entryCount)
            cache.remove(book.summary.coordinate)
            assertNull(cache.load(book.summary.coordinate))
            cache.store(book)
            cache.clear()
            assertEquals(0, cache.stats().entryCount)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nestedSnapshotPreservesDivisionAndLeafOccurrenceWithoutSignedSource() = runBlocking {
        val root = Files.createTempDirectory("nested-reader-cache").toFile()
        try {
            val cache = OfflineBookCache(root)
            val book = nestedBook()
            cache.save(book)
            val loaded = requireNotNull(cache.load(book.summary.coordinate))
            assertEquals(book.outline, loaded.outline)
            assertEquals(book.chapters.single().occurrenceKey, loaded.chapters.single().occurrenceKey)
            assertNull(loaded.chapters.single().sourceEvent)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun largeNestedSnapshotPreservesDeferredLeavesAndLoadedBatches() = runBlocking {
        val root = Files.createTempDirectory("large-nested-reader-cache").toFile()
        try {
            val template = nestedBook()
            val division = template.outline.first()
            val original = template.chapters.single()
            val chapters = (0 until 1_200).map { index ->
                val identifier = "scene-$index"
                val ref = original.reference.copy(
                    coordinate = "30041:${original.reference.pubkey}:$identifier", identifier = identifier,
                )
                val loaded = index in 0 until 50 || index in 1_150 until 1_200
                original.copy(reference = ref, position = index + 1,
                    occurrenceKey = publicationOccurrenceKey(division.occurrenceKey, ref.coordinate),
                    available = loaded, isDeferred = !loaded,
                    content = if (loaded) "source" else null,
                    renderedHtml = if (loaded) "<p>cached</p>" else null)
            }
            val outline = listOf(division) + chapters.mapIndexed { index, chapter ->
                PublicationOutlineNode(chapter.occurrenceKey, parentKey = division.occurrenceKey,
                    reference = PublicationChildReference.fromChapter(chapter.reference), depth = 1,
                    title = chapter.title, chapterIndex = index,
                    resolution = if (chapter.available) OutlineResolution.RESOLVED else OutlineResolution.UNAVAILABLE)
            }
            val book = template.copy(
                summary = template.summary.copy(chapterRefs = chapters.map { it.reference }, chapterCount = chapters.size),
                chapters = chapters, availableChapterCount = 100, missingChapterCount = 1_100,
                truncated = false, outline = outline,
            )
            val cache = OfflineBookCache(root)
            cache.save(book)
            val loaded = requireNotNull(cache.load(book.summary.coordinate))
            assertEquals(1_200, loaded.chapters.size)
            assertTrue(loaded.chapters[500].isDeferred)
            assertTrue(loaded.chapters[1_199].available)
            assertEquals(100, loaded.availableChapterCount)
            assertEquals(1_100, loaded.missingChapterCount)
            assertEquals(book.outline, loaded.outline)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun rejectsSnapshotWithInvalidParentPath() = runBlocking {
        val root = Files.createTempDirectory("nested-reader-invalid").toFile()
        try {
            val cache = OfflineBookCache(root)
            val book = nestedBook()
            cache.save(book)
            val entry = root.resolve("bookshelf/reader-cache-v1").listFiles()!!.single()
            entry.writeText(entry.readText().replace(book.outline.first().occurrenceKey, "invalid-parent"))
            assertNull(cache.load(book.summary.coordinate))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun missingSubtreeUsesStaleCacheButCompleteRemovalIsAuthoritative() {
        val cached = nestedBook()
        val unresolved = cached.copy(
            summary = cached.summary.copy(chapterRefs = emptyList(), chapterCount = 0, sectionStreamKnown = false),
            chapters = emptyList(), availableChapterCount = 0,
            outline = listOf(cached.outline.first().copy(resolution = OutlineResolution.UNAVAILABLE)),
        )
        val merged = mergeReaderSnapshots(cached, unresolved)
        assertEquals(1, merged.chapters.size)
        assertEquals(OutlineResolution.STALE, merged.outline.first().resolution)
        assertTrue(!merged.summary.sectionStreamKnown)
        assertEquals(cached.chapters.single().occurrenceKey, merged.chapters.single().occurrenceKey)
        val removed = unresolved.copy(
            summary = unresolved.summary.copy(sectionStreamKnown = true),
            outline = listOf(cached.outline.first()),
        )
        assertTrue(mergeReaderSnapshots(cached, removed).chapters.isEmpty())
    }

    @Test
    fun deferredChapterDoesNotReuseDifferentPinnedRevision() {
        val original = nestedBook()
        val oldId = "a".repeat(64)
        val newId = "b".repeat(64)
        val oldRef = original.chapters.single().reference.copy(eventId = oldId)
        val cached = original.copy(
            summary = original.summary.copy(chapterRefs = listOf(oldRef)),
            chapters = listOf(original.chapters.single().copy(reference = oldRef, id = oldId)),
            outline = original.outline.dropLast(1) + original.outline.last().copy(
                reference = PublicationChildReference.fromChapter(oldRef)),
        )
        val newRef = oldRef.copy(eventId = newId)
        val deferred = cached.chapters.single().copy(reference = newRef, available = false,
            content = null, renderedHtml = null, id = null, createdAt = null, isDeferred = true)
        val updated = cached.copy(
            summary = cached.summary.copy(chapterRefs = listOf(newRef)),
            chapters = listOf(deferred), availableChapterCount = 0, missingChapterCount = 1,
            truncated = true,
            outline = cached.outline.dropLast(1) + cached.outline.last().copy(
                reference = PublicationChildReference.fromChapter(newRef)),
        )

        val merged = mergeReaderSnapshots(cached, updated)
        assertTrue(merged.chapters.single().isDeferred)
        assertTrue(!merged.chapters.single().available)
        assertNull(merged.chapters.single().content)
        assertEquals(1, merged.missingChapterCount)

        // The same pinned revision remains a valid cached fallback.
        val sameRevision = updated.copy(summary = updated.summary.copy(chapterRefs = listOf(oldRef)),
            chapters = listOf(deferred.copy(reference = oldRef)),
            outline = cached.outline)
        val reused = mergeReaderSnapshots(cached, sameRevision)
        assertTrue(reused.chapters.single().available)
        assertEquals(oldId, reused.chapters.single().id)
    }

    @Test
    fun staleSubtreeMergeIsIdempotentAfterRemoteFailureOrRepeatedRefresh() {
        val cached = nestedBook()
        val partial = cached.copy(
            summary = cached.summary.copy(chapterRefs = emptyList(), chapterCount = 0, sectionStreamKnown = false),
            chapters = emptyList(), availableChapterCount = 0,
            outline = listOf(cached.outline.first().copy(resolution = OutlineResolution.UNAVAILABLE)),
        )
        val stale = mergeReaderSnapshots(cached, partial)
        assertEquals(stale, mergeReaderSnapshots(stale, stale))
        val mergedAgain = mergeReaderSnapshots(stale, stale.copy())
        assertEquals(stale.outline, mergedAgain.outline)
        assertEquals(stale.chapters, mergedAgain.chapters)
        assertEquals(mergedAgain.outline.size, mergedAgain.outline.map { it.occurrenceKey }.distinct().size)
    }

    @Test
    fun staleGraftBudgetIncludesFreshNodesThatFollowTheBranch() {
        val cached = nestedBook()
        val division = cached.outline.first()
        val remaining = (1 until 5_000).map { index ->
            val ref = division.reference.copy(coordinate = "30040:${division.reference.pubkey}:act-$index",
                identifier = "act-$index")
            division.copy(reference = ref,
                occurrenceKey = publicationOccurrenceKey(cached.summary.coordinate, ref.coordinate))
        }
        val partial = cached.copy(
            summary = cached.summary.copy(chapterRefs = emptyList(), chapterCount = 0, sectionStreamKnown = false),
            chapters = emptyList(), availableChapterCount = 0,
            outline = listOf(division.copy(resolution = OutlineResolution.UNAVAILABLE,
                diagnostic = "Unavailable")) + remaining,
        )
        val merged = mergeReaderSnapshots(cached, partial)
        assertEquals(5_000, merged.outline.size)
        assertEquals(OutlineResolution.UNAVAILABLE, merged.outline.first().resolution)
        assertEquals("Unavailable", merged.outline.first().diagnostic)
        assertTrue(merged.chapters.isEmpty())
        assertTrue(!merged.summary.sectionStreamKnown)
    }

    @Test
    fun rejectsSnapshotClaimingKnownOrderForUnavailableDivision() = runBlocking {
        val root = Files.createTempDirectory("nested-reader-false-total").toFile()
        try {
            val cache = OfflineBookCache(root)
            val book = nestedBook()
            cache.save(book)
            val entry = root.resolve("bookshelf/reader-cache-v1").listFiles()!!.single()
            entry.writeText(entry.readText().replace("\"resolution\":\"RESOLVED\"", "\"resolution\":\"UNAVAILABLE\""))
            assertNull(cache.load(book.summary.coordinate))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun resumePrefersRepeatedOccurrenceThenFallsBackToFirstMatchingCoordinate() {
        val original = nestedBook()
        val first = original.chapters.single()
        val repeated = original.copy(chapters = listOf(first, first.copy(occurrenceKey = "second-occurrence")),
            summary = original.summary.copy(chapterRefs = listOf(first.reference, first.reference)))
        val progress = ReadingProgress(repeated.summary.coordinate, 0, 2, 1,
            chapterCoordinate = first.reference.coordinate, readerEntryKey = "second-occurrence")
        assertEquals(1, resolveReaderChapterIndex(progress, repeated, 2, "fingerprint"))
        assertEquals(0, resolveReaderChapterIndex(progress.copy(readerEntryKey = "removed"), repeated, 2, "fingerprint"))
        // A division retains its preceding leaf position, including a repeated occurrence.
        val headingProgress = progress.copy(currentChapterIndex = 1, readerEntryKey = original.outline.first().occurrenceKey,
            publicationFingerprint = "fingerprint")
        assertEquals(1, resolveReaderChapterIndex(headingProgress, repeated, 2, "fingerprint"))
        assertEquals(0, resolveReaderChapterIndex(headingProgress, repeated, 2, "changed-edition"))
    }

    private fun nestedBook(): BookDetail {
        val original = bookDetail()
        val pubkey = original.summary.pubkey
        val divisionRef = PublicationChildReference(30040, "30040:$pubkey:act", pubkey, "act")
        val leafRef = original.chapters.single().reference.copy(coordinate = "30041:$pubkey:scene", identifier = "scene")
        val divisionKey = publicationOccurrenceKey(original.summary.coordinate, divisionRef.coordinate)
        val leafKey = publicationOccurrenceKey(divisionKey, leafRef.coordinate)
        return original.copy(
            summary = original.summary.copy(chapterRefs = listOf(leafRef), childRefs = listOf(divisionRef),
                structureFingerprint = "nested"),
            chapters = listOf(original.chapters.single().copy(reference = leafRef, occurrenceKey = leafKey)),
            outline = listOf(
                PublicationOutlineNode(divisionKey, reference = divisionRef, title = "Act I"),
                PublicationOutlineNode(leafKey, parentKey = divisionKey,
                    reference = PublicationChildReference.fromChapter(leafRef), depth = 1,
                    title = "Scene I", chapterIndex = 0),
            ),
        )
    }

    private fun bookDetail(): BookDetail {
        val pubkey = "1".repeat(64)
        val coordinate = "${BookKinds.PUBLICATION_INDEX}:$pubkey:offline"
        val reference = ChapterReference(coordinate, pubkey, "chapter-1", null, "event")
        val summary = BookSummary(
            id = "a".repeat(64), coordinate = coordinate, pubkey = pubkey, identifier = "offline",
            title = "Offline", summary = "Summary", authors = listOf("Author"), coverImageUrl = null,
            sourceUrl = null, language = "en", releaseDate = null, version = null, type = "book",
            topics = emptyList(), relay = null, createdAt = 1, chapterCount = 1, chapterRefs = listOf(reference),
        )
        return BookDetail(
            summary = summary,
            chapters = listOf(BookChapter(reference, 0, true, "Chapter", null, "source", "id", 1, "<p>cached</p>")),
            availableChapterCount = 1,
            missingChapterCount = 0,
            truncated = false,
        )
    }

    private fun bookWithSections(count: Int): BookDetail {
        val original = bookDetail()
        val reference = original.summary.chapterRefs.single()
        val references = (0 until count).map { index -> reference.copy(
            coordinate = "30041:${reference.pubkey}:chapter-$index", identifier = "chapter-$index",
        ) }
        return original.copy(
            summary = original.summary.copy(chapterCount = count, chapterRefs = references),
            chapters = references.mapIndexed { index, ref -> original.chapters.single().copy(reference = ref, position = index) },
            availableChapterCount = count,
        )
    }

    /** Recreate the pre-tracking v1 wire shape, including its absent default field. */
    private fun removeKnownStreamFlag(root: File) {
        val entry = root.resolve("bookshelf/reader-cache-v1").listFiles()!!.single()
        val encoded = Json.parseToJsonElement(entry.readText()).jsonObject
        val legacySummary = JsonObject(encoded.getValue("summary").jsonObject - "sectionStreamKnown")
        entry.writeText(JsonObject((encoded - "outline") + mapOf(
            "summary" to legacySummary, "version" to kotlinx.serialization.json.JsonPrimitive(1),
        )).toString())
    }
}

