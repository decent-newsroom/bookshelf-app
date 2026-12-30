package eu.decentnewsroom.bookshelf.data.discovery

import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.data.mercury.MercuryBookRepository
import eu.decentnewsroom.bookshelf.data.nostr.CommunityShelfRelaySource
import eu.decentnewsroom.bookshelf.data.nostr.normalizeSecureRelayUrl
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.domain.BookReference
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Public discovery never changes the user's own collection. */
class CommunityShelfRepository(
    private val relay: CommunityShelfRelaySource,
    private val books: MercuryBookRepository,
    cacheDir: File,
    private val followRelayHints: () -> Boolean = { true },
) {
    private val cache = CommunityShelfCache(cacheDir)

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

    internal suspend fun load(
        online: Boolean,
        onCached: suspend (List<CommunityShelf>) -> Unit,
    ): CommunityLoad = withContext(Dispatchers.IO) {
        // NIP-65 routes can arrive after Home starts. Scope public previews to stable bootstrap settings.
        val routes = relay.configuredRelayUrls.sorted()
        val hints = followRelayHints()
        val cached = cache.read()?.takeIf { it.routes == routes && it.followHints == hints }
        val previous = cached?.shelves().orEmpty()
        if (!online) return@withContext CommunityLoad(previous, emptySet())
        if (previous.isNotEmpty()) onCached(previous)

        val now = System.currentTimeMillis() / 1000
        val since = cached?.since(now)
        val incoming = relay.fetchCommunityDirectories(since)
        val updates = latestCommunityDirectories(incoming)
        val retryMissing = since != null && cached.previews.values.any { it.isEmpty() }
        if (updates.isEmpty() && !retryMissing) return@withContext CommunityLoad(previous, emptySet())

        val snapshot = refreshCommunitySnapshot(cached, routes, hints, now, updates, ::resolvePreview)
        currentCoroutineContext().ensureActive()
        if (snapshot.shelves().isEmpty() && snapshot.previews.isNotEmpty()) {
            return@withContext CommunityLoad(previous, emptySet())
        }
        val shelves = if (routes == relay.configuredRelayUrls.sorted() && hints == followRelayHints()) {
            cache.saveHome(snapshot).shelves()
        } else snapshot.shelves()
        val knownAuthors = if (since == null) emptySet() else previous.map { it.pubkey }.toSet()
        CommunityLoad(shelves, shelves.map { it.pubkey }.toSet() - knownAuthors)
    }

    private suspend fun resolvePreview(references: List<BookReference>): List<BookSummary> {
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
        } catch (failure: CancellationException) { throw failure } catch (_: Exception) { return emptyList() }
        return references.mapNotNull { ref -> resolved.firstOrNull { matchesReference(ref, it) } }.distinctBy { it.coordinate }
    }

    internal suspend fun browse(
        initial: CommunityShelf,
        online: Boolean,
        onUpdate: suspend (CommunityShelf) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val original = initial.directory ?: return@withContext
        val routes = relay.configuredRelayUrls.sorted()
        val hints = followRelayHints()
        val cached = cache.read()?.takeIf { it.routes == routes && it.followHints == hints }
        val stored = cached?.directories?.firstOrNull { it.sameShelf(original) }
        val local = latestCommunityDirectories(listOfNotNull(original, stored)).first()
        val known = cached?.previews?.get(local.id).orEmpty() + initial.books + cached?.details?.get(local.id).orEmpty()
        var shelf = local.toCommunityShelf(emptyList())
        shelf = shelf.copy(books = shelf.orderedBooks(known))
        onUpdate(shelf)
        if (!online) return@withContext

        val updates = try {
            relay.fetchCommunityShelf(local.pubkey, local.shelfIdentifier)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            emptyList()
        }
        val latest = latestCommunityDirectories(updates + local).first { it.sameShelf(local) }
        suspend fun persist() {
            currentCoroutineContext().ensureActive()
            if (routes == relay.configuredRelayUrls.sorted() && hints == followRelayHints()) {
                cache.saveDetail(routes, hints, latest, shelf.books)
            }
        }
        if (latest.id != local.id) {
            val revised = latest.toCommunityShelf(emptyList())
            shelf = revised.copy(books = revised.orderedBooks(shelf.books))
            onUpdate(shelf)
            persist()
        }
        loadAll(shelf) { books ->
            shelf = shelf.copy(books = books)
            onUpdate(shelf)
        }
        persist()
    }

    /** Resolve every reference in bounded batches, reporting results incrementally. */
    private suspend fun loadAll(shelf: CommunityShelf, onBatch: suspend (List<BookSummary>) -> Unit) {
        val found = shelf.books.associateBy { it.coordinate }.toMutableMap()
        for (batch in shelf.references.chunked(12)) {
            val pending = batch.filter { ref -> found.values.none { matchesReference(ref, it) } }
            if (pending.isNotEmpty()) {
                val api = try {
                    books.getBooksForReferences(pending)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    emptyList()
                }
                api.filter { book -> pending.any { matchesReference(it, book) } }.forEach { found[it.coordinate] = it }
                val missing = pending.filter { ref -> found.values.none { matchesReference(ref, it) } }
                if (missing.isNotEmpty()) {
                    val fallback = try {
                        books.getMyBooksForReferences(missing)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        emptyList()
                    }
                    fallback.filter { book -> missing.any { matchesReference(it, book) } }.forEach { found[it.coordinate] = it }
                    configuredEventBooks(missing).forEach { found[it.coordinate] = it }
                    val stillMissing = missing.filter { ref -> found.values.none { matchesReference(ref, it) } }
                    hintedBooks(stillMissing).forEach { found[it.coordinate] = it }
                }
                onBatch(found.values.toList())
            }
        }
    }
}

