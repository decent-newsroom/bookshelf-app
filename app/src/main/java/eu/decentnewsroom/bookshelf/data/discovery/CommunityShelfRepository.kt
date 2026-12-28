package eu.decentnewsroom.bookshelf.data.discovery

import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.nostr.NostrRelayClient
import eu.decentnewsroom.bookshelf.data.nostr.normalizeSecureRelayUrl
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException

/** Session-only discovery; directories never change the user's own collection. */
class CommunityShelfRepository(
    private val relay: NostrRelayClient,
    private val books: MercuryBookRepository,
    private val followRelayHints: () -> Boolean = { true },
) {
    private suspend fun configuredEventBooks(references: List<BookReference>): List<BookSummary> {
        val ids = references.filter { it.coordinate == null }.mapNotNull { it.eventId }
        if (ids.isEmpty()) return emptyList()
        return try {
            relay.fetchPublicationEventsByIds(ids).mapNotNull(books::mapIndexEvent)
                .filter { book -> references.any { matchesReference(it, book) } }
        } catch (failure: CancellationException) { throw failure } catch (_: Exception) { emptyList() }
    }

    private suspend fun hintedBooks(references: List<BookReference>): List<BookSummary> {
        val results = mutableListOf<BookSummary>()
        for (reference in communityHintCandidates(references, followRelayHints())) {
            if (!followRelayHints()) break
            val hint = reference.relay ?: continue
            try {
                val events = reference.coordinate?.let { relay.fetchPublicationIndexes(listOf(it), listOf(hint)) }
                    ?: reference.eventId?.let { relay.fetchPublicationEventsByIds(listOf(it), listOf(hint)) }
                    ?: emptyList()
                results += events.mapNotNull(books::mapIndexEvent).filter { matchesReference(reference, it) }
                    .map { it.copy(discoveryRelayHint = normalizeSecureRelayUrl(hint)) }
            } catch (failure: CancellationException) { throw failure } catch (_: Exception) { }
        }
        return results
    }

    suspend fun loadFromHint(reference: BookReference): BookSummary? {
        if (!followRelayHints()) return null
        val hint = normalizeSecureRelayUrl(reference.relay) ?: return null
        val events = reference.coordinate?.let { relay.fetchPublicationIndexes(listOf(it), listOf(hint), onlyHintedRelays = true) }
            ?: reference.eventId?.let { relay.fetchPublicationEventsByIds(listOf(it), listOf(hint), onlyHintedRelays = true) }
            ?: return null
        return events.mapNotNull(books::mapIndexEvent).firstOrNull { matchesReference(reference, it) }
            ?.copy(discoveryRelayHint = hint)
    }
    suspend fun load(): List<CommunityShelf> {
        val events = latestCommunityDirectories(relay.fetchCommunityDirectories())
        val result = mutableListOf<CommunityShelf>()
        for (event in events.filter { BookshelfDirectoryRules.extractBookReferences(it.tags).isNotEmpty() }.take(8)) {
            val allReferences = BookshelfDirectoryRules.extractBookReferences(event.tags)
            val references = allReferences.take(24)
            if (references.isEmpty()) continue
            val resolved = try {
                val api = try { books.getBooksForReferences(references) } catch (failure: CancellationException) { throw failure } catch (_: Exception) { emptyList() }
                val validApi = api.filter { book -> references.any { matchesReference(it, book) } }
                val missing = references.filter { ref -> validApi.none { matchesReference(ref, it) } }
                val fallback = if (missing.isEmpty()) emptyList() else try {
                    books.getMyBooksForReferences(missing.take(8))
                } catch (failure: CancellationException) { throw failure } catch (_: Exception) { emptyList() }
                val known = validApi + fallback + configuredEventBooks(missing)
                val hinted = hintedBooks(missing.filter { ref -> known.none { matchesReference(ref, it) } }.take(8))
                known + hinted
            } catch (failure: CancellationException) { throw failure } catch (_: Exception) { continue }
            val ordered = references.mapNotNull { ref -> resolved.firstOrNull { matchesReference(ref, it) } }.distinctBy { it.coordinate }
            if (ordered.isEmpty()) continue
            val identifier = event.tags.first { it.firstOrNull() == "d" }[1]
            val title = event.tags.firstOrNull { it.firstOrNull() == "title" }?.getOrNull(1)
                ?.trim()?.takeIf { it.isNotEmpty() } ?: identifier.replace('-', ' ').replace('_', ' ').ifBlank { "Untitled bookshelf" }
            result += CommunityShelf("community:${event.pubkey}:$identifier", title, event.pubkey, ordered,
                allReferences.size > references.size, allReferences)
        }
        return result
    }
    /** Resolve every reference in bounded batches, reporting results incrementally. */
    suspend fun loadAll(shelf: CommunityShelf, onBatch: (List<BookSummary>) -> Unit) {
        val found = shelf.books.associateBy { it.coordinate }.toMutableMap()
        for (batch in shelf.references.chunked(12)) {
            val pending = batch.filter { ref -> found.values.none { matchesReference(ref, it) } }
            if (pending.isNotEmpty()) {
                val api = try { books.getBooksForReferences(pending) }
                    catch (failure: CancellationException) { throw failure }
                    catch (_: Exception) { emptyList() }
                api.filter { book -> pending.any { matchesReference(it, book) } }.forEach { found[it.coordinate] = it }
                val missing = pending.filter { ref -> found.values.none { matchesReference(ref, it) } }
                if (missing.isNotEmpty()) {
                    val fallback = try { books.getMyBooksForReferences(missing) }
                        catch (failure: CancellationException) { throw failure }
                        catch (_: Exception) { emptyList() }
                    fallback.filter { book -> missing.any { matchesReference(it, book) } }.forEach { found[it.coordinate] = it }
                    configuredEventBooks(missing).forEach { found[it.coordinate] = it }
                    val stillMissing = missing.filter { ref -> found.values.none { matchesReference(ref, it) } }
                    hintedBooks(stillMissing).forEach { found[it.coordinate] = it }
                }
            }
            onBatch(found.values.toList())
        }
    }
}

internal fun communityHintCandidates(references: List<BookReference>, followHints: Boolean): List<BookReference> =
    if (followHints) references.filter { !it.relay.isNullOrBlank() && (it.coordinate != null || it.eventId != null) } else emptyList()

internal fun matchesReference(ref: BookReference, book: BookSummary): Boolean =
    if (ref.coordinate != null) ref.coordinate == book.coordinate else ref.eventId?.equals(book.id, ignoreCase = true) == true

data class CommunityShelf(val id: String, val title: String, val pubkey: String,
    val books: List<BookSummary>, val truncated: Boolean, val references: List<BookReference> = emptyList(),
    val authorName: String? = null)

internal fun latestCommunityDirectories(events: List<NostrEvent>): List<NostrEvent> = events
    .filter { event ->
        val identifiers = event.tags.filter { it.firstOrNull() == "d" }
        identifiers.size == 1 && identifiers.single().getOrNull(1)?.let { it != BookshelfDirectoryRules.IDENTIFIER } == true
    }
    .groupBy { event -> event.pubkey.lowercase() to event.tags.first { it.firstOrNull() == "d" }[1] }
    .values.mapNotNull { revisions -> revisions.sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id }).firstOrNull() }
    .sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id })
