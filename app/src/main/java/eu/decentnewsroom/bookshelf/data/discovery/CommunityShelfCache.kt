package eu.decentnewsroom.bookshelf.data.discovery

import android.util.AtomicFile
import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private const val WEEK_SECONDS = 7 * 24 * 60 * 60L

@Serializable
internal data class CommunitySnapshot(
    val routes: List<String>,
    val followHints: Boolean,
    val fullAt: Long,
    val checkedAt: Long,
    val directories: List<NostrEvent>,
    val previews: Map<String, List<BookSummary>>,
    val details: Map<String, List<BookSummary>> = emptyMap(),
) {
    // Use request start time, never an author's potentially future-dated timestamp.
    fun since(now: Long): Long? =
        if (checkedAt in fullAt..now && now - fullAt < WEEK_SECONDS) (checkedAt - 60).coerceAtLeast(0)
        else null

    fun shelves(): List<CommunityShelf> = directories.mapNotNull { event ->
        val books = previews[event.id]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        event.toCommunityShelf(books)
    }
}

internal val NostrEvent.shelfIdentifier: String get() = tags.first { it.firstOrNull() == "d" }[1]

internal fun NostrEvent.toCommunityShelf(books: List<BookSummary>): CommunityShelf {
    val references = BookshelfDirectoryRules.extractBookReferences(tags)
    val identifier = shelfIdentifier
    val title = tags.firstOrNull { it.firstOrNull() == "title" }?.getOrNull(1)
        ?.trim()?.takeIf { it.isNotEmpty() } ?: identifier.replace('-', ' ').replace('_', ' ').ifBlank { "Untitled bookshelf" }
    return CommunityShelf("community:$pubkey:$identifier", title, pubkey, books,
        references.size > PREVIEW_SIZE, references, directory = this)
}

internal fun NostrEvent.sameShelf(other: NostrEvent) =
    pubkey.equals(other.pubkey, ignoreCase = true) && shelfIdentifier == other.shelfIdentifier

internal fun CommunityShelf.orderedBooks(known: List<BookSummary>, limit: Int = references.size): List<BookSummary> {
    val byCoordinate = known.asReversed().associateBy { it.coordinate }
    val byId = known.asReversed().associateBy { it.id.lowercase() }
    return references.take(limit).mapNotNull { ref ->
        if (ref.coordinate != null) byCoordinate[ref.coordinate] else ref.eventId?.let { byId[it.lowercase()] }
    }.distinctBy { it.coordinate }
}

internal fun CommunitySnapshot.withDetail(event: NostrEvent, books: List<BookSummary>): CommunitySnapshot {
    val old = directories.firstOrNull { it.sameShelf(event) } ?: return this
    if (latestCommunityDirectories(listOf(old, event)).first().id != event.id) return this
    val shelf = event.toCommunityShelf(books)
    val ordered = shelf.orderedBooks(books + previews[event.id].orEmpty() + details[old.id].orEmpty())
    return copy(
        directories = latestCommunityDirectories(directories + event),
        previews = previews - old.id + (event.id to shelf.orderedBooks(ordered, PREVIEW_SIZE)),
        details = details - old.id + (event.id to ordered),
    )
}

internal const val PREVIEW_SIZE = 24

internal class CommunityShelfCache(directory: File) {
    private val file = AtomicFile(File(directory, "community-shelves-v1.json"))

    @Synchronized
    fun read(): CommunitySnapshot? = try {
        Json.decodeFromString<CommunitySnapshot>(file.readFully().decodeToString()).also {
            require(it.directories == latestCommunityDirectories(it.directories))
        }
    } catch (_: Exception) { null }

    @Synchronized
    fun saveDetail(routes: List<String>, hints: Boolean, event: NostrEvent, books: List<BookSummary>) {
        val current = read()?.takeIf { it.routes == routes && it.followHints == hints } ?: return
        val updated = current.withDetail(event, books)
        if (updated != current) write(updated)
    }

    @Synchronized
    fun saveHome(snapshot: CommunitySnapshot): CommunitySnapshot {
        // A detail refresh can finish while the Home relay request is in flight.
        val current = read()?.takeIf { it.routes == snapshot.routes && it.followHints == snapshot.followHints }
        var merged = snapshot
        if (current != null) {
            for (event in current.directories) {
                val books = current.details[event.id] ?: continue
                val selected = merged.directories.firstOrNull { it.sameShelf(event) } ?: continue
                if (selected.id !in merged.previews) continue
                val latest = latestCommunityDirectories(listOf(selected, event)).first()
                merged = merged.withDetail(latest, merged.previews[latest.id].orEmpty() + books)
            }
        }
        write(merged)
        return merged
    }

    private fun write(snapshot: CommunitySnapshot) {
        try {
            val bytes = Json.encodeToString(snapshot).encodeToByteArray()
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
            }
        } catch (_: Exception) {
            // Evictable storage is best effort. Keep serving the in-memory results.
        }
    }
}
