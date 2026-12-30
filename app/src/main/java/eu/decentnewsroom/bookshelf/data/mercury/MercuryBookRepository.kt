package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromIdentifier
import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromUrl
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.PublicationChildReference
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.util.Locale

internal const val BOOK_CHAPTER_BATCH_SIZE = 50

class MercuryBookRepository(
    private val apiClient: MercuryApiClient,
    private val chapterEventSource: ChapterEventSource? = null,
    private val publicationIndexRelaySource: PublicationIndexRelaySource? = null,
    private val naddrPublicationIndexRelaySource: NaddrPublicationIndexRelaySource? = null,
    private val searchResilience: MercurySearchResilience = MercurySearchResilience(),
    nowMillis: () -> Long = System::currentTimeMillis,
    searchCacheTtlMillis: Long = SEARCH_CACHE_TTL_MILLIS,
    private val isInternetAvailable: () -> Boolean = { true },
) {
    private val searchCache = BookSearchCache(nowMillis, searchCacheTtlMillis, MAX_SEARCH_CACHE_ENTRIES)
    suspend fun search(query: String): List<BookSummary> =
        search(BookSearchQuery.from(query)).map(BookSearchResult::book)

    suspend fun search(query: BookSearchQuery): List<BookSearchResult> {
        val outcome = searchOutcome(query)
        if (outcome.status == BookSearchStatus.UNAVAILABLE) {
            throw MercuryApiException(
                message = "Mercury search is temporarily unavailable.",
                retryAfterMillis = outcome.retryAfterMillis,
            )
        }
        return outcome.results
    }

    internal suspend fun findGutenbergPublications(link: String): List<BookSummary> {
        val id = gutenbergIdFromUrl(link) ?: return emptyList()
        // Keep the separator: a bare pg97 prefix also matches pg979 and pg9792.
        val searches = listOf(
            MercuryPublicationSearch(d = "pg$id-"),
            MercuryPublicationSearch(identifier = "https://www.gutenberg.org/ebooks/$id"),
        )
        val events = supervisorScope {
            searches.map { request ->
                async { runSearchBranch { apiClient.searchPublications(request, limit = 100) } }
            }.flatMap { pending ->
                when (val result = pending.await()) {
                    is SearchBranch.Failure -> emptyList()
                    is SearchBranch.Success -> result.value
                }
            }
        }
        return events.sortedByDescending { it.createdAt }
            .mapNotNull(::mapIndexEvent)
            .distinctBy { it.coordinate }
            .filter { book ->
                val sourceId = book.sourceUrl?.let(::gutenbergIdFromUrl)
                book.canOpen && (sourceId ?: gutenbergIdFromIdentifier(book.identifier)) == id
            }
    }

    suspend fun cachedSearchOutcome(query: BookSearchQuery): BookSearchOutcome? =
        searchCache.get(query.normalizedForCache())

    suspend fun searchOutcome(query: BookSearchQuery): BookSearchOutcome {
        require(query.validationMessage() == null) { query.validationMessage().orEmpty() }
        val normalizedQuery = query.normalizedForCache()
        searchCache.get(normalizedQuery)?.let { return it }
        val outcome = performSearch(normalizedQuery)
        if (outcome.status == BookSearchStatus.COMPLETE) searchCache.put(normalizedQuery, outcome)
        return outcome
    }

    private suspend fun performSearch(query: BookSearchQuery): BookSearchOutcome = supervisorScope {
        val plan = SearchPlan.from(query)
        if (plan.isEmpty) return@supervisorScope BookSearchOutcome(emptyList(), BookSearchStatus.COMPLETE)

        val publicationSearch = plan.publicationSearch
        val publicationResult = publicationSearch?.let { search ->
            async { runSearchBranch { apiClient.searchPublications(search.request, PUBLICATION_SEARCH_LIMIT) } }
        }
        val keywordPublicationResult = publicationSearch?.keywordRequest(plan.keywords)?.let { request ->
            async { runSearchBranch { apiClient.searchPublications(request, PUBLICATION_SEARCH_LIMIT) } }
        }
        val exactResult = plan.exactEventId?.let { id ->
            async { runSearchBranch { apiClient.getEvent(id)?.let(::listOf).orEmpty() } }
        }
        val coordinateResult = plan.publicationCoordinate?.let { coordinate ->
            async {
                runSearchBranch {
                    apiClient.getPublicationsByCoordinates(
                        listOf(PublicationCoordinate(coordinate.pubkey, coordinate.identifier)),
                    )
                }
            }
        }
        val naddrRelayResult = plan.naddrRelayHints?.let { relayHints ->
            plan.publicationCoordinate?.let { coordinate ->
                naddrPublicationIndexRelaySource?.let { source ->
                    async { runNaddrRelayBranch { source.fetchPublicationIndex(coordinate.coordinate, relayHints) } }
                }
            }
        }
        val sectionResult = plan.sectionQuery?.let { q ->
            async { runSearchBranch { apiClient.searchPublicationSections(q, SECTION_SEARCH_LIMIT) } }
        }
        val keywordSectionResult = plan.keywords.firstOrNull()
            ?.takeIf { plan.sectionQuery != null && canSearchSections(it) }
            ?.let { keyword ->
                async { runSearchBranch { apiClient.searchPublicationSections(keyword, SECTION_SEARCH_LIMIT) } }
            }
        val chapterResult = plan.chapterCoordinate?.let { coordinate ->
            async { runSearchBranch { apiClient.getChaptersByCoordinates(listOf(coordinate.coordinate)) } }
        }

        val attempt = SearchAttempt()
        fun events(branch: SearchBranch<List<NostrEvent>>?): List<NostrEvent> {
            if (branch == null) return emptyList()
            attempt.record(branch)
            return when (branch) {
                is SearchBranch.Success -> branch.value
                is SearchBranch.Failure -> emptyList()
            }
        }

        val exactBranch = exactResult?.await()
        val exactEvents = when (exactBranch) {
            is SearchBranch.Success -> exactBranch.value.also { values ->
                if (values.none { publicationContentCoordinate(it) != null }) attempt.record(exactBranch)
            }
            else -> events(exactBranch)
        }
        val coordinateEvents = events(coordinateResult?.await())
        val naddrRelayEvents = events(naddrRelayResult?.await())
        val primaryPublicationEvents = events(publicationResult?.await())
        val keywordPublicationEvents = events(keywordPublicationResult?.await()).filter { event ->
            mapIndexEvent(event)?.let { matchesMetadataKeywords(it, query.scope, plan.keywords) } == true
        }
        val publicationEvents = (primaryPublicationEvents + keywordPublicationEvents).distinctBy(NostrEvent::id)
        // Defer successful section branches until we know whether they need parent resolution.
        fun sectionCandidates(branch: SearchBranch<List<NostrEvent>>?): List<NostrEvent> =
            if (branch is SearchBranch.Success) branch.value else events(branch)

        val sectionBranch = sectionResult?.await()
        val keywordSectionBranch = keywordSectionResult?.await()
        val primarySectionEvents = sectionCandidates(sectionBranch)
        val keywordSectionEvents = sectionCandidates(keywordSectionBranch).filter { event ->
            val title = firstTagValue(event.tags, "title") ?: firstTagValue(event.tags, "T").orEmpty()
            plan.keywords.all { keyword ->
                title.contains(keyword, ignoreCase = true) || event.content.contains(keyword, ignoreCase = true)
            }
        }
        val sectionEvents = (primarySectionEvents + keywordSectionEvents).distinctBy(NostrEvent::id)
        val chapterBranch = chapterResult?.await()
        val chapterEvents = when (chapterBranch) {
            is SearchBranch.Success -> chapterBranch.value.also { if (it.isEmpty()) attempt.record(chapterBranch) }
            else -> events(chapterBranch)
        }
        val hits = linkedMapOf<String, SearchHit>()
        var sequence = 0

        fun record(
            book: BookSummary,
            provenance: Set<MatchProvenance>,
            metadataRank: Int? = null,
            sectionRank: Int? = null,
            chapterCoordinate: String? = null,
            chapterTitle: String? = null,
            excerpt: String? = null,
        ) {
            val existing = hits[book.coordinate]
            if (existing == null) {
                hits[book.coordinate] = SearchHit(
                    book, provenance, metadataRank, sectionRank, chapterCoordinate,
                    chapterTitle, excerpt, sequence++,
                )
            } else {
                hits[book.coordinate] = existing.copy(
                    book = if (book.createdAt > existing.book.createdAt) book else existing.book,
                    provenance = existing.provenance + provenance,
                    metadataRank = minOfNullable(existing.metadataRank, metadataRank),
                    sectionRank = minOfNullable(existing.sectionRank, sectionRank),
                    chapterCoordinate = existing.chapterCoordinate ?: chapterCoordinate,
                    chapterTitle = existing.chapterTitle ?: chapterTitle,
                    excerpt = existing.excerpt ?: excerpt,
                )
            }
        }

        exactEvents.forEachIndexed { index, event ->
            mapIndexEvent(event)?.let { record(it, setOf(MatchProvenance.EXACT_EVENT), metadataRank = index) }
        }
        val publicationCoordinate = plan.publicationCoordinate
        coordinateEvents.forEachIndexed { index, event ->
            val book = mapIndexEvent(event) ?: return@forEachIndexed
            if (publicationCoordinate != null && book.coordinate == publicationCoordinate.coordinate) {
                record(book, setOf(MatchProvenance.EXACT_COORDINATE), metadataRank = index)
            }
        }
        naddrRelayEvents.forEachIndexed { index, event ->
            val book = mapIndexEvent(event) ?: return@forEachIndexed
            if (publicationCoordinate != null && book.coordinate == publicationCoordinate.coordinate) {
                record(book, setOf(MatchProvenance.EXACT_COORDINATE), metadataRank = index)
            }
        }
        if (publicationSearch != null) {
            publicationEvents.forEachIndexed { index, event ->
                mapIndexEvent(event)?.let { book ->
                    record(book, metadataProvenance(book, query.normalizedText, publicationSearch.provenance), metadataRank = index)
                }
            }
        }

        val sectionRanks = linkedMapOf<String, Int>()
        exactEvents.forEachIndexed { index, event ->
            publicationContentCoordinate(event)?.let { sectionRanks.putIfAbsent(it, index) }
        }
        chapterEvents.forEachIndexed { index, event ->
            publicationContentCoordinate(event)?.let { sectionRanks[it] = index }
        }
        sectionEvents.forEachIndexed { index, event ->
            publicationContentCoordinate(event)?.let { sectionRanks.putIfAbsent(it, index) }
        }

        if (sectionEvents.none { publicationContentCoordinate(it) != null }) {
            listOf(sectionBranch, keywordSectionBranch).firstOrNull { it is SearchBranch.Success }?.let(attempt::record)
        }
        val resolvedPublicationEvents = mutableListOf<NostrEvent>()
        val matchedSectionEvents = (exactEvents + chapterEvents + sectionEvents)
            .filter { publicationContentCoordinate(it) != null }
            .groupBy { publicationContentCoordinate(it) }
            .values.map { revisions -> revisions.sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id }).first() }
            .sortedBy { sectionRanks[publicationContentCoordinate(it)] ?: Int.MAX_VALUE }
        if (sectionRanks.isNotEmpty()) {
            val references = sectionRanks.keys.toList().chunked(100).flatMap { coordinates ->
                events(runSearchBranch {
                    apiClient.getPublicationsReferencingChapters(coordinates, SECTION_PUBLICATION_LIMIT)
                })
            }
            resolvedPublicationEvents += references
            references.mapNotNull(::mapIndexEvent).groupBy { it.coordinate }.values
                .map { revisions -> revisions.sortedWith(compareByDescending<BookSummary> { it.createdAt }.thenBy { it.id }).first() }
                .forEach { book ->
                    val matchedCoordinates = book.chapterRefs.map(ChapterReference::coordinate).toSet()
                    val sectionRank = matchedCoordinates.mapNotNull { sectionRanks[it] }.minOrNull() ?: return@forEach
                    val sectionEvent = matchedSectionEvents.firstOrNull {
                        publicationContentCoordinate(it) in matchedCoordinates
                    }
                    record(
                        book = book,
                        provenance = sectionEvent?.let { sectionProvenance(it, plan.sectionQuery) }
                            ?: setOf(MatchProvenance.CHAPTER_TEXT),
                        sectionRank = sectionRank,
                        chapterCoordinate = sectionEvent?.let(::publicationContentCoordinate),
                        chapterTitle = sectionEvent?.let {
                            firstTagValue(it.tags, "title") ?: firstTagValue(it.tags, "T")
                        },
                        excerpt = sectionEvent?.let { boundedExcerpt(it.content, plan.sectionQuery) },
                    )
                }
        }

        // Reconcile section context with the final publication revision, including metadata hits.
        val newestBooks = (exactEvents + coordinateEvents + naddrRelayEvents + publicationEvents + resolvedPublicationEvents)
            .mapNotNull(::mapIndexEvent).groupBy { it.coordinate }.mapValues { (_, revisions) ->
                revisions.sortedWith(compareByDescending<BookSummary> { it.createdAt }.thenBy { it.id }).first()
            }
        val results = hits.values.mapNotNull { hit ->
            val book = newestBooks[hit.book.coordinate] ?: hit.book
            val currentSection = matchedSectionEvents.firstOrNull { section ->
                book.chapterRefs.any { it.coordinate == publicationContentCoordinate(section) }
            }
            if (hit.sectionRank != null && currentSection == null) {
                if (hit.metadataRank == null) null else hit.copy(
                    book = book, sectionRank = null, chapterCoordinate = null, chapterTitle = null, excerpt = null,
                    provenance = hit.provenance - SECTION_PROVENANCE,
                )
            } else if (hit.sectionRank != null && currentSection != null) hit.copy(
                book = book,
                sectionRank = sectionRanks[publicationContentCoordinate(currentSection)],
                chapterCoordinate = publicationContentCoordinate(currentSection),
                chapterTitle = firstTagValue(currentSection.tags, "title") ?: firstTagValue(currentSection.tags, "T"),
                excerpt = boundedExcerpt(currentSection.content, plan.sectionQuery),
                provenance = (hit.provenance - SECTION_PROVENANCE) + sectionProvenance(currentSection, plan.sectionQuery),
            ) else hit.copy(book = book)
        }
            .sortedWith(
                compareByDescending<SearchHit> { it.score }
                    .thenBy { it.sequence }
                    .thenByDescending { it.book.createdAt },
            )
            .take(MAX_SEARCH_RESULTS)
            .mapIndexed { rank, hit ->
                BookSearchResult(
                    book = hit.book,
                    provenance = hit.provenance,
                    matchedChapterCoordinate = hit.chapterCoordinate,
                    matchedChapterTitle = hit.chapterTitle,
                    excerpt = hit.excerpt,
                    rank = rank,
                )
            }

        BookSearchOutcome(results, attempt.status, attempt.retryAfterMillis)
    }

    private suspend fun <T> runSearchBranch(block: suspend () -> T): SearchBranch<T> =
        try {
            SearchBranch.Success(searchResilience.execute {
                if (!isInternetAvailable()) throw MercuryApiException("Search needs an internet connection.")
                block()
            })
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: MercuryApiException) {
            SearchBranch.Failure(exception)
        }

    private suspend fun <T> runNaddrRelayBranch(block: suspend () -> T): SearchBranch<T> =
        try {
            if (!isInternetAvailable()) throw MercuryApiException("Search needs an internet connection.")
            SearchBranch.Success(block())
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            SearchBranch.Failure(exception)
        }

    suspend fun getBook(eventId: String): BookDetail? {
        val indexEvent = apiClient.getEvent(eventId.lowercase(), BookKinds.PUBLICATION_INDEX) ?: return null
        val book = mapIndexEvent(indexEvent) ?: return null
        return openBook(book)
    }

    /**
     * Opens an already-resolved publication index without requiring its event to be mirrored by Mercury.
     * This lets independently published books saved through a verified relay retain their chapter relay hints.
     */
    suspend fun openBook(book: BookSummary): BookDetail = resolveBook(book).first

    /** Check the root revision while retaining the bounded, initial chapter load. */
    suspend fun openLatestBook(book: BookSummary): BookDetail {
        val reference = PublicationChildReference(BookKinds.PUBLICATION_INDEX, book.coordinate,
            book.pubkey, book.identifier, book.discoveryRelayHint ?: book.relay)
        val latest = fetchLatestIndex(reference)?.let(::mapIndexEvent)
        val baseline = listOfNotNull(book, latest)
            .maxWith(compareBy<BookSummary> { it.createdAt }.thenBy { it.id })
            .copy(discoveryRelayHint = book.discoveryRelayHint)
        return resolveBook(baseline).first
    }

    internal suspend fun retryAudiobookChapters(detail: BookDetail): BookDetail =
        resolveBook(detail.summary, previousChapters = detail.chapters).first

    /** Retry unresolved index branches without changing the publication root. */
    suspend fun retryOutline(detail: BookDetail): BookDetail {
        val byKey = detail.outline.associateBy { it.occurrenceKey }
        val priority = mutableSetOf<String>()
        detail.outline.filter { node -> node.isDivision && node.resolution in setOf(
            OutlineResolution.UNAVAILABLE, OutlineResolution.TIMEOUT, OutlineResolution.STALE,
            OutlineResolution.LIMIT,
        ) }.forEach { unresolved ->
            var node: eu.decentnewsroom.bookshelf.domain.PublicationOutlineNode? = unresolved
            while (node != null) {
                priority += node.reference.coordinate
                node = node.parentKey?.let(byKey::get)
            }
        }
        return resolveBook(detail.summary, previousChapters = detail.chapters,
            priorityCoordinates = priority).first
    }

    /** Explicit refresh follows coordinates rather than historical event-ID hints. */
    suspend fun refreshBook(book: BookSummary): BookDetail {
        val reference = PublicationChildReference(BookKinds.PUBLICATION_INDEX, book.coordinate,
            book.pubkey, book.identifier, book.discoveryRelayHint ?: book.relay)
        val event = fetchLatestIndex(reference)
            ?: throw MercuryApiException("The current book index is unavailable.")
        val latest = mapIndexEvent(event)
            ?: throw MercuryApiException("The current book index is invalid.")
        if (latest.createdAt < book.createdAt || (latest.createdAt == book.createdAt && latest.id < book.id)) {
            throw MercuryApiException("Only an older book index is available.")
        }
        return resolveBook(latest.copy(discoveryRelayHint = book.discoveryRelayHint), refresh = true).first
    }

    private suspend fun fetchLatestIndex(reference: PublicationChildReference): NostrEvent? = supervisorScope {
        val http = async { captureNonCancellation {
            apiClient.getPublicationsByCoordinates(listOf(PublicationCoordinate(reference.pubkey, reference.identifier)))
        }.getOrDefault(emptyList()) }
        val relays = async { captureNonCancellation {
            publicationIndexRelaySource?.fetchPublicationIndexes(listOf(reference.coordinate)).orEmpty()
        }.getOrDefault(emptyList()) }
        val hinted = async { captureNonCancellation {
            reference.relay?.let { hint ->
                naddrPublicationIndexRelaySource?.fetchPublicationIndex(reference.coordinate, listOf(hint))
            }.orEmpty()
        }.getOrDefault(emptyList()) }
        (http.await() + relays.await() + hinted.await())
            .filter { matchesPublicationChild(it, reference) }
            .maxWithOrNull(compareBy<NostrEvent> { it.createdAt }.thenBy { it.id })
    }

    private suspend fun fetchIndex(reference: PublicationChildReference): NostrEvent? {
        fun choose(events: List<NostrEvent>): NostrEvent? {
            val matching = events.filter { matchesPublicationChild(it, reference) }
            return reference.eventId?.let { id -> matching.firstOrNull { it.id.equals(id, true) } }
                ?: matching.maxWithOrNull(compareBy<NostrEvent> { it.createdAt }.thenBy { it.id })
        }
        reference.eventId?.let { id ->
            choose(captureNonCancellation { apiClient.getPublicationEventsByIds(listOf(id)) }.getOrDefault(emptyList()))?.let { return it }
        }
        reference.relay?.let { hint ->
            naddrPublicationIndexRelaySource?.let { source ->
                choose(captureNonCancellation { source.fetchPublicationIndex(reference.coordinate, listOf(hint)) }
                    .getOrDefault(emptyList()))?.let { return it }
            }
        }
        publicationIndexRelaySource?.let { source ->
            choose(captureNonCancellation { source.fetchPublicationIndexes(listOf(reference.coordinate)) }
                .getOrDefault(emptyList()))?.let { return it }
        }
        return choose(captureNonCancellation {
            apiClient.getPublicationsByCoordinates(listOf(PublicationCoordinate(reference.pubkey, reference.identifier)))
        }.getOrDefault(emptyList()))
    }

    private suspend fun resolveBook(
        book: BookSummary,
        refresh: Boolean = false,
        includeAudiobookSourceEvents: Boolean = false,
        previousChapters: List<BookChapter> = emptyList(),
        priorityCoordinates: Set<String> = emptySet(),
    ): Pair<BookDetail, Map<String, NostrEvent>> {
        val structure = PublicationOutlineResolver(fetchIndex = { reference ->
            suspend fun load(ref: PublicationChildReference): NostrEvent? =
                if (refresh) fetchLatestIndex(ref.copy(eventId = null)) else fetchIndex(ref)
            load(reference) ?: book.discoveryRelayHint?.takeIf { it != reference.relay }
                ?.let { load(reference.copy(relay = it)) }
        }, priorityCoordinates = priorityCoordinates).resolve(book)
        val leafNodes = structure.outline.filter { it.chapterIndex != null }
        val allRefs = leafNodes.map { it.reference.asChapter() }
        val initialLimit = when {
            refresh && !book.isAudiobook -> allRefs.size
            book.isAudiobook || includeAudiobookSourceEvents -> MAX_CHAPTERS
            else -> BOOK_CHAPTER_BATCH_SIZE
        }
        val refs = allRefs.take(initialLimit).map { if (refresh) it.copy(eventId = null) else it }
        val loaded = if (refresh && !book.isAudiobook) {
            loadRefreshChapters(refs, book.discoveryRelayHint)
        } else {
            loadChapterReferences(refs, previousChapters, refresh, book.isAudiobook,
                keepSourceEvents = !book.isAudiobook || includeAudiobookSourceEvents, sourceRelay = book.discoveryRelayHint)
        }
        val chapters = if (book.isAudiobook || refresh || includeAudiobookSourceEvents) {
            loaded.mapIndexed { index, chapter -> chapter.copy(occurrenceKey = leafNodes[index].occurrenceKey) }
        } else {
            allRefs.mapIndexed { index, ref ->
                loaded.getOrNull(index)?.copy(occurrenceKey = leafNodes[index].occurrenceKey)
                    ?: mapChapter(ref, null, index + 1, false).copy(
                        occurrenceKey = leafNodes[index].occurrenceKey, isDeferred = true)
            }
        }
        val loadedNodes = structure.outline.map { node ->
            node.chapterIndex?.let { chapters.getOrNull(it) }?.let { chapter ->
                node.copy(title = chapter.title, eventId = chapter.id,
                    resolution = if (node.resolution != OutlineResolution.RESOLVED) node.resolution
                        else if (chapter.available || chapter.isDeferred) OutlineResolution.RESOLVED else OutlineResolution.UNAVAILABLE,
                    diagnostic = node.diagnostic ?: if (chapter.available || chapter.isDeferred) null else "Chapter body is unavailable.")
            } ?: node
        }
        val available = chapters.count(BookChapter::available)
        return BookDetail(
            summary = book.copy(chapterRefs = allRefs, chapterCount = allRefs.size,
                sectionStreamKnown = structure.complete,
                structureFingerprint = structure.fingerprint.takeIf {
                    !structure.complete || book.directChildren.any { it.kind == BookKinds.PUBLICATION_INDEX }
                }),
            chapters = chapters,
            availableChapterCount = available,
            missingChapterCount = chapters.size - available,
            truncated = allRefs.size > initialLimit,
            outline = loadedNodes,
        ) to structure.indexes
    }

    /** Fetch each distinct coordinate once in bounded pages. */
    private suspend fun loadRefreshChapters(refs: List<ChapterReference>, sourceRelay: String?): List<BookChapter> {
        val unique = refs.distinctBy { it.coordinate }
        val selected = mutableMapOf<String, BookChapter>()
        for (page in unique.chunked(BOOK_CHAPTER_BATCH_SIZE)) {
            val chapters = loadChapterReferences(page, emptyList(), refresh = true,
                audiobook = false, keepSourceEvents = true, sourceRelay = sourceRelay)
            chapters.forEach { chapter ->
                selected[chapter.reference.coordinate] = chapter
            }
        }
        return refs.mapIndexed { index, ref ->
            selected.getValue(ref.coordinate).copy(reference = ref, position = index + 1)
        }
    }

    private suspend fun loadChapterReferences(
        refs: List<ChapterReference>,
        previousChapters: List<BookChapter>,
        refresh: Boolean,
        audiobook: Boolean,
        keepSourceEvents: Boolean,
        sourceRelay: String? = null,
    ): List<BookChapter> {
        val previousByCoordinate = previousChapters.filter(BookChapter::available).associateBy { it.reference.coordinate }
        val retained = refs.distinctBy { it.coordinate }.mapNotNull { ref ->
            previousByCoordinate[ref.coordinate]?.takeIf {
                ref.eventId == null || ref.eventId == it.reference.eventId || ref.eventId.equals(it.id, ignoreCase = true)
            }?.let { ref.coordinate to it }
        }.toMap()
        val unresolved = refs.filterNot { it.coordinate in retained }
        val candidates = mutableListOf<NostrEvent>()
        if (unresolved.isNotEmpty()) chapterEventSource?.let { source ->
            candidates += captureNonCancellation {
                source.fetchChaptersWithSourceRelay(unresolved.distinctBy { it.coordinate }, sourceRelay)
            }.getOrDefault(emptyList())
        }
        fun matching(ref: ChapterReference): List<NostrEvent> = candidates.filter {
            matchesPublicationChild(it, PublicationChildReference.fromChapter(ref))
        }
        val missingIds = unresolved.filter { ref ->
            ref.eventId != null && matching(ref).none { it.id.equals(ref.eventId, true) }
        }.mapNotNull { it.eventId }.distinct()
        if (missingIds.isNotEmpty()) candidates += captureNonCancellation {
            apiClient.getEventsByIds(missingIds, allowPartial = true)
        }.getOrDefault(emptyList())
        val missingCoordinates = unresolved.filter { refresh || matching(it).isEmpty() }.map { it.coordinate }.distinct()
        if (missingCoordinates.isNotEmpty()) candidates += captureNonCancellation {
            apiClient.getChaptersByCoordinates(missingCoordinates, allowPartial = true)
        }.getOrDefault(emptyList())
        // Freeze one revision per coordinate, even if that coordinate occurs under multiple divisions.
        val selected = unresolved.distinctBy { it.coordinate }.associate { ref ->
            val events = matching(ref)
            ref.coordinate to (ref.eventId?.let { id -> events.firstOrNull { it.id.equals(id, true) } }
                ?: events.maxWithOrNull(compareBy<NostrEvent> { it.createdAt }.thenBy { it.id }))
        }
        return refs.mapIndexed { index, ref ->
            val event = selected[ref.coordinate]
            val chapter = retained[ref.coordinate] ?: mapChapter(ref, event, index + 1, audiobook)
            chapter.copy(reference = ref, position = index + 1,
                sourceEvent = if (keepSourceEvents) event ?: chapter.sourceEvent else null, isDeferred = false)
        }
    }

    /** Load a bounded page without re-resolving the publication outline. */
    suspend fun loadChapterBatch(detail: BookDetail, targetIndex: Int): BookDetail {
        require(!detail.summary.isAudiobook && targetIndex in detail.chapters.indices)
        val start = targetIndex / BOOK_CHAPTER_BATCH_SIZE * BOOK_CHAPTER_BATCH_SIZE
        val end = minOf(start + BOOK_CHAPTER_BATCH_SIZE, detail.chapters.size)
        val requested = detail.chapters.subList(start, end)
        val fetch = requested.filter { !it.available }
        if (fetch.isEmpty()) return detail
        val loaded = loadChapterReferences(fetch.map { it.reference }, emptyList(), refresh = false,
            audiobook = false, keepSourceEvents = true, sourceRelay = detail.summary.discoveryRelayHint)
        val replacements = fetch.indices.associate { index -> fetch[index].occurrenceKey to loaded[index] }
        val chapters = detail.chapters.map { old ->
            replacements[old.occurrenceKey]?.copy(position = old.position, occurrenceKey = old.occurrenceKey) ?: old
        }
        val outline = detail.outline.map { node ->
            node.chapterIndex?.let { chapters.getOrNull(it) }?.let { chapter ->
                node.copy(title = chapter.title, eventId = chapter.id,
                    resolution = if (chapter.available || chapter.isDeferred) OutlineResolution.RESOLVED else OutlineResolution.UNAVAILABLE,
                    diagnostic = if (chapter.available || chapter.isDeferred) null else "Chapter body is unavailable.")
            } ?: node
        }
        val available = chapters.count(BookChapter::available)
        return detail.copy(chapters = chapters, outline = outline, availableChapterCount = available,
            missingChapterCount = chapters.size - available,
            truncated = chapters.any(BookChapter::isDeferred) || detail.summary.chapterRefs.size > chapters.size)
    }

    data class BookBroadcastResult(val events: List<NostrEvent>, val complete: Boolean, val diagnosticCount: Int)

    /** Original signed root first, followed by signed descendants in publisher preorder. */
    suspend fun getBookBroadcastResult(book: BookSummary): BookBroadcastResult {
        val rootReference = PublicationChildReference(BookKinds.PUBLICATION_INDEX, book.coordinate,
            book.pubkey, book.identifier, book.relay, book.id)
        val index = fetchIndex(rootReference) ?: throw MercuryApiException("The signed book index is not available.")
        val signedRoot = mapIndexEvent(index) ?: throw MercuryApiException("The signed book index is invalid.")
        val (detail, indexes) = resolveBook(signedRoot, includeAudiobookSourceEvents = true)
        val events = buildList {
            add(index)
            detail.outline.forEach { node ->
                if (node.isDivision) indexes[node.reference.coordinate]?.let { add(it) }
                else node.chapterIndex?.let { detail.chapters.getOrNull(it)?.sourceEvent }?.let { add(it) }
            }
        }.distinctBy { it.id }
        val failures = detail.outline.count { it.resolution != OutlineResolution.RESOLVED } +
            (detail.summary.chapterRefs.size - detail.chapters.size).coerceAtLeast(0)
        return BookBroadcastResult(events,
            detail.summary.sectionStreamKnown && !detail.truncated && detail.missingChapterCount == 0, failures)
    }

    suspend fun getBookEventsForBroadcast(book: BookSummary): List<NostrEvent> = getBookBroadcastResult(book).events

    suspend fun getBooksForReferences(references: List<BookReference>): List<BookSummary> {
        val eventsById = mutableMapOf<String, NostrEvent>()
        val eventsByCoordinate = mutableMapOf<String, NostrEvent>()
        val eventIds = references.mapNotNull(BookReference::eventId)

        indexPublicationEvents(
            events = apiClient.getPublicationEventsByIds(eventIds),
            eventsById = eventsById,
            eventsByCoordinate = eventsByCoordinate,
        )

        val unresolvedCoordinates = references.mapNotNull { reference ->
            val coordinate = reference.coordinate ?: return@mapNotNull null
            if (eventsByCoordinate[coordinate] != null) return@mapNotNull null
            val parts = coordinate.split(":", limit = 3)
            if (parts.size != 3 || parts[0].toIntOrNull() != BookKinds.PUBLICATION_INDEX) return@mapNotNull null
            PublicationCoordinate(parts[1], parts[2])
        }

        if (unresolvedCoordinates.isNotEmpty()) {
            indexPublicationEvents(
                events = apiClient.getPublicationsByCoordinates(unresolvedCoordinates),
                eventsById = eventsById,
                eventsByCoordinate = eventsByCoordinate,
            )
        }

        val seen = mutableSetOf<String>()

        return references.mapNotNull { reference ->
            val event = reference.eventId?.let(eventsById::get) ?: reference.coordinate?.let(eventsByCoordinate::get)
            val book = event?.let(::mapIndexEvent) ?: return@mapNotNull null

            book.takeIf { seen.add(it.coordinate) }
        }
    }

    /**
     * Resolves My Books through both the HTTP APIs and the known directory-sync relays.
     * Relay results are accepted only when they match a requested kind 30040 coordinate.
     */
    suspend fun getMyBooksForReferences(references: List<BookReference>): List<BookSummary> {
        val apiResult = captureNonCancellation { getBooksForReferences(references) }
        val coordinates = references.mapNotNull(BookReference::coordinate).toSet()
        val relaySource = publicationIndexRelaySource
        val relayResult =
            if (relaySource == null || coordinates.isEmpty()) {
                Result.success(emptyList())
            } else {
                captureNonCancellation {
                    relaySource
                        .fetchPublicationIndexes(coordinates.toList())
                        .mapNotNull(::mapIndexEvent)
                        .filter { it.coordinate in coordinates }
                }
            }

        if (apiResult.isFailure && (relaySource == null || coordinates.isEmpty() || relayResult.isFailure)) {
            throw MercuryApiException(
                "Could not resolve My Books from the APIs or known relays.",
                relayResult.exceptionOrNull() ?: apiResult.exceptionOrNull(),
            )
        }

        val booksByCoordinate = mutableMapOf<String, BookSummary>()
        (apiResult.getOrDefault(emptyList()) + relayResult.getOrDefault(emptyList())).forEach { book ->
            val current = booksByCoordinate[book.coordinate]
            if (current == null || book.createdAt > current.createdAt ||
                (book.createdAt == current.createdAt && book.id > current.id)
            ) {
                booksByCoordinate[book.coordinate] = book
            }
        }

        val seen = mutableSetOf<String>()
        return references.mapNotNull { reference ->
            val book =
                reference.coordinate?.let(booksByCoordinate::get) ?: apiResult
                    .getOrDefault(emptyList())
                    .firstOrNull { it.id.equals(reference.eventId, ignoreCase = true) }
                ?: return@mapNotNull null
            book.takeIf { seen.add(it.coordinate) }
        }
    }

    private suspend fun <T> captureNonCancellation(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
    internal fun mapIndexEvent(event: NostrEvent): BookSummary? {
        if (event.kind != BookKinds.PUBLICATION_INDEX) {
            return null
        }

        val childRefs = parsePublicationChildren(event.tags)
        val chapterRefs = childRefs.filter { it.kind == BookKinds.PUBLICATION_CONTENT && validPublicationChild(it) }.map { it.asChapter() }

        val identifier = firstTagValue(event.tags, "d") ?: return null
        if (event.id.isBlank() || event.pubkey.isBlank() || identifier.isBlank()) {
            return null
        }

        val sourceUrl = httpUrlTag(event.tags, "source") ?: httpUrlTag(event.tags, "s")
        val coverImageUrl =
            TrustedCoverImagePolicy.sanitize(firstTagValue(event.tags, "image")) ?: gutenbergCoverImageUrl(
                identifier = identifier,
                sourceUrl = sourceUrl,
            )

        val type = firstTagValue(event.tags, "type").orEmpty().ifBlank { "book" }
        val labelsByNamespace = publicationLabels(event.tags)
        return BookSummary(
            id = event.id.lowercase(),
            coordinate = "${BookKinds.PUBLICATION_INDEX}:${event.pubkey.lowercase()}:$identifier",
            pubkey = event.pubkey.lowercase(),
            identifier = identifier,
            title = firstTagValue(event.tags, "title") ?: firstTagValue(event.tags, "T") ?: identifier,
            summary = firstNonEmptyTagValue(event.tags, listOf("summary", "description")),
            authors = tagValues(event.tags, "author").ifEmpty { tagValues(event.tags, "N") },
            coverImageUrl = coverImageUrl,
            sourceUrl = sourceUrl,
            language = labelsByNamespace[BookSummary.LANGUAGE_LABEL_NAMESPACE]?.firstOrNull(),
            releaseDate = firstNonEmptyTagValue(event.tags, listOf("release_date", "published_on")),
            version = firstTagValue(event.tags, "version"),
            type = type,
            topics = tagValues(event.tags, "t"),
            relay = apiClient.getRelayHint(),
            createdAt = event.createdAt,
            chapterCount = chapterRefs.size,
            chapterRefs = chapterRefs,
            childRefs = childRefs,
            sectionStreamKnown = childRefs.none { it.kind == BookKinds.PUBLICATION_INDEX || !validPublicationChild(it) },
            audioDurationSeconds = if (type.equals(BookSummary.AUDIOBOOK_TYPE, ignoreCase = true)) {
                AudiobookMetadata.duration(event.tags)
            } else null,
            labelsByNamespace = labelsByNamespace,
        )
    }

    private fun publicationContentCoordinate(event: NostrEvent): String? {
        if (event.kind != BookKinds.PUBLICATION_CONTENT || event.pubkey.isBlank()) {
            return null
        }

        val identifier = firstTagValue(event.tags, "d")?.takeIf(String::isNotBlank) ?: return null
        return "${BookKinds.PUBLICATION_CONTENT}:${event.pubkey.lowercase()}:$identifier"
    }

    private fun indexChapterEvents(
        events: List<NostrEvent>,
        eventsById: MutableMap<String, NostrEvent>,
        eventsByCoordinate: MutableMap<String, NostrEvent>,
    ) {
        events.forEach { event ->
            if (event.kind != BookKinds.PUBLICATION_CONTENT || event.id.isBlank() || event.pubkey.isBlank()) {
                return@forEach
            }

            val identifier = firstTagValue(event.tags, "d") ?: return@forEach
            val coordinate = "${BookKinds.PUBLICATION_CONTENT}:${event.pubkey.lowercase()}:$identifier"
            val current = eventsByCoordinate[coordinate]

            eventsById[event.id.lowercase()] = event
            if (current == null || event.createdAt > current.createdAt) {
                eventsByCoordinate[coordinate] = event
            }
        }
    }

    private fun indexPublicationEvents(
        events: List<NostrEvent>,
        eventsById: MutableMap<String, NostrEvent>,
        eventsByCoordinate: MutableMap<String, NostrEvent>,
    ) {
        events.forEach { event ->
            val book = mapIndexEvent(event) ?: return@forEach
            val current = eventsByCoordinate[book.coordinate]

            eventsById[book.id] = event
            if (current == null || event.createdAt > current.createdAt) {
                eventsByCoordinate[book.coordinate] = event
            }
        }
    }

    private fun mapChapter(
        ref: ChapterReference,
        event: NostrEvent?,
        position: Int,
        audiobook: Boolean,
    ): BookChapter {
        if (event == null) {
            return BookChapter(
                reference = ref,
                position = position,
                available = false,
                title = humanizeIdentifier(ref.identifier),
                summary = null,
                content = null,
                id = null,
                createdAt = null,
            )
        }

        return BookChapter(
            reference = ref,
            position = position,
            available = true,
            title = firstTagValue(event.tags, "title") ?: firstTagValue(event.tags, "T") ?: humanizeIdentifier(ref.identifier),
            summary = firstNonEmptyTagValue(event.tags, listOf("summary", "description")),
            content = event.content.takeUnless { audiobook },
            id = event.id.lowercase(),
            createdAt = event.createdAt,
            audio = if (audiobook) AudiobookMetadata.parseTrack(event.tags) else null,
        )
    }

    private fun publicationLabels(tags: List<List<String>>): Map<String, List<String>> {
        val declaredNamespaces = tags.filter { it.firstOrNull() == "L" }.map { it.getOrNull(1) }.toSet()
        val labels = tags.mapNotNull { tag ->
            if (tag.firstOrNull() != "l") return@mapNotNull null
            val value = tag.getOrNull(1)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val mark = tag.getOrNull(2)
            if (declaredNamespaces.isNotEmpty() && (mark == null || mark !in declaredNamespaces)) {
                return@mapNotNull null
            }
            (mark ?: "ugc") to value
        }
        return labels.groupBy({ it.first }, { it.second }).mapValues { (_, values) -> values.distinct() }
    }

    private fun firstTagValue(tags: List<List<String>>, name: String): String? =
        tags.firstNotNullOfOrNull { tag ->
            tag.getOrNull(1)?.takeIf { tag.getOrNull(0) == name }?.let { value ->
                // The d tag is an exact coordinate component, not display text.
                if (name == "d") value else value.trim()
            }
        }

    private fun sectionProvenance(event: NostrEvent, query: String?): Set<MatchProvenance> {
        val rawNeedle = query?.trim()?.takeIf(String::isNotBlank)
            ?: return setOf(MatchProvenance.CHAPTER_TEXT)
        val quoted = isQuotedPhrase(rawNeedle)
        val needle = rawNeedle.trim { it == 34.toChar() || it == 39.toChar() }
        val title = firstTagValue(event.tags, "title") ?: firstTagValue(event.tags, "T").orEmpty()
        val matches = linkedSetOf<MatchProvenance>()
        if (matchesSearchTerms(title, needle, quoted)) matches += MatchProvenance.CHAPTER_TITLE
        if (matchesSearchTerms(event.content, needle, quoted)) matches += MatchProvenance.CHAPTER_BODY
        return matches.ifEmpty { setOf(MatchProvenance.CHAPTER_TEXT) }
    }

    private fun metadataProvenance(
        book: BookSummary,
        query: String,
        fallback: MatchProvenance,
    ): Set<MatchProvenance> {
        val quoted = isQuotedPhrase(query)
        val needle = query.trim('"', '\'')
        if (needle.isBlank()) return setOf(fallback)
        val matches = linkedSetOf<MatchProvenance>()
        if (matchesSearchTerms(book.title, needle, quoted)) matches += MatchProvenance.TITLE
        if (book.authors.any { matchesSearchTerms(it, needle, quoted) }) matches += MatchProvenance.AUTHOR
        if (book.topics.any { matchesSearchTerms(it, needle, quoted) }) matches += MatchProvenance.SUBJECT
        if (book.identifier.contains(needle, ignoreCase = true)) matches += MatchProvenance.IDENTIFIER
        return matches.ifEmpty { setOf(fallback) }
    }

    private fun matchesMetadataKeywords(book: BookSummary, scope: SearchScope, keywords: List<String>): Boolean {
        val fields = when (scope) {
            SearchScope.TITLE -> listOf(book.title)
            SearchScope.AUTHOR -> book.authors
            else -> listOf(book.title, book.identifier) + book.authors + book.topics + listOfNotNull(book.sourceUrl)
        }
        return keywords.all { keyword -> fields.any { it.contains(keyword, ignoreCase = true) } }
    }

    private fun boundedExcerpt(content: String, query: String?, maxLength: Int = MAX_EXCERPT_LENGTH): String? {
        val rawNeedle = query?.trim()?.takeIf(String::isNotBlank) ?: return null
        val quoted = isQuotedPhrase(rawNeedle)
        val needle = rawNeedle.trim { it == 34.toChar() || it == 39.toChar() }
        val compact = content.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').replace(Regex(" +"), " ").trim()
        if (compact.isBlank() || !matchesSearchTerms(compact, needle, quoted)) return null
        val matchIndex = compact.indexOf(needle.split(Regex("\\s+")).first(), ignoreCase = true).coerceAtLeast(0)
        val start = (matchIndex - maxLength / 3).coerceAtLeast(0)
        val end = (start + maxLength).coerceAtMost(compact.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < compact.length) "…" else ""
        return (prefix + compact.substring(start, end).trim() + suffix).take(maxLength)
    }

    private fun matchesSearchTerms(value: String, query: String, quoted: Boolean = false): Boolean {
        val terms = query.split(SEARCH_WHITESPACE).filter(String::isNotBlank)
        return if (terms.size <= 1 || quoted) {
            value.contains(query, ignoreCase = true)
        } else {
            terms.all { value.contains(it, ignoreCase = true) }
        }
    }

    private fun <T : Comparable<T>> minOfNullable(first: T?, second: T?): T? =
        when {
            first == null -> second
            second == null -> first
            else -> minOf(first, second)
        }

    private fun firstNonEmptyTagValue(tags: List<List<String>>, names: List<String>): String? =
        names.firstNotNullOfOrNull { name -> firstTagValue(tags, name)?.takeIf(String::isNotEmpty) }

    private fun tagValues(tags: List<List<String>>, name: String): List<String> =
        tags
            .mapNotNull { tag -> tag.getOrNull(1)?.trim()?.takeIf { tag.getOrNull(0) == name && it.isNotEmpty() } }
            .distinct()

    private fun httpUrlTag(tags: List<List<String>>, name: String): String? =
        normalizeHttpUrl(firstTagValue(tags, name))

    private fun gutenbergCoverImageUrl(identifier: String, sourceUrl: String?): String? {
        val ebookId = sourceUrl?.let(::gutenbergEbookIdFromUrl) ?: gutenbergEbookIdFromIdentifier(identifier)

        return ebookId?.let { id -> "https://www.gutenberg.org/cache/epub/$id/pg$id.cover.medium.jpg" }
    }

    private fun gutenbergEbookIdFromIdentifier(identifier: String): String? {
        val match = GUTENBERG_IDENTIFIER.matchEntire(identifier.trim()) ?: return null

        return match.groupValues[1]
    }

    private fun gutenbergEbookIdFromUrl(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US) ?: return null
        if (host != "gutenberg.org" && !host.endsWith(".gutenberg.org")) {
            return null
        }

        val path = uri.path ?: return null
        val match = GUTENBERG_URL_PATH.find(path) ?: return null

        return match.groupValues[1]
    }

    private fun normalizeHttpUrl(url: String?): String? {
        val trimmed = url?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()

        return trimmed.takeIf { scheme in setOf("http", "https") && !uri.host.isNullOrBlank() }
    }

    private fun humanizeIdentifier(identifier: String): String {
        val words =
            identifier
                .replace(Regex("^pg\\d+-chapter-\\d+-?", RegexOption.IGNORE_CASE), "")
                .replace('-', ' ')
                .replace('_', ' ')
                .trim()

        if (words.isBlank()) {
            return identifier
        }

        return words
            .split(Regex("\\s+"))
            .joinToString(" ") { word ->
                if (ROMAN_NUMERAL.matches(word)) {
                    word.uppercase()
                } else {
                    word.lowercase().replaceFirstChar { it.titlecase() }
                }
            }
    }

    private data class SearchHit(
        val book: BookSummary,
        val provenance: Set<MatchProvenance>,
        val metadataRank: Int?,
        val sectionRank: Int?,
        val chapterCoordinate: String?,
        val chapterTitle: String?,
        val excerpt: String?,
        val sequence: Int,
    ) {
        val score: Double
            get() = (metadataRank?.let { 1.0 / (RRF_K + it + 1) } ?: 0.0) +
                (sectionRank?.let { 1.0 / (RRF_K + it + 1) } ?: 0.0)
    }

    private data class PublicationSearch(
        val request: MercuryPublicationSearch,
        val provenance: MatchProvenance,
    ) {
        fun keywordRequest(keywords: List<String>): MercuryPublicationSearch? {
            val keyword = keywords.firstOrNull() ?: return null
            return when {
                request.q != null -> request.copy(q = keyword)
                request.title != null -> request.copy(title = keyword)
                request.author != null -> request.copy(author = keyword)
                else -> null
            }
        }
    }

    private data class ParsedCoordinate(
        val coordinate: String,
        val kind: Int,
        val pubkey: String,
        val identifier: String,
    )

    private data class SearchPlan(
        val publicationSearch: PublicationSearch?,
        val keywords: List<String>,
        val sectionQuery: String?,
        val exactEventId: String?,
        val publicationCoordinate: ParsedCoordinate?,
        val chapterCoordinate: ParsedCoordinate?,
        val naddrRelayHints: List<String>?,
    ) {
        val isEmpty: Boolean =
            publicationSearch == null && sectionQuery == null && exactEventId == null &&
                publicationCoordinate == null && chapterCoordinate == null

        companion object {
            fun from(query: BookSearchQuery): SearchPlan {
                val raw = query.normalizedText
                val coordinate = parseCoordinate(query.coordinate ?: raw)
                val eventId = query.eventId ?: raw.lowercase(Locale.US).takeIf { HEX_64.matches(it) }
                if ((raw.isBlank() && coordinate == null && eventId == null && query.language == null)) {
                    return SearchPlan(null, emptyList(), null, eventId, null, null, null)
                }
                val searchText = raw
                val metadataSearch = when (query.scope) {
                    SearchScope.TITLE -> PublicationSearch(MercuryPublicationSearch(title = searchText), MatchProvenance.TITLE)
                    SearchScope.AUTHOR -> PublicationSearch(MercuryPublicationSearch(author = searchText), MatchProvenance.AUTHOR)
                    SearchScope.SUBJECT -> PublicationSearch(MercuryPublicationSearch(subject = slugify(searchText) ?: searchText), MatchProvenance.SUBJECT)
                    SearchScope.IDENTIFIER -> PublicationSearch(MercuryPublicationSearch(identifier = searchText), MatchProvenance.IDENTIFIER)
                    SearchScope.SLUG -> PublicationSearch(MercuryPublicationSearch(d = slugify(searchText) ?: searchText), MatchProvenance.IDENTIFIER)
                    SearchScope.METADATA, SearchScope.ALL -> PublicationSearch(
                        MercuryPublicationSearch(q = searchText.takeIf(String::isNotBlank), language = query.language?.lowercase(Locale.US)),
                        MatchProvenance.METADATA,
                    )
                    SearchScope.CHAPTER_CONTENT -> null
                }
                val metadata = metadataSearch.takeIf { coordinate == null && eventId == null }
                val section = when (query.scope) {
                    SearchScope.ALL, SearchScope.CHAPTER_CONTENT -> searchText.takeIf(::canSearchSections)
                    else -> null
                }
                return SearchPlan(
                    publicationSearch = metadata,
                    keywords = if (coordinate == null && eventId == null) searchKeywords(searchText) else emptyList(),
                    sectionQuery = section,
                    exactEventId = eventId,
                    publicationCoordinate = coordinate?.takeIf { it.kind == BookKinds.PUBLICATION_INDEX },
                    chapterCoordinate = coordinate?.takeIf { it.kind == BookKinds.PUBLICATION_CONTENT },
                    naddrRelayHints = query.naddrRelayHints,
                )
            }

        }
    }

    private companion object {
        val SECTION_PROVENANCE = setOf(MatchProvenance.CHAPTER_TEXT, MatchProvenance.CHAPTER_TITLE, MatchProvenance.CHAPTER_BODY)
        const val SEARCH_CACHE_TTL_MILLIS = 30_000L
        const val MAX_SEARCH_CACHE_ENTRIES = 20
        const val MAX_SEARCH_RESULTS = 40
        const val MAX_EXCERPT_LENGTH = 320
        const val RRF_K = 60.0
        const val MAX_CHAPTERS = 500
        const val PUBLICATION_SEARCH_LIMIT = 60
        const val SECTION_SEARCH_LIMIT = 60
        const val SECTION_PUBLICATION_LIMIT = 100
        val HEX_64 = Regex("^[a-f0-9]{64}$", RegexOption.IGNORE_CASE)
        val SEARCH_WHITESPACE = Regex("[\\s\\p{Z}]+")
        val ROMAN_NUMERAL = Regex("^[ivxlcdm]+$", RegexOption.IGNORE_CASE)
        val GUTENBERG_IDENTIFIER = Regex("^pg(\\d+)(?:[-_].*)?$", RegexOption.IGNORE_CASE)
        val GUTENBERG_URL_PATH = Regex("/(?:ebooks|files|cache/epub)/(\\d+)(?:/|$)")

        fun parseCoordinate(value: String): ParsedCoordinate? {
            val parts = value.split(":", limit = 3)
            if (parts.size != 3 || !HEX_64.matches(parts[1]) || parts[2].isBlank()) {
                return null
            }

            val kind = parts[0].toIntOrNull() ?: return null
            if (kind !in setOf(BookKinds.PUBLICATION_INDEX, BookKinds.PUBLICATION_CONTENT)) {
                return null
            }

            return ParsedCoordinate(
                coordinate = "$kind:${parts[1].lowercase(Locale.US)}:${parts[2]}",
                kind = kind,
                pubkey = parts[1].lowercase(Locale.US),
                identifier = parts[2],
            )
        }

        fun slugify(value: String): String? {
            val slug =
                value
                    .trim()
                    .trim('"', '\'')
                    .lowercase(Locale.US)
                    .replace(Regex("[^a-z0-9]+"), "-")
                    .trim('-')

            return slug.takeIf { it.length >= 2 }
        }

        fun canSearchSections(value: String): Boolean = value.trim().length in BookSearchLimits.SECTION_MIN..BookSearchLimits.TEXT

        fun searchKeywords(value: String): List<String> {
            if (isQuotedPhrase(value)) return emptyList()
            return value.split(SEARCH_WHITESPACE)
                .filter(String::isNotBlank)
                .distinctBy { it.lowercase(Locale.ROOT) }
                .takeIf { it.size > 1 }
                .orEmpty()
                .sortedByDescending(String::length)
        }

        fun isQuotedPhrase(value: String): Boolean =
            value.length >= 2 && value.first() == value.last() && (value.first() == '"' || value.first() == '\'')
    }
}
private sealed interface SearchBranch<out T> {
    data class Success<T>(val value: T) : SearchBranch<T>
    data class Failure(val exception: Throwable) : SearchBranch<Nothing>
}

