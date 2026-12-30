package eu.decentnewsroom.bookshelf.data.bookshelf

import android.content.Context
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventContext
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import eu.decentnewsroom.bookshelf.data.labels.importedLabelAssignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Durable personal labels, separate from publisher metadata and disposable caches. */
class PersonalLabelStore private constructor(private val file: File) {
    constructor(context: Context) : this(File(File(context.applicationContext.filesDir, "bookshelf"), "personal-labels-v1.json"))
    internal constructor(root: File, directory: String = "bookshelf") : this(File(File(root, directory), "personal-labels-v1.json"))

    private val mutex = Mutex()
    private var failure: String? = null
    private var disk = try {
        if (file.exists()) json.decodeFromString<Disk>(file.readText(Charsets.UTF_8)).also {
            require(it.version == 1) { "Unsupported personal label storage version." }
        } else Disk()
    } catch (e: Exception) {
        failure = "Could not read personal labels. The original data was preserved."
        Disk()
    }
    private var owner = GUEST
    private val _state = MutableStateFlow(current())
    val state: StateFlow<PersonalLabelState> = _state.asStateFlow()

    suspend fun setOwner(pubkey: String?) = mutex.withLock {
        owner = pubkey?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: GUEST
        _state.value = current()
    }

    /** Replace a book's assignments, keeping the first spelling of each distinct label. */
    suspend fun setLabels(coordinate: String, labels: Collection<String>, expectedOwner: String = owner) = withContext(Dispatchers.IO) {
        require(coordinate.isNotBlank()) { "A book coordinate is required." }
        mutex.withLock {
            check(owner == expectedOwner) { "Account changed while editing labels." }
            check(failure == null) { failure ?: "Could not read personal labels." }
            val normalized = labels.map(String::trim).filter(String::isNotEmpty).distinctBy { it.lowercase() }
            val previous = disk.accounts[owner].orEmpty()
            val visible = current().labelsByBook[coordinate].orEmpty()
            val selected = normalized.map { it.lowercase() }.toSet()
            val existing = visible.map { it.lowercase() }.toSet()
            val local = previous[coordinate].orEmpty().filter { it.lowercase() in selected } +
                normalized.filter { it.lowercase() !in existing }
            val next = if (local.isEmpty()) previous - coordinate else previous + (coordinate to local)
            val metadata = disk.imports[owner] ?: ImportedState()
            val removed = visible.filter { it.lowercase() !in selected }.map { it.lowercase() }.toSet()
            val hidden = metadata.hidden + liveRemote(metadata).filter { (event, assignment) ->
                assignment.first == coordinate && assignment.second.lowercase() in removed
            }.map { it.first.id }
            val changed = (visible.map { it.lowercase() }.toSet() union selected) - (visible.map { it.lowercase() }.toSet() intersect selected)
            val revision = if (changed.isEmpty()) metadata.revision else metadata.revision + 1
            val edits = metadata.edits + changed.associate { key(coordinate, it) to revision }
            val removedKeys = (metadata.removedKeys + removed.associate { key(coordinate, it) to System.currentTimeMillis() / 1000 }) -
                normalized.filter { it.lowercase() !in existing }.map { key(coordinate, it) }.toSet()
            val updated = disk.copy(accounts = disk.accounts + (owner to next), imports = disk.imports + (owner to metadata.copy(hidden = hidden, removedKeys = removedKeys, edits = edits, revision = revision)))
            write(updated)
            disk = updated
            _state.value = current()
        }
    }

