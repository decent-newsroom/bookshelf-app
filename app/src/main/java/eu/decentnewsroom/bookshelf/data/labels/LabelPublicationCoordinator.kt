package eu.decentnewsroom.bookshelf.data.labels

/** A new immutable event needs a later second than the earlier signed assignment. */
class LabelPublicationWaitException(val retryAtSeconds: Long) : IllegalStateException("Waiting to publish the label again.")

/** Projects durable assignments and signed events into the next explicit signing request. */
class LabelPublicationCoordinator(private val outbox: LabelOutbox) {
    suspend fun nextDraft(
        pubkey: String?,
        publishingEnabled: Boolean,
        labelsByBook: Map<String, List<String>>,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
        removedRemoteIds: Set<String> = emptySet(),
    ): LabelEventDraft? {
        if (pubkey == null || !publishingEnabled) return null
        val entries = outbox.entries().filter { it.event.pubkey == pubkey.lowercase() }
        val events = entries.map { it.event }
        val deleted = events.filter { it.kind == 5 }.flatMap { event ->
            event.tags.filter { it.firstOrNull() == "e" }.mapNotNull { it.getOrNull(1) }
        }.toSet()
        val active = events.filter { it.kind == 1985 && it.id !in deleted }
        fun key(coordinate: String, label: String) = coordinate to label.trim().lowercase()
        val desired = labelsByBook.flatMap { (coordinate, labels) ->
            labels.map { label -> key(coordinate, label) to label.trim() }
        }.toMap()
        val superseded = entries.filter { it.superseded }.map { it.event.id }.toSet()
        val imported = entries.filter { it.imported }.map { it.event.id }.toSet()
        fun assignment(event: eu.decentnewsroom.bookshelf.domain.NostrEvent): Pair<String, String>? =
            if (event.id in imported) importedLabelAssignment(event)
            else {
                val coordinate = event.tags.firstOrNull { it.firstOrNull() == "a" }?.getOrNull(1)
                val label = event.tags.firstOrNull { it.firstOrNull() == "l" }?.getOrNull(1)
                if (coordinate == null || label == null) null else coordinate to label
            }
        val obsolete = active.filter { event ->
            val pair = assignment(event)
            pair != null && if (event.id in imported) event.id in removedRemoteIds
            else (event.id in superseded || key(pair.first, pair.second) !in desired)
        }
        if (obsolete.isNotEmpty()) return LabelEventFactory.deletion(pubkey, listOf(obsolete.first().id), nowSeconds)
        val present = active.mapNotNull { event ->
            assignment(event)?.let { key(it.first, it.second) }
        }.toSet()
        val missing = desired.entries.firstOrNull { it.key !in present } ?: return null
        val previous = events.filter { event -> event.kind == 1985 && assignment(event)?.let { key(it.first, it.second) == missing.key } == true }
        val latestPrevious = previous.maxOfOrNull { it.createdAt }
        if (latestPrevious != null && latestPrevious >= nowSeconds) throw LabelPublicationWaitException(latestPrevious + 1)
        return LabelEventFactory.create(pubkey, missing.key.first, missing.value, nowSeconds)
    }
}
