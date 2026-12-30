package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromIdentifier
import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromUrl
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/** One cache and resilience policy for discovery, deep links and import lookups. */
internal class MercurySearch(
    private val apiClient: MercuryApiClient,
    private val mapper: PublicationMapper,
    private val naddrPublicationIndexRelaySource: NaddrPublicationIndexRelaySource?,
    private val searchResilience: MercurySearchResilience,
    nowMillis: () -> Long,
    searchCacheTtlMillis: Long,
    private val isInternetAvailable: () -> Boolean,
) : PublicationSearch {
    private val ranking = SearchRanking(mapper)
    private val searchCache = BookSearchCache(nowMillis, searchCacheTtlMillis, MAX_SEARCH_CACHE_ENTRIES)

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
            .mapNotNull(mapper::mapIndexEvent)
            .distinctBy { it.coordinate }
            .filter { book ->
                val sourceId = book.sourceUrl?.let(::gutenbergIdFromUrl)
                book.canOpen && (sourceId ?: gutenbergIdFromIdentifier(book.identifier)) == id
            }
    }

    override suspend fun cachedSearchOutcome(query: BookSearchQuery): BookSearchOutcome? =
        searchCache.get(query.normalizedForCache())

    override suspend fun searchOutcome(query: BookSearchQuery): BookSearchOutcome {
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
            mapper.mapIndexEvent(event)?.let { matchesMetadataKeywords(it, query.scope, plan.keywords) } == true
        }
        val publicationEvents = (primaryPublicationEvents + keywordPublicationEvents).distinctBy(NostrEvent::id)
        // Defer successful section branches until we know whether they need parent resolution.
        fun sectionCandidates(branch: SearchBranch<List<NostrEvent>>?): List<NostrEvent> =
            if (branch is SearchBranch.Success) branch.value else events(branch)

        val sectionBranch = sectionResult?.await()
        val keywordSectionBranch = keywordSectionResult?.await()
        val primarySectionEvents = sectionCandidates(sectionBranch)
        val keywordSectionEvents = sectionCandidates(keywordSectionBranch).filter { event ->
            val title = event.publicationTitle.orEmpty()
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

        val sections = SectionMatches(exactEvents, chapterEvents, sectionEvents)
        if (sectionEvents.none { publicationContentCoordinate(it) != null }) {
            listOf(sectionBranch, keywordSectionBranch).firstOrNull { it is SearchBranch.Success }?.let(attempt::record)
        }
        val parents = sections.coordinates.chunked(SECTION_BATCH_SIZE).flatMap { coordinates ->
            events(runSearchBranch {
                apiClient.getPublicationsReferencingChapters(coordinates, SECTION_PUBLICATION_LIMIT)
            })
        }
        val results = ranking.rank(
            query = query,
            plan = plan,
            exactEvents = exactEvents,
            coordinateEvents = coordinateEvents,
            naddrRelayEvents = naddrRelayEvents,
            publicationEvents = publicationEvents,
            sections = sections,
            parents = parents,
        )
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

    private fun matchesMetadataKeywords(book: BookSummary, scope: SearchScope, keywords: List<String>): Boolean {
        val fields = when (scope) {
            SearchScope.TITLE -> listOf(book.title)
            SearchScope.AUTHOR -> book.authors
            else -> listOf(book.title, book.identifier) + book.authors + book.topics + listOfNotNull(book.sourceUrl)
        }
        return keywords.all { keyword -> fields.any { it.contains(keyword, ignoreCase = true) } }
    }

    private companion object {
        const val MAX_SEARCH_CACHE_ENTRIES = 20
        const val PUBLICATION_SEARCH_LIMIT = 60
        const val SECTION_SEARCH_LIMIT = 60
        const val SECTION_BATCH_SIZE = 100
        const val SECTION_PUBLICATION_LIMIT = 100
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