    /** Persist the two-store import barrier before recording remote facts in the outbox. */
    suspend fun beginRemoteImport(expectedOwner: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(owner == expectedOwner && owner != GUEST) { "Account changed while importing labels." }
            check(failure == null) { failure ?: "Could not read personal labels." }
            val metadata = disk.imports[owner] ?: ImportedState()
            if (!metadata.importPending) {
                val updated = disk.copy(imports = disk.imports + (owner to metadata.copy(importPending = true)))
                write(updated); disk = updated; _state.value = current()
            }
        }
    }

    /** Merge only verified positive facts. Absence, partial reads, and offline operation never erase facts. */
    suspend fun mergeRemoteEvents(expectedOwner: String, events: List<NostrEvent>, startedRevision: Long, localEvents: List<NostrEvent> = emptyList()) = withContext(Dispatchers.IO) {
        require(expectedOwner != GUEST && expectedOwner.isNotBlank())
        events.forEach { event ->
            require(event.pubkey == expectedOwner && event.kind in setOf(1985, 5))
            NostrEventVerifier.requireVerified(event, context = NostrEventContext(expectedKind = event.kind, expectedPubkey = expectedOwner))
        }
        mutex.withLock {
            check(owner == expectedOwner) { "Account changed while importing labels." }
            check(failure == null) { failure ?: "Could not read personal labels." }
            val metadata = disk.imports[owner] ?: ImportedState()
            val accepted = events.filter { it.kind == 5 || labelAssignment(it) != null }
            val hiddenNew = accepted.mapNotNull { event ->
                val assignment = labelAssignment(event) ?: return@mapNotNull null
                val cutoff = metadata.removedKeys[key(assignment.first, assignment.second)]
                if (cutoff != null && event.createdAt <= cutoff) event.id else null
            }
            val updatedMeta = metadata.copy(events = metadata.events + accepted.associateBy { it.id }, hidden = metadata.hidden + hiddenNew, importPending = false)
            val deleted = deletedIds(updatedMeta)
            val live = liveRemote(updatedMeta).map { key(it.second.first, it.second.second) }.toSet()
            var local = disk.accounts[owner].orEmpty()
            // A deletion targeting this device's published event can clear its unchanged local assignment.
            // Edits made after the read began, or after the publication baseline, always win.
            for (event in localEvents.filter { it.kind == 1985 && it.id in deleted }) {
                val assignment = labelAssignment(event) ?: continue
                val assignmentKey = key(assignment.first, assignment.second)
                val edit = metadata.edits[assignmentKey] ?: 0L
                val baseline = metadata.publishedAtRevision[event.id] ?: if (edit == 0L) 0L else continue
                if (edit > startedRevision || edit > baseline || assignmentKey in live) continue
                val remaining = local[assignment.first].orEmpty().filterNot { it.equals(assignment.second, true) }
                local = if (remaining.isEmpty()) local - assignment.first else local + (assignment.first to remaining)
            }
            val updated = disk.copy(accounts = disk.accounts + (owner to local), imports = disk.imports + (owner to updatedMeta))
            write(updated); disk = updated; _state.value = current()
        }
    }

    /** Associate an accepted local signing operation with the exact current edit revision. */
    suspend fun markPublished(event: NostrEvent, expectedOwner: String, expectedRevision: Long) = withContext(Dispatchers.IO) {
        val assignment = labelAssignment(event) ?: return@withContext
        mutex.withLock {
            check(owner == expectedOwner && event.pubkey == expectedOwner)
            check(failure == null) { failure ?: "Could not read personal labels." }
            val metadata = disk.imports[owner] ?: ImportedState()
            val revision = metadata.edits[key(assignment.first, assignment.second)] ?: 0L
            if (revision > expectedRevision) return@withLock
            val updated = disk.copy(imports = disk.imports + (owner to metadata.copy(publishedAtRevision = metadata.publishedAtRevision + (event.id to revision))))
            write(updated); disk = updated; _state.value = current()
        }
    }

    private fun current(): PersonalLabelState {
        val metadata = disk.imports[owner] ?: ImportedState()
        val books = disk.accounts[owner].orEmpty().toMutableMap()
        liveRemote(metadata).forEach { (_, assignment) ->
            val labels = books[assignment.first].orEmpty()
            if (labels.none { it.equals(assignment.second, true) }) books[assignment.first] = labels + assignment.second
        }
        return PersonalLabelState(owner = owner, labelsByBook = books, error = failure, revision = metadata.revision, importPending = metadata.importPending,
            removedRemoteIds = metadata.hidden - deletedIds(metadata))
    }

    private fun deletedIds(metadata: ImportedState) = metadata.events.values.filter { it.kind == 5 }.flatMap { event ->
        event.tags.filter { it.firstOrNull() == "e" }.mapNotNull { it.getOrNull(1) }
    }.toSet()
    private fun liveRemote(metadata: ImportedState): List<Pair<NostrEvent, Pair<String, String>>> {
        val deleted = deletedIds(metadata) + metadata.hidden
        return metadata.events.values.mapNotNull { event ->
            if (event.id in deleted) null else labelAssignment(event)?.let { event to it }
        }
    }
    private fun labelAssignment(event: NostrEvent): Pair<String, String>? = importedLabelAssignment(event)
    private fun key(coordinate: String, label: String) = "$coordinate\u0000${label.trim().lowercase()}"

    private fun write(value: Disk) {
        val directory = requireNotNull(file.parentFile)
        check(directory.exists() || directory.mkdirs()) { "Could not create personal label storage." }
        val temporary = File(directory, file.name + ".tmp")
        try {
            temporary.outputStream().use { stream ->
                stream.write(json.encodeToString(Disk.serializer(), value).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            runCatching { Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) }
                .recoverCatching { Files.move(temporary.toPath(), file.toPath(), REPLACE_EXISTING) }
                .getOrThrow()
        } catch (failure: Exception) {
            temporary.delete()
            throw IllegalStateException("Could not save personal labels.", failure)
        }
    }

    @Serializable private data class ImportedState(val events: Map<String, NostrEvent> = emptyMap(), val hidden: Set<String> = emptySet(), val removedKeys: Map<String, Long> = emptyMap(), val edits: Map<String, Long> = emptyMap(), val publishedAtRevision: Map<String, Long> = emptyMap(), val revision: Long = 0, val importPending: Boolean = false)
    @Serializable private data class Disk(val version: Int = 1, val accounts: Map<String, Map<String, List<String>>> = emptyMap(), val imports: Map<String, ImportedState> = emptyMap())
    private companion object {
        const val GUEST = "guest"
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    }
}

data class PersonalLabelState(
    val owner: String = "guest",
    val labelsByBook: Map<String, List<String>> = emptyMap(),
    val error: String? = null,
    val revision: Long = 0,
    val importPending: Boolean = false,
    val removedRemoteIds: Set<String> = emptySet(),
) {
    /** Use the same ownership and recovery gate before preparing, prompting and delivering. */
    internal fun allowsPublication(signerPubkey: String?, readingOwner: String?, enabled: Boolean): Boolean =
        enabled && owner != "guest" && !signerPubkey.isNullOrBlank() &&
            owner.equals(signerPubkey, ignoreCase = true) && owner.equals(readingOwner, ignoreCase = true) &&
            error == null && !importPending
}