internal fun communityHintCandidates(references: List<BookReference>, followHints: Boolean): List<BookReference> =
    if (followHints) references.filter { !it.relay.isNullOrBlank() && (it.coordinate != null || it.eventId != null) } else emptyList()

internal fun matchesReference(ref: BookReference, book: BookSummary): Boolean =
    if (ref.coordinate != null) ref.coordinate == book.coordinate else ref.eventId?.equals(book.id, ignoreCase = true) == true

data class CommunityShelf(val id: String, val title: String, val pubkey: String,
    val books: List<BookSummary>, val truncated: Boolean, val references: List<BookReference> = emptyList(),
    val authorName: String? = null, val directory: NostrEvent? = null)

internal fun latestCommunityDirectories(events: List<NostrEvent>): List<NostrEvent> = events
    .filter { event ->
        val identifiers = event.tags.filter { it.firstOrNull() == "d" }
        identifiers.size == 1 && identifiers.single().getOrNull(1)?.let { it != BookshelfDirectoryRules.IDENTIFIER } == true
    }
    .groupBy { event -> event.pubkey.lowercase() to event.tags.first { it.firstOrNull() == "d" }[1] }
    .values.mapNotNull { revisions -> revisions.sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id }).firstOrNull() }
    .sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id })

internal data class CommunityLoad(val shelves: List<CommunityShelf>, val refreshAuthors: Set<String>)

internal suspend fun refreshCommunitySnapshot(
    cached: CommunitySnapshot?,
    routes: List<String>,
    hints: Boolean,
    now: Long,
    incoming: List<NostrEvent>,
    resolve: suspend (List<BookReference>) -> List<BookSummary>,
): CommunitySnapshot {
    val base = cached?.takeIf { it.since(now) != null }
    // Merge before dropping empty shelves so an emptied revision supersedes its preview.
    val directories = latestCommunityDirectories(base?.directories.orEmpty() + incoming).take(100)
    val previews = mutableMapOf<String, List<BookSummary>>()
    for (event in directories) {
        val refs = BookshelfDirectoryRules.extractBookReferences(event.tags).take(PREVIEW_SIZE)
        if (refs.isEmpty()) continue
        val books = base?.previews?.get(event.id)?.takeIf { it.isNotEmpty() } ?: resolve(refs).ifEmpty {
            cached?.previews?.get(event.id).orEmpty()
        }
        previews[event.id] = books
        if (previews.size == 8) break
    }
    val checkedAt = if (incoming.isEmpty() && base != null) base.checkedAt else now
    return CommunitySnapshot(routes, hints, base?.fullAt ?: now, checkedAt, directories, previews)
}
