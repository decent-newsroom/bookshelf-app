package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.PublicationChildReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

/** Resolve publication indexes, without fetching their chapter bodies. */
internal class PublicationReferenceResolver(
    private val apiClient: MercuryApiClient,
    private val mapper: PublicationMapper,
    private val publicationIndexRelaySource: PublicationIndexRelaySource?,
    private val naddrPublicationIndexRelaySource: NaddrPublicationIndexRelaySource?,
) {
    /** Refresh compares all three sources. Existing event ID hints are irrelevant. */
    suspend fun fetchLatestIndex(reference: PublicationChildReference): NostrEvent? = supervisorScope {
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

    /** Opening prefers a pinned event, then a hinted relay, configured relays and finally HTTP. */
    suspend fun fetchIndex(reference: PublicationChildReference): NostrEvent? {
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

    suspend fun getBooksForReferences(references: List<BookReference>): List<BookSummary> {
        val byId = mutableMapOf<String, BookSummary>()
        val byCoordinate = mutableMapOf<String, BookSummary>()
        fun index(events: List<NostrEvent>) {
            events.forEach { event ->
                val book = mapper.mapIndexEvent(event) ?: return@forEach
                val current = byCoordinate[book.coordinate]
                byId[book.id] = book
                if (current == null || book.createdAt > current.createdAt) {
                    byCoordinate[book.coordinate] = book
                }
            }
        }

        index(apiClient.getPublicationEventsByIds(references.mapNotNull(BookReference::eventId)))
        val unresolvedCoordinates = references.mapNotNull { reference ->
            val coordinate = reference.coordinate ?: return@mapNotNull null
            if (byCoordinate[coordinate] != null) return@mapNotNull null
            val parts = coordinate.split(":", limit = 3)
            if (parts.size != 3 || parts[0].toIntOrNull() != BookKinds.PUBLICATION_INDEX) return@mapNotNull null
            PublicationCoordinate(parts[1], parts[2])
        }

        if (unresolvedCoordinates.isNotEmpty()) {
            index(apiClient.getPublicationsByCoordinates(unresolvedCoordinates))
        }
        return references.mapNotNull { reference ->
            reference.eventId?.let(byId::get) ?: reference.coordinate?.let(byCoordinate::get)
        }.distinctBy { it.coordinate }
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
                        .mapNotNull(mapper::mapIndexEvent)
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
}

internal suspend fun <T> captureNonCancellation(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Throwable) {
        Result.failure(failure)
    }
