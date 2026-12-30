package eu.decentnewsroom.bookshelf.data.mercury

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.nip19Bech32.entities.NAddress
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class MercuryBookRepositorySearchTest {
    private companion object {
        val http = OkHttpClient()
        private val keys = (1..6).associateWith { marker -> ByteArray(32) { marker.toByte() } }
        val pubkeys = keys.mapValues { (_, key) ->
            Secp256k1InstanceKotlin.compressedPubKeyFor(key).copyOfRange(1, 33).toHex()
        }
        val signingKeys = keys.mapKeys { (marker, _) -> pubkeys.getValue(marker) }

        fun ByteArray.toHex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun testPubkey(marker: Int) = pubkeys.getValue(marker)

    @Test
    fun analyzedSectionHitIsRetainedWithoutInventedLiteralExcerpt() = runBlocking {
        val pubkey = testPubkey(1)
        val coordinate = "30041:$pubkey:chapter"
        val section = signedEvent(pubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter")), "walking through gardens")
        val parent = publicationEvent(testPubkey(2), "parent", "Parent", "Writer", listOf(coordinate))
        val server = SearchApi { request ->
            if (request.path.endsWith("/sections/search")) events(section) else events(parent)
        }
        val repository = MercuryBookRepository(server.client)
        val result = repository.search(BookSearchQuery("walked", SearchScope.CHAPTER_CONTENT)).single()
        assertEquals(setOf(MatchProvenance.CHAPTER_TEXT), result.provenance)
        assertEquals(null, result.excerpt)
        assertEquals(coordinate, result.matchedChapterCoordinate)
    }

    @Test
    fun orphanSectionIsSuccessfulEmptyBookResult() = runBlocking {
        val section = signedEvent(testPubkey(1), BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter")), "needle")
        val server = SearchApi { request ->
            if (request.path.endsWith("/sections/search")) events(section) else Reply()
        }
        val repository = MercuryBookRepository(server.client)
        val outcome = repository.searchOutcome(BookSearchQuery("needle", SearchScope.CHAPTER_CONTENT))
        assertEquals(BookSearchStatus.COMPLETE, outcome.status)
        assertTrue(outcome.results.isEmpty())
    }

    @Test
    fun parentLookupFailureIsPartialOnlyWhenMetadataResultsSurvive() = runBlocking {
        val section = signedEvent(testPubkey(1), BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter")), "needle")
        val parent = publicationEvent(testPubkey(2), "parent", "Parent", "Writer", emptyList())
        val server = SearchApi { request ->
            when {
                request.path.endsWith("/sections/search") -> events(section)
                request.path.endsWith("/publications/search") -> events(parent)
                else -> Reply(code = 503)
            }
        }
        fun repository() = MercuryBookRepository(
            server.client,
            searchResilience = MercurySearchResilience(MercurySearchRetryConfig(maxAttempts = 1)),
        )
        val outcome = repository().searchOutcome(BookSearchQuery("needle"))
        assertEquals(BookSearchStatus.PARTIAL, outcome.status)
        assertEquals("Parent", outcome.results.single().book.title)

        val chapterQuery = BookSearchQuery("needle", SearchScope.CHAPTER_CONTENT)
        val chapters = repository()
        val chapterOnly = chapters.searchOutcome(chapterQuery)
        assertEquals(BookSearchStatus.UNAVAILABLE, chapterOnly.status)
        assertTrue(chapterOnly.results.isEmpty())
        assertNull(chapters.cachedSearchOutcome(chapterQuery))
    }

    @Test
    fun sectionParentsMustReferenceMatchedCoordinateAndKeepNewestSection() = runBlocking {
        val pubkey = testPubkey(1)
        val coordinate = "30041:$pubkey:chapter"
        val oldSection = signedEvent(pubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter"), listOf("title", "Old section")), "needle", createdAt = 1)
        val newSection = signedEvent(pubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter"), listOf("title", "New section")), "needle", createdAt = 2)
        val parent = publicationEvent(testPubkey(2), "parent", "Parent", "Writer", listOf(coordinate))
        val shared = publicationEvent(testPubkey(3), "shared", "Shared", "Writer", listOf(coordinate))
        val unrelated = publicationEvent(testPubkey(4), "other", "Unrelated", "Writer", listOf("30041:$pubkey:other"))
        val server = SearchApi { request ->
            if (request.path.endsWith("/sections/search")) events(oldSection, newSection)
            else events(unrelated, parent, shared)
        }
        val repository = MercuryBookRepository(server.client)
        val results = repository.search(BookSearchQuery("needle", SearchScope.CHAPTER_CONTENT))
        assertEquals(setOf("Parent", "Shared"), results.map { it.book.title }.toSet())
        assertTrue(results.all { it.matchedChapterTitle == "New section" && it.matchedChapterCoordinate == coordinate })
    }

    @Test
    fun catalogAndExactLinkLookupShareOneCacheWithoutRequestingChapters() = runBlocking {
        val key = testPubkey(1)
        val index = publicationEvent(key, "volume", "Volume", "Writer", listOf("30041:$key:chapter"))
        var online = true
        val server = SearchApi { events(index) }
        val repository = MercuryBookRepository(
            server.client,
            isInternetAvailable = { online },
        )
        val search: PublicationSearch = repository
        val query = BookSearchQuery(coordinate = "30040:$key:volume", scope = SearchScope.METADATA)
        val book = repository.search(query).single().book
        online = false
        assertEquals(book, search.cachedSearchOutcome(query)?.results?.single()?.book)
        assertEquals(book, search.searchOutcome(query).results.single().book)
        assertEquals("/api/events/filter", server.requests.single().path)
    }

    @Test
    fun offlineSearchUsesOnlyExplicitFreshCacheAccessor() = runBlocking {
        var online = true
        var now = 0L
        val server = SearchApi()
        val repository = MercuryBookRepository(server.client, nowMillis = { now }, isInternetAvailable = { online })
        val query = BookSearchQuery("needle", SearchScope.CHAPTER_CONTENT)
        assertEquals(BookSearchStatus.COMPLETE, repository.searchOutcome(query).status)
        val requestCount = server.requests.size
        online = false
        assertEquals(BookSearchStatus.COMPLETE, repository.cachedSearchOutcome(query)?.status)
        now = 31_000L
        assertEquals(null, repository.cachedSearchOutcome(query))
        assertEquals(BookSearchStatus.UNAVAILABLE, repository.searchOutcome(query).status)
        assertEquals(requestCount, server.requests.size)
    }

    @Test
    fun apiEndpointDoesNotImplyWebSocketRelay() {
        assertEquals(null, MercuryApiClient(OkHttpClient(), "https://decentnewsroom.com/books").getRelayHint())
    }

    @Test
    fun typedFreeTextUsesMetadataAndSectionSearchWithoutFetchingChapters() = runBlocking {
        val metadataBook = publicationEvent(
            pubkey = testPubkey(1),
            identifier = "metadata-book",
            title = "Metadata Book",
            author = "Author Name",
            chapterCoordinates = listOf("${BookKinds.PUBLICATION_CONTENT}:${testPubkey(1)}:chapter-one"),
        )
        val sectionPubkey = testPubkey(2)
        val coordinate = "30041:$sectionPubkey:chapter-one"
        val sectionBook = publicationEvent(
            pubkey = testPubkey(3),
            identifier = "section-book",
            title = "Section Book",
            author = "Other Author",
            chapterCoordinates = listOf(coordinate),
        )
        val sectionEvent = signedEvent(
            pubkey = sectionPubkey,
            kind = BookKinds.PUBLICATION_CONTENT,
            tags = listOf(listOf("d", "chapter-one"), listOf("title", "Hidden Chapter")),
            content = "Prefix hidden needle suffix.",
        )
        val server = SearchApi { request ->
            when (request.path) {
                "/api/publications/search" -> events(metadataBook)
                "/api/publications/sections/search" -> events(sectionEvent)
                "/api/events/filter" -> events(sectionBook)
                else -> Reply()
            }
        }
        val chapters = RecordingChapterSource()
        val repository = MercuryBookRepository(server.client, chapterEventSource = chapters)
        val results = repository.search(BookSearchQuery("hidden needle"))
        assertEquals(results, repository.search(BookSearchQuery.from("  hidden needle  ")))
        val requests = server.requests.toList()
        assertEquals(listOf("Metadata Book", "Section Book"), results.map { it.book.title })
        assertEquals(5, requests.size)
        assertEquals(2, requests.count { it.path == "/api/publications/search" })
        assertEquals(2, requests.count { it.path == "/api/publications/sections/search" })
        assertTrue(requests.single { it.path == "/api/events/filter" }.body.contains("\"#a\":[\"$coordinate\"]"))
        assertTrue(requests.any { it.path == "/api/publications/sections/search" && it.body.contains("\"q\":\"hidden needle\"") })
        assertTrue(requests.any { it.path == "/api/publications/search" && it.body.contains("\"q\":\"hidden needle\"") })
        assertFalse(requests.any { it.path == "/api/publications/search" && it.body.contains("\"title\"") })
        assertEquals("Prefix hidden needle suffix.", results.last().excerpt)
        assertTrue(results.last().provenance.contains(MatchProvenance.CHAPTER_BODY))
        assertFalse(chapters.called)
    }

    @Test
    fun metadataFieldsOnlyQueryTheirOwnPublicationField() = runBlocking {
        val fields = listOf("d:book-slug" to "\"d\":\"book-slug\"", "author: Austen" to "\"author\":\"Austen\"")
        for ((query, field) in fields) {
            val server = SearchApi()
            MercuryBookRepository(server.client).search(query)
            val request = server.requests.single()
            assertEquals("/api/publications/search", request.path)
            assertTrue(request.body, request.body.contains(field))
            assertFalse(request.body.contains("identifier"))
        }
    }

    @Test
    fun wrongKindsFromSearchEndpointsAreRejectedAtDecodeBoundary() = runBlocking {
        val pubkey = testPubkey(4)
        val wrongIndex = signedEvent(pubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter")))
        val wrongSection = signedEvent(pubkey, BookKinds.PUBLICATION_INDEX, listOf(listOf("d", "book"), listOf("title", "Book"), listOf("a", "${BookKinds.PUBLICATION_CONTENT}:$pubkey:chapter")))
        val server = SearchApi { request ->
            if (request.path == "/api/publications/search") events(wrongIndex) else events(wrongSection)
        }
        val repository = MercuryBookRepository(server.client)
        assertTrue(repository.search(BookSearchQuery("hidden needle")).isEmpty())
    }

    @Test
    fun exactChapterCoordinatePreservesColonInIdentifier() = runBlocking {
        val pubkey = testPubkey(5)
        val identifier = "chapter:part:one"
        val coordinate = "${BookKinds.PUBLICATION_CONTENT}:$pubkey:$identifier"
        val chapter = signedEvent(pubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", identifier), listOf("title", "Exact Chapter")), "Exact body")
        val book = publicationEvent(
            pubkey = testPubkey(6),
            identifier = "book",
            title = "Exact Book",
            author = "Author",
            chapterCoordinates = listOf(coordinate),
        )
        val server = SearchApi { request ->
            if (request.path == "/api/events/filter" && request.body.contains("#d") && request.body.contains("chapter:part:one")) {
                events(chapter)
            } else if (request.path == "/api/events/filter") {
                events(book)
            } else {
                Reply()
            }
        }
        val repository = MercuryBookRepository(server.client)
        val results = repository.search(BookSearchQuery(coordinate = coordinate))
        assertTrue(server.requests.any { it.body.contains("\"#d\":[\"$identifier\"]") })
        assertEquals("Exact Chapter", results.single().matchedChapterTitle)
    }

    @Test
    fun publicationIndexWithoutChaptersIsReturnedAsALibraryCard() = runBlocking {
        val libraryCard = publicationEvent(
            pubkey = testPubkey(1),
            identifier = "copyrighted-book",
            title = "Copyrighted Book",
            author = "Publisher",
            chapterCoordinates = emptyList(),
        )
        val server = SearchApi { request ->
            if (request.path == "/api/publications/search") events(libraryCard) else Reply()
        }

        val repository = MercuryBookRepository(server.client)

        val result = repository.search(BookSearchQuery("Copyrighted Book")).single().book

        assertEquals("Copyrighted Book", result.title)
        assertEquals(0, result.chapterCount)
        assertTrue(result.chapterRefs.isEmpty())
    }

    @Test
    fun exactPublicationEventIdReturnsOnlyTheRequestedIndex() = runBlocking {
        val book = publicationEvent(testPubkey(1), "exact-book", "Exact Book", "Author", listOf(BookKinds.PUBLICATION_CONTENT.toString() + ":" + testPubkey(1) + ":chapter"))
        val id = book.id
        val server = SearchApi { Reply(Json.encodeToString(book)) }
        val repository = MercuryBookRepository(server.client)
        val results = repository.search(BookSearchQuery(eventId = id))
        assertEquals("Exact Book", results.single().book.title)
        assertEquals("/api/events/$id", server.requests.single().path)
    }

    @Test
    fun exactChapterEventIdResolvesBackToItsPublication() = runBlocking {
        val pubkey = testPubkey(2)
        val chapter = signedEvent(pubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter"), listOf("title", "Exact Chapter")), "Exact body")
        val chapterId = chapter.id
        val coordinate = BookKinds.PUBLICATION_CONTENT.toString() + ":" + pubkey + ":chapter"
        val book = publicationEvent(testPubkey(3), "book", "Resolved Book", "Author", listOf(coordinate))
        val server = SearchApi { request ->
            when {
                request.path == "/api/events/" + chapterId -> Reply(Json.encodeToString(chapter))
                request.path == "/api/events/filter" -> events(book)
                else -> Reply()
            }
        }
        val repository = MercuryBookRepository(server.client)
        val results = repository.search(BookSearchQuery(eventId = chapterId))
        assertEquals("Resolved Book", results.single().book.title)
        assertEquals(coordinate, results.single().matchedChapterCoordinate)
        assertEquals("Exact Chapter", results.single().matchedChapterTitle)
    }

    @Test
    fun metadataKeywordSearchChecksAllTermsAndKeepsPrimaryResultsFirst() = runBlocking {
        val primary = publicationEvent(testPubkey(1), "primary", "Austen Pride", "Writer", emptyList())
        val separated = publicationEvent(testPubkey(2), "separated", "Pride and Prejudice", "Jane Austen", emptyList())
        val unrelated = publicationEvent(testPubkey(3), "unrelated", "Persuasion", "Jane Austen", emptyList())
        val reordered = publicationEvent(testPubkey(4), "reordered", "Pride in the Works of AUSTEN", "Writer", emptyList())
        val server = SearchApi { request ->
            when {
                request.path != "/api/publications/search" -> Reply()
                request.body.contains("\"q\":\"Austen Pride\"") -> events(primary)
                request.body.contains("\"q\":\"Austen\"") -> events(unrelated, separated, primary, reordered)
                else -> Reply()
            }
        }

        val repository = MercuryBookRepository(server.client)
        val results = repository.search(BookSearchQuery("Austen Pride", SearchScope.METADATA, language = "en"))
        assertEquals(listOf("primary", "separated", "reordered"), results.map { it.book.identifier })
        assertTrue(MatchProvenance.TITLE in results.last().provenance)
        assertEquals(2, server.requests.size)
        assertTrue(server.requests.all { it.body.contains("\"language\":\"en\"") })
    }

    @Test
    fun sectionKeywordSearchFindsReorderedTermsAndSkipsQuotedPhrases() = runBlocking {
        val chapterPubkey = testPubkey(4)
        val chapterCoordinate = BookKinds.PUBLICATION_CONTENT.toString() + ":" + chapterPubkey + ":chapter"
        val chapter = signedEvent(chapterPubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter"), listOf("title", "Chapter")), "hidden words between needle")
        val book = publicationEvent(testPubkey(5), "book", "Book", "Author", listOf(chapterCoordinate))
        val server = SearchApi { request ->
            when {
                request.path == "/api/publications/sections/search" && request.body.contains("\"q\":\"needle\"") -> events(chapter)
                request.path == "/api/events/filter" -> events(book)
                else -> Reply()
            }
        }
        val repository = MercuryBookRepository(server.client)
        val separated = repository.search(BookSearchQuery("needle hidden", SearchScope.CHAPTER_CONTENT))
        val phrase = repository.search(BookSearchQuery("\"hidden needle\"", SearchScope.CHAPTER_CONTENT))
        assertEquals("hidden words between needle", separated.single().excerpt)
        assertTrue(phrase.isEmpty())
        assertEquals(3, server.requests.count { it.path == "/api/publications/sections/search" })
    }

    @Test
    fun reciprocalRankFusionDedupesOverlapAndRewardsBothChannels() = runBlocking {
        val overlapPubkey = testPubkey(1)
        val overlapCoordinate = BookKinds.PUBLICATION_CONTENT.toString() + ":" + overlapPubkey + ":overlap-chapter"
        val overlap = publicationEvent(overlapPubkey, "overlap", "Needle Overlap", "Author", listOf(overlapCoordinate))
        val metadataPubkey = testPubkey(2)
        val metadataCoordinate = BookKinds.PUBLICATION_CONTENT.toString() + ":" + metadataPubkey + ":metadata-chapter"
        val metadataOnly = publicationEvent(metadataPubkey, "metadata", "Needle Metadata", "Author", listOf(metadataCoordinate))
        val sectionPubkey = testPubkey(3)
        val sectionCoordinate = BookKinds.PUBLICATION_CONTENT.toString() + ":" + sectionPubkey + ":section-chapter"
        val sectionOnly = publicationEvent(sectionPubkey, "section", "Section Only", "Author", listOf(sectionCoordinate))
        val section = signedEvent(sectionPubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "section-chapter"), listOf("title", "Section")), "needle appears, then overlap appears")
        val overlapSection = signedEvent(overlapPubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "overlap-chapter"), listOf("title", "Overlap")), "needle appears, then overlap appears")
        val server = SearchApi { request ->
            when (request.path) {
                "/api/publications/search" -> events(overlap, metadataOnly)
                "/api/publications/sections/search" -> events(overlapSection, section)
                "/api/events/filter" -> events(overlap, sectionOnly)
                else -> Reply()
            }
        }
        val repository = MercuryBookRepository(server.client)
        val results = repository.search(BookSearchQuery("needle overlap"))
        assertEquals(3, results.size)
        assertEquals(overlapPubkey, results.first().book.pubkey)
        assertEquals(0, results.first().rank)
        assertEquals(1, results.count { it.book.coordinate == results.first().book.coordinate })
        assertTrue(results.first().provenance.contains(MatchProvenance.TITLE))
        assertTrue(results.first().provenance.contains(MatchProvenance.CHAPTER_BODY))
    }

    @Test
    fun overlongSearchIsRejectedBeforeNetworkAccess() = runBlocking {
        val server = SearchApi()
        val repository = MercuryBookRepository(server.client)
        assertTrue(runCatching { repository.search("x".repeat(161)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun publicationReferenceLookupUsesExactDTagAndDoesNotFetchChapters() = runBlocking {
        val pubkey = testPubkey(6)
        val wantedIdentifier = "pg1-wanted"
        val references = listOf("30041:$pubkey:chapter-one")
        val oldBook = publicationEvent(pubkey, wantedIdentifier, "Old title", "Author", references)
        val newBook = publicationEvent(pubkey, wantedIdentifier, "New title", "Author", references, createdAt = 2)
        val unrelated = publicationEvent(pubkey, "unrelated", "Unrelated", "Author", listOf("30041:$pubkey:other"))
        val server = SearchApi { request ->
            if (request.path == "/api/events/filter") events(unrelated, oldBook, newBook) else Reply()
        }
        val chapters = RecordingChapterSource()
        val repository = MercuryBookRepository(server.client, chapterEventSource = chapters)
        val coordinate = "${BookKinds.PUBLICATION_INDEX}:$pubkey:$wantedIdentifier"
        val results = repository.getBooksForReferences(listOf(BookReference("a", coordinate, null, null, pubkey)))

        assertEquals(listOf("New title"), results.map { it.title })
        assertFalse(chapters.called)
        val body = server.requests.single { it.path == "/api/events/filter" }.body
        assertTrue(body.contains("\"authors\":[\"$pubkey\"]"))
        assertTrue(body.contains("\"#d\":[\"$wantedIdentifier\"]"))
        assertTrue(body.contains("\"kinds\":[${BookKinds.PUBLICATION_INDEX}]"))
    }

    @Test
    fun myBooksLookupMergesReferencedPublicationFromKnownRelays() = runBlocking {
        val pubkey = testPubkey(6)
        val identifier = "non-gutenberg-book"
        val coordinate = "${BookKinds.PUBLICATION_INDEX}:$pubkey:$identifier"
        val relayEvent = NostrEvent(
            id = "relay-event",
            pubkey = pubkey,
            createdAt = 2,
            kind = BookKinds.PUBLICATION_INDEX,
            tags = listOf(
                listOf("d", identifier),
                listOf("title", "Relay book"),
                listOf("author", "Independent publisher"),
                listOf("a", "${BookKinds.PUBLICATION_CONTENT}:$pubkey:chapter-one"),
            ),
        )
        var requestedCoordinates = emptyList<String>()
        val server = SearchApi()

        val repository = MercuryBookRepository(
            apiClient = server.client,
            publicationIndexRelaySource = PublicationIndexRelaySource { coordinates ->
                requestedCoordinates = coordinates
                listOf(relayEvent)
            },
        )

        val results = repository.getMyBooksForReferences(
            listOf(BookReference("a", coordinate, null, null, pubkey)),
        )

        assertEquals(listOf("Relay book"), results.map { it.title })
        assertEquals(listOf(coordinate), requestedCoordinates)
        assertTrue(server.requests.any { it.path == "/api/events/filter" })
    }

    @Test
    fun naddrSearchQueriesRelaySourceForDecodedCoordinate() = runBlocking {
        val naddr = "naddr1qqthqeejxumnsvpdw3ex2ctnw4ex2ttfwdkxzmnyqywhwumn8ghj7mt9wf3h2une94ex2mrp0yhxjmthv9kxgtn9w5pzq0s66re6t57pyfzakaug23ky8t0rm97xuprvt98kq97ddn2pv35sqvzqqqr4tqpmnmyc"
        val query = BookSearchQuery.from(naddr)
        val coordinate = requireNotNull(query.coordinate)
        val parts = coordinate.split(":", limit = 3)
        val relayEvent = NostrEvent(
            id = "naddr-relay-event",
            pubkey = parts[1],
            createdAt = 2,
            kind = BookKinds.PUBLICATION_INDEX,
            tags = listOf(
                listOf("d", parts[2]),
                listOf("title", "Relay naddr book"),
                listOf("author", "Independent publisher"),
                listOf("a", "${BookKinds.PUBLICATION_CONTENT}:${parts[1]}:chapter-one"),
            ),
        )
        var requestedCoordinate: String? = null
        var requestedHints: List<String>? = null
        val server = SearchApi()

        val repository = MercuryBookRepository(
            apiClient = server.client,
            naddrPublicationIndexRelaySource = NaddrPublicationIndexRelaySource { target, hints ->
                requestedCoordinate = target
                requestedHints = hints
                listOf(relayEvent)
            },
        )

        val results = repository.search(query)

        assertEquals(listOf("Relay naddr book"), results.map { it.book.title })
        assertEquals(coordinate, requestedCoordinate)
        assertEquals(query.naddrRelayHints, requestedHints)
    }

    @Test
    fun naddrIdentityRemainsExactAcrossHttpRelayMappingAndCache() = runBlocking {
        val pubkey = testPubkey(1)
        val identifier = "  édition:été/第三  "
        val coordinate = "${BookKinds.PUBLICATION_INDEX}:$pubkey:$identifier"
        val query = BookSearchQuery.from(NAddress.create(BookKinds.PUBLICATION_INDEX, pubkey, identifier, emptyList()))
        val httpEvent = publicationEvent(pubkey, identifier, "HTTP exact book", "Writer", emptyList())
        val otherBook = publicationEvent(pubkey, identifier.trim(), "Different book", "Writer", emptyList(), createdAt = 9)
        val relayEvent = publicationEvent(pubkey, identifier, "Relay exact book", "Writer", emptyList(), createdAt = 2)
        var requestedCoordinate: String? = null
        val server = SearchApi { events(httpEvent, otherBook) }

        // Verify the signed HTTP result independently of the relay result.
        val httpRepository = MercuryBookRepository(server.client)
        assertEquals(coordinate, httpRepository.search(query).single().book.coordinate)
        assertEquals(identifier, httpRepository.search(query).single().book.identifier)

        val repository = MercuryBookRepository(
            apiClient = server.client,
            naddrPublicationIndexRelaySource = NaddrPublicationIndexRelaySource { target, _ ->
                requestedCoordinate = target
                listOf(relayEvent)
            },
        )
        val result = repository.search(query).single().book
        assertEquals(coordinate, requestedCoordinate)
        assertEquals(coordinate, result.coordinate)
        assertEquals(identifier, result.identifier)
        assertEquals("Relay exact book", result.title)
        assertTrue(server.requests.all { it.body.contains("\"#d\":[\"$identifier\"]") })
        assertEquals(result, repository.cachedSearchOutcome(query)?.results?.single()?.book)
        assertNull(repository.cachedSearchOutcome(query.copy(coordinate = coordinate.trim())))
    }

    @Test
    fun publicationLabelsAreGroupedByNamespace() {
        val licenseNamespace = listOf("L", "license")
        val license = listOf("l", "MIT", "license")
        val languageNamespace = listOf("L", "ISO-639-1")
        val english = listOf("l", "en", "ISO-639-1")
        val spanish = listOf("l", "es", "ISO-639-1")
        val tagsByBook = mapOf(
            "mixed" to listOf(
                licenseNamespace, license, listOf("l", "CC0-1.0", "license"),
                languageNamespace, listOf("l", "", "ISO-639-1"), english, spanish, english,
                listOf("L", "example.genre"), listOf("l", "fiction", "example.genre"),
                listOf("l", "missing mark"),
            ),
            "undeclared" to listOf(licenseNamespace, license, english),
            "marked" to listOf(license, spanish),
            "unmarked" to listOf(listOf("l", "en")),
            "license" to listOf(licenseNamespace, license, languageNamespace),
        )
        val mapper = PublicationMapper(relayHint = null)
        val results = tagsByBook.mapValues { (id, tags) ->
            val event = NostrEvent(
                id = id, pubkey = testPubkey(1), kind = BookKinds.PUBLICATION_INDEX,
                tags = listOf(listOf("d", id), listOf("title", "Example book")) + tags,
            )
            requireNotNull(mapper.mapIndexEvent(event))
        }

        assertEquals(
            mapOf(
                "mixed" to listOf("en", "es"),
                "undeclared" to emptyList(),
                "marked" to listOf("es"),
                "unmarked" to emptyList(),
                "license" to emptyList(),
            ),
            results.mapValues { (_, book) -> book.languages },
        )
        assertEquals(
            mapOf(
                "license" to listOf("MIT", "CC0-1.0"),
                "ISO-639-1" to listOf("en", "es"),
                "example.genre" to listOf("fiction"),
            ),
            results.getValue("mixed").labelsByNamespace,
        )
        assertEquals(mapOf("ugc" to listOf("en")), results.getValue("unmarked").labelsByNamespace)
    }

    private fun gutenbergEdition(marker: Int, identifier: String, number: Int = 97): NostrEvent {
        val pubkey = testPubkey(marker)
        return publicationEvent(
            pubkey, identifier, "Flatland", "Edwin Abbott",
            chapterCoordinates = listOf("${BookKinds.PUBLICATION_CONTENT}:$pubkey:chapter-1"),
            extraTags = listOf(listOf("s", "https://www.gutenberg.org/ebooks/$number")),
        )
    }

    @Test
    fun gutenbergEpub3UsesDelimitedSlugAndChecksSource() = runBlocking {
        val flatland = gutenbergEdition(4, "pg97-flatland")
        val conflict = gutenbergEdition(5, "pg97-other", number = 9792)
        val server = SearchApi { request ->
            if (request.body.contains("\"d\":\"pg97-\"")) events(conflict, flatland) else Reply()
        }
        val repository = MercuryBookRepository(server.client)
        val books = repository.findGutenbergPublications("https://www.gutenberg.org/ebooks/97.epub3.images")
        assertEquals("https://www.gutenberg.org/ebooks/97", books.single().sourceUrl)
    }

    @Test
    fun gutenbergLookupCombinesPublishersAndDeduplicatesCoordinates() = runBlocking {
        val source = "https://www.gutenberg.org/ebooks/97"
        val first = gutenbergEdition(4, "pg97-flatland")
        val second = gutenbergEdition(5, "flatland")
        val server = SearchApi { request ->
            when {
                request.body.contains("\"identifier\":\"$source\"") -> events(first, second)
                request.body.contains("\"d\":\"pg97-\"") -> events(first)
                else -> Reply()
            }
        }
        val repository = MercuryBookRepository(server.client)
        val books = repository.findGutenbergPublications("$source.epub3.images")
        assertEquals(listOf(testPubkey(4), testPubkey(5)), books.map { it.pubkey })
    }

    @Test
    fun gutenbergCoverUsesSourceMetadataOrFallsBackToPublicationIdentifier() {
        val mapper = PublicationMapper(relayHint = null)
        val bySource = gutenbergEdition(4, "flatland", number = 97)
        val bySlug = publicationEvent(testPubkey(5), "pg65238-an-example-book", "An Example Book", "Writer", emptyList())
        for ((book, number) in listOf(bySource to 97, bySlug to 65238)) {
            assertEquals(
                "https://www.gutenberg.org/cache/epub/$number/pg$number.cover.medium.jpg",
                mapper.mapIndexEvent(book)?.coverImageUrl,
            )
        }
    }

    @Test
    fun independentPublicationUsesItsImageTagAndChapterRelayHint() {
        val pubkey = testPubkey(4)
        val coverUrl = "https://raw.githubusercontent.com/21-lessons/book/main/cover.jpg"
        val hintedRelay = "wss://thecitadel.nostr1.com"
        val book = publicationEvent(
            pubkey = pubkey,
            identifier = "21-lessons-by-der-gigi-v-1",
            title = "21 Lessons",
            author = "Der Gigi",
            chapterCoordinates = emptyList(),
            extraTags = listOf(
                listOf("image", coverUrl),
                listOf(
                    "a",
                    "${BookKinds.PUBLICATION_CONTENT}:$pubkey:21-lessons-title-page-1-by-der-gigi-v-1",
                    hintedRelay,
                ),
            ),
        )
        val result = requireNotNull(PublicationMapper(relayHint = null).mapIndexEvent(book))
        assertEquals(coverUrl, result.coverImageUrl)
        assertEquals(hintedRelay, result.chapterRefs.single().relay)
    }

    @Test
    fun searchReturnsPartialMetadataResultsWhenSectionSearchGets503() = runBlocking {
        val book = publicationEvent(
            pubkey = testPubkey(1),
            identifier = "partial-book",
            title = "Partial Book",
            author = "Writer",
            chapterCoordinates = listOf("${BookKinds.PUBLICATION_CONTENT}:${testPubkey(1)}:chapter-one"),
        )
        val server = SearchApi { request ->
            when (request.path) {
                "/api/publications/search" -> events(book)
                "/api/publications/sections/search" ->
                    Reply(code = 503, retryAfter = 3)
                else -> Reply()
            }
        }

        val repository = MercuryBookRepository(
            apiClient = server.client,
            searchResilience = MercurySearchResilience(
                MercurySearchRetryConfig(maxAttempts = 1, cooldownThreshold = 10),
            ),
        )
        val outcome = repository.searchOutcome(BookSearchQuery.from("partial book"))
        assertEquals(BookSearchStatus.PARTIAL, outcome.status)
        assertEquals(listOf("Partial Book"), outcome.results.map { it.book.title })
        assertEquals(3_000L, outcome.retryAfterMillis)
    }

    @Test
    fun chapterModeWithMetadataPrefixCallsOnlyTheSectionSearch() = runBlocking {
        val server = SearchApi()
        val repository = MercuryBookRepository(server.client)
        repository.searchOutcome(BookSearchQuery.from("title: hidden needle", SearchScope.CHAPTER_CONTENT))
        assertEquals(2, server.requests.size)
        assertTrue(server.requests.all { it.path == "/api/publications/sections/search" })
        assertTrue(server.requests.any { it.body.contains("title: hidden needle") })
    }

    @Test
    fun contentOnlyModeUsesSeparateCacheAndSkipsMetadataMatching() = runBlocking {
        val chapterPubkey = testPubkey(1)
        val chapterCoordinate = "${BookKinds.PUBLICATION_CONTENT}:$chapterPubkey:chapter"
        val metadataBook = publicationEvent(testPubkey(2), "metadata", "Metadata Book", "Writer", emptyList())
        val contentBook = publicationEvent(testPubkey(3), "content", "Content Book", "Writer", listOf(chapterCoordinate))
        val chapter = signedEvent(chapterPubkey, BookKinds.PUBLICATION_CONTENT, listOf(listOf("d", "chapter")), "hidden needle")
        val server = SearchApi { request ->
            when (request.path) {
                "/api/publications/search" -> events(metadataBook)
                "/api/publications/sections/search" -> events(chapter)
                "/api/events/filter" -> events(contentBook)
                else -> Reply()
            }
        }

        val repository = MercuryBookRepository(server.client)
        val metadataQuery = BookSearchQuery.from("hidden needle", SearchScope.METADATA)
        val contentQuery = BookSearchQuery.from("hidden needle", SearchScope.CHAPTER_CONTENT)

        val metadata = repository.searchOutcome(metadataQuery)
        assertEquals(BookSearchStatus.COMPLETE, metadata.status)
        assertEquals(listOf("Metadata Book"), metadata.results.map { it.book.title })
        assertEquals(List(2) { "/api/publications/search" }, server.requests.map { it.path })
        assertEquals(null, repository.cachedSearchOutcome(contentQuery))

        val contents = repository.searchOutcome(contentQuery)
        assertEquals(BookSearchStatus.COMPLETE, contents.status)
        assertEquals(setOf("Content Book"), contents.results.map { it.book.title }.toSet())
        assertEquals(chapterCoordinate, contents.results.single { it.book.title == "Content Book" }.matchedChapterCoordinate)
        assertEquals(2, server.requests.count { it.path == "/api/publications/search" })
        assertEquals(2, server.requests.count { it.path == "/api/publications/sections/search" })
        assertEquals(1, server.requests.count { it.path == "/api/events/filter" })

        val requestCount = server.requests.size
        assertEquals(metadata, repository.searchOutcome(metadataQuery))
        assertEquals(contents, repository.searchOutcome(contentQuery))
        assertEquals(requestCount, server.requests.size)
    }

    private class RecordingChapterSource : ChapterEventSource {
        var called = false
        override suspend fun fetchChapters(references: List<ChapterReference>): List<NostrEvent> {
            called = true
            return emptyList()
        }
    }

    private data class SearchRequest(val path: String, val body: String)
    private data class Reply(val body: String = "[]", val code: Int = 200, val retryAfter: Int? = null)

    private fun events(vararg events: NostrEvent) = Reply(Json.encodeToString(events.toList()))

    private class SearchApi(respond: (SearchRequest) -> Reply = { Reply() }) {
        val requests = Collections.synchronizedList(mutableListOf<SearchRequest>())
        val client = MercuryApiClient(
            http.newBuilder().addInterceptor { chain ->
                val request = chain.request()
                val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                val recorded = SearchRequest(request.url.encodedPath, body)
                requests += recorded
                val reply = respond(recorded)
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(reply.code).message("test")
                    .apply { reply.retryAfter?.let { header("Retry-After", it.toString()) } }
                    .body(reply.body.toResponseBody("application/json".toMediaType())).build()
            }.build(),
            "https://books.example",
        )
    }

    private fun publicationEvent(
        pubkey: String,
        identifier: String,
        title: String,
        author: String,
        chapterCoordinates: List<String>,
        extraTags: List<List<String>> = emptyList(),
        createdAt: Long = 1,
    ): NostrEvent {
        val tags =
            listOf(
                listOf("d", identifier),
                listOf("title", title),
                listOf("author", author),
            ) + extraTags + chapterCoordinates.map { listOf("a", it) }

        return signedEvent(
            pubkey = pubkey,
            kind = BookKinds.PUBLICATION_INDEX,
            tags = tags,
            createdAt = createdAt,
        )
    }

    private fun signedEvent(
        pubkey: String,
        kind: Int,
        tags: List<List<String>>,
        content: String = "",
        createdAt: Long = 1,
    ): NostrEvent {
        val quartzTags = tags.map { it.toTypedArray() }.toTypedArray()
        val id = EventHasher.hashId(pubkey, createdAt, kind, quartzTags, content)
        val privateKey = requireNotNull(signingKeys[pubkey])
        val bytes = id.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val signature = Secp256k1InstanceKotlin.signSchnorr(bytes, privateKey, ByteArray(32)).toHex()
        return NostrEvent(id, pubkey, createdAt, kind, tags, content, signature)
    }
}
