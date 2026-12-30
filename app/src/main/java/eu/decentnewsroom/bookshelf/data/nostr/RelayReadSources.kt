package eu.decentnewsroom.bookshelf.data.nostr

import eu.decentnewsroom.bookshelf.domain.NostrEvent

/** Public profile lookups use verified kind 0 events without changing the signer's routes. */
fun interface ProfileRelaySource {
    suspend fun fetchLatestProfile(pubkey: String): NostrEvent?
}

/** Verified rating events for a publication or the discovery feed. */
interface RatingRelaySource {
    suspend fun fetchRatings(publicationCoordinates: List<String>): List<NostrEvent>
    suspend fun fetchRecentRatings(limit: Int = 1_000): List<NostrEvent>
}

/** Public directories and their verified publication indexes. */
interface CommunityShelfRelaySource {
    /** Bootstrap settings identify the cache across changes to discovered NIP-65 routes. */
    val configuredRelayUrls: List<String>

    suspend fun fetchCommunityDirectories(since: Long? = null): List<NostrEvent>
    suspend fun fetchCommunityShelf(pubkey: String, identifier: String): List<NostrEvent>

    suspend fun fetchPublicationIndexes(
        coordinates: List<String>,
        relayHints: List<String> = emptyList(),
        onlyHintedRelays: Boolean = false,
    ): List<NostrEvent>

    suspend fun fetchPublicationEventsByIds(
        ids: List<String>,
        relayHints: List<String> = emptyList(),
        onlyHintedRelays: Boolean = false,
    ): List<NostrEvent>
}