private class SearchAttempt {
    private var successCount = 0
    private var failureCount = 0
    var retryAfterMillis: Long? = null
        private set

    val status: BookSearchStatus
        get() = when {
            failureCount == 0 -> BookSearchStatus.COMPLETE
            successCount > 0 -> BookSearchStatus.PARTIAL
            else -> BookSearchStatus.UNAVAILABLE
        }

    fun record(branch: SearchBranch<*>) {
        when (branch) {
            is SearchBranch.Success -> successCount += 1
            is SearchBranch.Failure -> {
                failureCount += 1
                (branch.exception as? MercuryApiException)?.retryAfterMillis?.let {
                    retryAfterMillis = maxOf(retryAfterMillis ?: 0, it)
                }
            }
        }
    }
}

private class BookSearchCache(
    private val nowMillis: () -> Long,
    private val ttlMillis: Long,
    private val maxEntries: Int,
) {
    private data class Entry(val outcome: BookSearchOutcome, val expiresAtMillis: Long)
    private val mutex = Mutex()
    private val entries = linkedMapOf<BookSearchQuery, Entry>()

    suspend fun get(query: BookSearchQuery): BookSearchOutcome? = mutex.withLock {
        removeExpired()
        entries[query]?.outcome
    }

    suspend fun put(query: BookSearchQuery, outcome: BookSearchOutcome) {
        if (ttlMillis <= 0 || maxEntries <= 0) return
        mutex.withLock {
            removeExpired()
            entries.remove(query)
            while (entries.size >= maxEntries) entries.remove(entries.keys.first())
            entries[query] = Entry(outcome, nowMillis() + ttlMillis)
        }
    }

    private fun removeExpired() {
        val now = nowMillis()
        entries.entries.removeAll { it.value.expiresAtMillis <= now }
    }
}

private fun BookSearchQuery.normalizedForCache(): BookSearchQuery =
    copy(
        text = normalizedText,
        language = language?.trim()?.lowercase(Locale.US),
        eventId = eventId?.lowercase(Locale.US),
    )
