package eu.decentnewsroom.bookshelf.data.labels

import eu.decentnewsroom.bookshelf.data.nostr.NostrEventContext
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** An exact event to submit to the external signer. */
data class LabelEventDraft(val pubkey: String, val createdAt: Long, val kind: Int, val tags: List<List<String>>, val content: String = "")

/** Supported interoperable personal assignment; `ugc/read` is reserved for completion. */
internal fun importedLabelAssignment(event: NostrEvent): Pair<String, String>? {
    if (event.kind != 1985 || event.content.isNotEmpty() || event.tags.none { it.getOrNull(0) == "L" && it.getOrNull(1) == "ugc" }) return null
    val labels = event.tags.filter { it.getOrNull(0) == "l" && it.getOrNull(2) == "ugc" }
    val addresses = event.tags.filter { it.getOrNull(0) == "a" && it.getOrNull(1)?.startsWith("30040:") == true }
    val label = labels.singleOrNull()?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("read", true) } ?: return null
    val coordinate = addresses.singleOrNull()?.getOrNull(1) ?: return null
    val normalized = runCatching { LabelEventFactory.create(event.pubkey, coordinate, label, event.createdAt) }.getOrNull() ?: return null
    return normalized.tags[2][1] to label
}

object LabelEventFactory {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val hex = Regex("^[a-f0-9]{64}$", RegexOption.IGNORE_CASE)

    fun create(pubkey: String, coordinate: String, label: String, createdAt: Long = System.currentTimeMillis() / 1000): LabelEventDraft {
        require(hex.matches(pubkey)) { "Invalid label author." }
        require(createdAt >= 0) { "Invalid label creation time." }
        val parts = coordinate.split(':', limit = 3)
        require(parts.size == 3 && parts[0] == "30040" && hex.matches(parts[1]) && parts[2].isNotBlank()) { "A label requires a kind-30040 book coordinate." }
        val name = label.trim()
        require(name.isNotEmpty() && name.toByteArray(Charsets.UTF_8).size <= NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH) { "Invalid label." }
        val address = "30040:${parts[1].lowercase()}:${parts[2]}"
        return LabelEventDraft(pubkey.lowercase(), createdAt, 1985, listOf(listOf("L", "ugc"), listOf("l", name, "ugc"), listOf("a", address)))
    }

    /** NIP-09 deletion targets signed immutable label IDs, not book coordinates. */
    fun deletion(pubkey: String, eventIds: Collection<String>, createdAt: Long = System.currentTimeMillis() / 1000): LabelEventDraft {
        require(hex.matches(pubkey) && createdAt >= 0) { "Invalid deletion author or creation time." }
        val ids = eventIds.map { it.lowercase() }.distinct()
        require(ids.isNotEmpty() && ids.size < NostrEventVerifier.MAX_TAGS && ids.all(hex::matches)) { "Deletion requires signed label event IDs." }
        return LabelEventDraft(pubkey.lowercase(), createdAt, 5, ids.map { listOf("e", it) } + listOf(listOf("k", "1985")))
    }

    fun unsignedJson(draft: LabelEventDraft): String {
        validateDraft(draft)
        return json.encodeToString(Unsigned(draft.pubkey, draft.createdAt, draft.kind, draft.tags, draft.content))
    }

    fun decodeSigned(eventJson: String, draft: LabelEventDraft): NostrEvent {
        validateDraft(draft)
        val event = json.decodeFromString<NostrEvent>(eventJson)
        require(event.pubkey == draft.pubkey && event.createdAt == draft.createdAt && event.kind == draft.kind && event.tags == draft.tags && event.content == draft.content) { "Signer returned a different label event." }
        NostrEventVerifier.requireVerified(event, context = NostrEventContext(expectedKind = draft.kind, expectedPubkey = draft.pubkey))
        return event
    }

    private fun validateDraft(draft: LabelEventDraft) {
        require(draft.content.isEmpty()) { "Label events must have empty content." }
        val rebuilt = when (draft.kind) {
            1985 -> {
                require(draft.tags.size == 3 && draft.tags[0] == listOf("L", "ugc") && draft.tags[1].size == 3 && draft.tags[1][0] == "l" && draft.tags[1][2] == "ugc" && draft.tags[2].size == 2 && draft.tags[2][0] == "a") { "Invalid label tags." }
                create(draft.pubkey, draft.tags[2][1], draft.tags[1][1], draft.createdAt)
            }
            5 -> {
                require(draft.tags.size >= 2 && draft.tags.last() == listOf("k", "1985") && draft.tags.dropLast(1).all { it.size == 2 && it[0] == "e" }) { "Invalid deletion tags." }
                deletion(draft.pubkey, draft.tags.dropLast(1).map { it[1] }, draft.createdAt)
            }
            else -> throw IllegalArgumentException("Invalid label event kind.")
        }
        require(draft == rebuilt) { "Label event is not normalized." }
    }

    @Serializable private data class Unsigned(val pubkey: String, @SerialName("created_at") val createdAt: Long, val kind: Int, val tags: List<List<String>>, val content: String)
}
