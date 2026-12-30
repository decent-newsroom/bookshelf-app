package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent

private const val SEARCH_CACHE_TTL_MILLIS = 30_000L

/**
 * App-scoped entry point. All callers share one search cache and the same verified
 * event sources, whether opening from an exact link, discovery, or the saved shelf.
 */
class MercuryBookRepository(
    apiClient: MercuryApiClient,
    chapterEventSource: ChapterEventSource? = null,
    publicationIndexRelaySource: PublicationIndexRelaySource? = null,
    naddrPublicationIndexRelaySource: NaddrPublicationIndexRelaySource? = null,
    searchResilience: MercurySearchResilience = MercurySearchResilience(),
    nowMillis: () -> Long = System::currentTimeMillis,
    searchCacheTtlMillis: Long = SEARCH_CACHE_TTL_MILLIS,
    isInternetAvailable: () -> Boolean = { true },
) : PublicationSearch {
    private val mapper = PublicationMapper(apiClient.getRelayHint())
    private val resolver = PublicationReferenceResolver(
        apiClient, mapper, publicationIndexRelaySource, naddrPublicationIndexRelaySource,
    )
    private val loader = PublicationLoader(apiClient, mapper, resolver, chapterEventSource)
    private val broadcast = SignedPublicationSource(resolver, mapper, loader)
    private val catalog = MercurySearch(
        apiClient, mapper, naddrPublicationIndexRelaySource, searchResilience,
        nowMillis, searchCacheTtlMillis, isInternetAvailable,
    )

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

    override suspend fun cachedSearchOutcome(query: BookSearchQuery): BookSearchOutcome? =
        catalog.cachedSearchOutcome(query)

    override suspend fun searchOutcome(query: BookSearchQuery): BookSearchOutcome =
        catalog.searchOutcome(query)

    internal suspend fun findGutenbergPublications(link: String): List<BookSummary> =
        catalog.findGutenbergPublications(link)

    internal fun mapIndexEvent(event: NostrEvent): BookSummary? = mapper.mapIndexEvent(event)

    suspend fun getBooksForReferences(references: List<BookReference>): List<BookSummary> =
        resolver.getBooksForReferences(references)

    suspend fun getMyBooksForReferences(references: List<BookReference>): List<BookSummary> =
        resolver.getMyBooksForReferences(references)

    suspend fun getBook(eventId: String): BookDetail? = loader.getBook(eventId)

    suspend fun openBook(book: BookSummary): BookDetail = loader.openBook(book)

    suspend fun openLatestBook(book: BookSummary): BookDetail = loader.openLatestBook(book)

    internal suspend fun retryAudiobookChapters(detail: BookDetail): BookDetail =
        loader.retryAudiobookChapters(detail)

    suspend fun retryOutline(detail: BookDetail): BookDetail = loader.retryOutline(detail)

    suspend fun refreshBook(book: BookSummary): BookDetail = loader.refreshBook(book)

    suspend fun loadChapterBatch(detail: BookDetail, targetIndex: Int): BookDetail =
        loader.loadChapterBatch(detail, targetIndex)

    data class BookBroadcastResult(val events: List<NostrEvent>, val complete: Boolean, val diagnosticCount: Int)

    suspend fun getBookBroadcastResult(book: BookSummary): BookBroadcastResult =
        broadcast.getBookBroadcastResult(book)

    suspend fun getBookEventsForBroadcast(book: BookSummary): List<NostrEvent> = getBookBroadcastResult(book).events
}
