package eu.decentnewsroom.bookshelf.data.nostr

import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class NostrSignerSession(
    val pubkey: String,
    val packageName: String,
)

data class DirectoryEventDraft(
    val pubkey: String,
    val createdAt: Long,
    val tags: List<List<String>>,
    val content: String = "",
    val kind: Int = BookKinds.DIRECTORY,
)



/** An unsigned, R1-compatible rating of a kind-30040 publication. */
data class RatingEventDraft(
    val pubkey: String,
    val publicationCoordinate: String,
    val normalizedRating: Double,
    val content: String = "",
    val createdAt: Long,
    val kind: Int = BookKinds.RATING,
    val entityType: String = DEFAULT_ENTITY_TYPE,
    val targetIdOverride: String? = null,
) {
    val targetId: String get() = targetIdOverride ?: "${entityType.trim().ifBlank { DEFAULT_ENTITY_TYPE }}:$publicationCoordinate"
    val publicationAuthorPubkey: String get() = publicationCoordinate.split(':', limit = 3)[1]
    val tags: List<List<String>> get() = listOf(
        listOf("d", targetId), listOf("a", publicationCoordinate), listOf("A", publicationCoordinate),
        listOf("k", BookKinds.PUBLICATION_INDEX.toString()), listOf("p", publicationAuthorPubkey),
        listOf("m", if (targetIdOverride != null) entityType else entityType.trim().ifBlank { DEFAULT_ENTITY_TYPE }),
        listOf("rating", java.math.BigDecimal.valueOf(normalizedRating).stripTrailingZeros().toPlainString()),
    )
    companion object { const val DEFAULT_ENTITY_TYPE = "book" }
}

/** The signer may only add an ID and signature to the pending unsigned rating. */
internal fun RatingEventDraft.requireMatchingSignedPayload(event: NostrEvent) {
    require(event.pubkey == pubkey.lowercase()) { "Signer returned an event for a different public key." }
    require(event.createdAt == createdAt) { "Signer returned an event with a different creation time." }
    require(event.kind == kind) { "Signer returned the wrong event kind." }
    require(event.tags == tags) { "Signer returned an event with different tags." }
    require(event.content == content) { "Signer returned an event with different content." }
}
enum class RelayPublishOutcomeType {
    ACCEPTED,
    REJECTED,
    AUTHENTICATION_REQUIRED,
    AUTHENTICATION_FAILED,
    TRANSPORT_FAILURE,
    PROTOCOL_FAILURE,
}

data class RelayPublishOutcome(
    val relayUrl: String,
    val type: RelayPublishOutcomeType,
    val reason: String? = null,
) {
    /** A duplicate reply confirms storage of the same immutable signed event. */
    internal fun isDurablyAccepted(): Boolean {
        if (type == RelayPublishOutcomeType.ACCEPTED) return true
        if (type != RelayPublishOutcomeType.REJECTED) return false
        val message = reason?.trim()?.lowercase() ?: return false
        return message.startsWith("duplicate") || message.startsWith("already have") || message.startsWith("already exists")
    }
}

data class PublishReport(
    val acceptedRelays: Int,
    val attemptedRelays: Int,
    val eventId: String?,
    val outcomes: List<RelayPublishOutcome> = emptyList(),
) {
    fun failureMessage(): String = outcomes
        .filter { it.type != RelayPublishOutcomeType.ACCEPTED }
        .joinToString(separator = "; ") { outcome ->
            "${outcome.relayUrl}: ${outcome.reason ?: outcome.type.name.lowercase().replace('_', ' ')}"
        }
        .take(MAX_FAILURE_MESSAGE_LENGTH)
        .ifBlank { "No relay accepted the directory update." }

    private companion object { const val MAX_FAILURE_MESSAGE_LENGTH = 500 }
}
data class RelayConfiguration(
    val bootstrap: List<String> = emptyList(),
    val userRead: List<String> = emptyList(),
    val userWrite: List<String> = emptyList(),
)

sealed interface BookshelfSyncState {
    data object NotConfigured : BookshelfSyncState
    data object SignedOut : BookshelfSyncState
    data class Ready(val pubkey: String, val relayCount: Int) : BookshelfSyncState
    // Each operation needs distinct identity for compareAndSet when the same account publishes again.
    class Syncing(val pubkey: String) : BookshelfSyncState
    data class Failed(val message: String) : BookshelfSyncState
}

interface BookshelfRelaySync {
    val state: StateFlow<BookshelfSyncState>
    val activeSession: StateFlow<NostrSignerSession?>
    val pendingNostrAuthSignRequest: StateFlow<PendingNostrAuthSignRequest?>
    val relayConfiguration: RelayConfiguration get() = RelayConfiguration()

    suspend fun signIn(session: NostrSignerSession)

    suspend fun signOut()

    fun completeNostrAuthSignature(requestId: String?, signedEventJson: String)

    fun failPendingNostrAuthSignature(requestId: String?, message: String)

    suspend fun fetchLatestDirectory(pubkey: String): NostrEvent?

    fun buildDirectoryDraft(
        pubkey: String,
        tags: List<List<String>>,
        createdAt: Long = System.currentTimeMillis() / 1_000L,
    ): DirectoryEventDraft

    fun unsignedDirectoryJson(draft: DirectoryEventDraft): String

    fun decodeSignedDirectory(eventJson: String): NostrEvent

    suspend fun publishDirectory(event: NostrEvent): PublishReport

    suspend fun publishToRelay(event: NostrEvent, relayUrl: String): PublishReport


    fun buildRatingDraft(pubkey: String, publicationCoordinate: String, normalizedRating: Double, content: String = "", createdAt: Long = System.currentTimeMillis() / 1_000L, entityType: String = RatingEventDraft.DEFAULT_ENTITY_TYPE, targetId: String? = null): RatingEventDraft
    fun unsignedRatingJson(draft: RatingEventDraft): String
    fun decodeSignedRating(eventJson: String, expectedDraft: RatingEventDraft? = null): NostrEvent
    suspend fun publishRating(event: NostrEvent, publicationAuthorPubkey: String): PublishReport
    suspend fun ratingRelayUrls(event: NostrEvent, publicationAuthorPubkey: String): List<String>
    suspend fun publishRatingToRelays(event: NostrEvent, relayUrls: Collection<String>): PublishReport

    /**
     * Resolves remote NIP-84 destinations. Implementations include configured bootstrap relays,
     * the highlight author's write relays, and, for Nostr chapters only, the chapter signer's
     * read relays. Exclude the local Citrine relay that the outbox publishes separately.
     * Discovery failures are deliberately surfaced so durable delivery remains retryable.
     */
    suspend fun highlightRelayUrls(event: NostrEvent, chapterPublisherPubkey: String?): List<String> = emptyList()

    suspend fun publishHighlightEventToRelays(
        event: NostrEvent,
        relayUrls: Collection<String>,
    ): PublishReport = publishRatingToRelays(event, relayUrls)

    fun setLocalRelayUrl(relayUrl: String?) = Unit
}

class QuartzBookshelfRelaySync(
    private val relayClient: NostrRelayClient,
    private val sessionStore: NostrSignerSessionStore,
    private val authenticator: ExternalSignerNostrRelayAuthenticator,
    private val defaultRelayUrls: List<String>,
) : BookshelfRelaySync {
    private var localRelayUrl: String? = null
    private val _activeSession = MutableStateFlow(sessionStore.load())
    override val activeSession: StateFlow<NostrSignerSession?> = _activeSession.asStateFlow()
    override val pendingNostrAuthSignRequest: StateFlow<PendingNostrAuthSignRequest?> = authenticator.pending
    override val relayConfiguration: RelayConfiguration
        get() = RelayConfiguration(
            bootstrap = relayClient.configuredRelayUrls,
            userRead = relayClient.userReadRelayUrls,
            userWrite = relayClient.userWriteRelayUrls,
        )

    private val _state =
        MutableStateFlow<BookshelfSyncState>(
            _activeSession.value?.let { BookshelfSyncState.Ready(it.pubkey, relayClient.relayUrls.size) }
                ?: BookshelfSyncState.SignedOut,
        )
    override val state: StateFlow<BookshelfSyncState> = _state.asStateFlow()

    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    override suspend fun signIn(session: NostrSignerSession) {
        authenticator.updateSession(session)
        sessionStore.save(session)
        if (!_activeSession.value?.pubkey.equals(session.pubkey, ignoreCase = true)) relayClient.clearUserRelayList()
        _activeSession.value = session
        _state.value = BookshelfSyncState.Ready(session.pubkey, relayClient.relayUrls.size)
        try {
            relayClient.refreshUserRelayList(session.pubkey)
        } catch (_: NostrRelayException) {
            // Bootstrap relays remain usable when NIP-65 discovery is unavailable.
        }
        currentCoroutineContext().ensureActive()
        if (_activeSession.value == session) {
            _state.value = BookshelfSyncState.Ready(session.pubkey, relayClient.relayUrls.size)
        }
    }

    override suspend fun signOut() {
        authenticator.updateSession(null)
        sessionStore.clear()
        relayClient.clearUserRelayList()
        _activeSession.value = null
        _state.value = BookshelfSyncState.SignedOut
    }

    override fun completeNostrAuthSignature(requestId: String?, signedEventJson: String) {
        authenticator.completePending(requestId, signedEventJson)
    }

    override fun failPendingNostrAuthSignature(requestId: String?, message: String) {
        authenticator.failPending(requestId, message)
    }

    override suspend fun fetchLatestDirectory(pubkey: String): NostrEvent? =
        syncDirectory(pubkey, "Could not sync directory.") { relayClient.fetchLatestDirectory(pubkey) }

    /** A cancelled directory operation must not report a failure for the next signer. */
    private suspend fun <T> syncDirectory(
        pubkey: String,
        fallback: String,
        rejection: (T) -> String? = { null },
        operation: suspend () -> T,
    ): T {
        val session = _activeSession.value
        val syncing = BookshelfSyncState.Syncing(pubkey)
        if (session?.pubkey.equals(pubkey, ignoreCase = true)) _state.value = syncing

        fun finish(error: String? = null) {
            if (session == null || _activeSession.value !== session) return
            val completed = if (error == null) BookshelfSyncState.Ready(session.pubkey, relayClient.relayUrls.size)
                else BookshelfSyncState.Failed(error)
            _state.compareAndSet(syncing, completed)
        }

        try {
            val result = operation()
            currentCoroutineContext().ensureActive()
            finish(rejection(result))
            return result
        } catch (cancelled: CancellationException) {
            finish()
            throw cancelled
        } catch (failure: Exception) {
            finish(failure.message ?: fallback)
            throw failure
        }
    }

    override fun buildDirectoryDraft(
        pubkey: String,
        tags: List<List<String>>,
        createdAt: Long,
    ): DirectoryEventDraft {
        val publishedTags = BookshelfDirectoryRules.tagsForPublishing(tags)
        BookshelfDirectoryRules.assertValidDirectory(publishedTags, "")

        return DirectoryEventDraft(
            pubkey = pubkey.lowercase(),
            createdAt = createdAt,
            tags = publishedTags,
        )
    }

    override fun unsignedDirectoryJson(draft: DirectoryEventDraft): String {
        BookshelfDirectoryRules.assertValidDirectory(draft.tags, draft.content)
        return json.encodeToString(
            UnsignedNostrEvent(
                pubkey = draft.pubkey.lowercase(),
                createdAt = draft.createdAt,
                kind = draft.kind,
                tags = draft.tags,
                content = draft.content,
            ),
        )
    }

    override fun decodeSignedDirectory(eventJson: String): NostrEvent {
        val event = json.decodeFromString<NostrEvent>(eventJson)

        require(event.kind == BookKinds.DIRECTORY) { "Signer returned the wrong event kind." }
        BookshelfDirectoryRules.assertValidDirectory(event.tags, event.content)

        NostrEventVerifier.requireVerified(
            event,
            context = NostrEventContext(
                expectedKind = BookKinds.DIRECTORY,
                expectedPubkey = event.pubkey,
                expectedDTag = BookshelfDirectoryRules.IDENTIFIER,
            ),
        )
        return event
    }

    override suspend fun publishDirectory(event: NostrEvent): PublishReport =
        syncDirectory(
            event.pubkey,
            "Could not publish directory.",
            rejection = { report -> report.takeIf { it.acceptedRelays == 0 }?.failureMessage() },
        ) { relayClient.publishDirectory(event) }

    override suspend fun publishToRelay(event: NostrEvent, relayUrl: String): PublishReport =
        relayClient.publishToRelay(event, relayUrl)


    override fun buildRatingDraft(
        pubkey: String,
        publicationCoordinate: String,
        normalizedRating: Double,
        content: String,
        createdAt: Long,
        entityType: String,
        targetId: String?,
    ): RatingEventDraft {
        require(HEX_64.matches(pubkey)) { "Rating author public key is invalid." }
        requireValidRatingCoordinate(publicationCoordinate)
        requireValidRatingEntityType(entityType)
        require(normalizedRating.isFinite() && normalizedRating in 0.0..1.0) { "The R1 rating must be between 0 and 1 inclusive." }
        val normalizedCoordinate = publicationCoordinate.lowercaseCoordinate()
        val targetEntityType = targetId?.let { existingTarget ->
            val namespace = existingTarget.substringBefore(':', missingDelimiterValue = "")
            val coordinate = existingTarget.substringAfter(':', missingDelimiterValue = "")
            require(namespace.isNotBlank()) { "Rating target must include an entity type." }
            requireValidRatingEntityType(namespace)
            requireValidRatingCoordinate(coordinate)
            require(coordinate.lowercaseCoordinate() == normalizedCoordinate) { "Rating target does not match the publication." }
            namespace
        }
        return RatingEventDraft(
            pubkey = pubkey.lowercase(),
            publicationCoordinate = normalizedCoordinate,
            normalizedRating = normalizedRating,
            content = content,
            createdAt = createdAt,
            entityType = targetEntityType ?: entityType.trim().ifBlank { RatingEventDraft.DEFAULT_ENTITY_TYPE },
            targetIdOverride = targetId,
        )
    }

    override fun unsignedRatingJson(draft: RatingEventDraft): String {
        require(draft.kind == BookKinds.RATING) { "Rating draft has the wrong event kind." }
        require(HEX_64.matches(draft.pubkey)) { "Rating author public key is invalid." }
        requireValidRatingCoordinate(draft.publicationCoordinate)
        requireValidRatingEntityType(draft.entityType)
        require(draft.normalizedRating.isFinite() && draft.normalizedRating in 0.0..1.0) { "The R1 rating must be between 0 and 1 inclusive." }
        draft.targetIdOverride?.let { target ->
            require(target.substringBefore(':', missingDelimiterValue = "") == draft.entityType) { "Rating target entity type changed." }
            val coordinate = target.substringAfter(':', missingDelimiterValue = "")
            requireValidRatingCoordinate(coordinate)
            require(coordinate.lowercaseCoordinate() == draft.publicationCoordinate) { "Rating target does not match the publication." }
        }
        return json.encodeToString(UnsignedNostrEvent(
            pubkey = draft.pubkey.lowercase(), createdAt = draft.createdAt, kind = draft.kind,
            tags = draft.tags, content = draft.content,
        ))
    }

    override fun decodeSignedRating(eventJson: String, expectedDraft: RatingEventDraft?): NostrEvent {
        val event = json.decodeFromString<NostrEvent>(eventJson)
        expectedDraft?.let { draft ->
            unsignedRatingJson(draft)
            draft.requireMatchingSignedPayload(event)
        }
        require(event.kind == BookKinds.RATING) { "Signer returned the wrong event kind." }
        val target = event.tags.singleTagValue("d") ?: throw IllegalArgumentException("A rating requires exactly one d tag.")
        val entityType = target.substringBefore(':', missingDelimiterValue = "")
        val coordinate = target.substringAfter(':', missingDelimiterValue = "")
        require(entityType.isNotBlank()) { "Rating target must include an entity type." }
        requireValidRatingEntityType(entityType)
        requireValidRatingCoordinate(coordinate)
        val addressTargets = event.tags.valuesFor("a") + event.tags.valuesFor("A")
        require(addressTargets.map { it.lowercaseCoordinate() }.toSet() == setOf(coordinate.lowercaseCoordinate())) { "A rating requires matching a or A publication-address tags." }
        require(event.tags.valuesFor("k") == listOf(BookKinds.PUBLICATION_INDEX.toString())) { "A rating requires a kind-30040 k tag." }
        require(event.tags.valuesFor("p") == listOf(coordinate.split(':', limit = 3)[1].lowercase())) { "A rating requires the publication author p tag." }
        require(event.tags.valuesFor("m").let { it.size <= 1 && (it.isEmpty() || it.single() == entityType) }) { "The rating m tag conflicts with the rating target." }
        val rating = event.tags.singleTagValue("rating") ?: throw IllegalArgumentException("A rating requires exactly one rating tag.")
        require(parseNormalizedRating(rating) != null) { "The R1 rating must be between 0 and 1 inclusive." }
        NostrEventVerifier.requireVerified(event, context = NostrEventContext(expectedKind = BookKinds.RATING, expectedPubkey = event.pubkey))
        return event
    }

    override suspend fun publishRating(event: NostrEvent, publicationAuthorPubkey: String): PublishReport {
        _state.value = BookshelfSyncState.Syncing(event.pubkey)
        return runCatching { relayClient.publishRating(event, publicationAuthorPubkey) }
            .onSuccess { report -> _state.value = if (report.acceptedRelays > 0) BookshelfSyncState.Ready(event.pubkey, relayClient.relayUrls.size) else BookshelfSyncState.Failed(report.failureMessage()) }
            .onFailure { failure -> _state.value = BookshelfSyncState.Failed(failure.message ?: "Could not publish rating.") }
            .getOrThrow()
    }

    override suspend fun ratingRelayUrls(event: NostrEvent, publicationAuthorPubkey: String): List<String> =
        relayClient.ratingRelayUrls(event, publicationAuthorPubkey, localRelayUrl)

    override suspend fun publishRatingToRelays(event: NostrEvent, relayUrls: Collection<String>): PublishReport =
        relayClient.publishToRelays(event, relayUrls)

    override suspend fun highlightRelayUrls(event: NostrEvent, chapterPublisherPubkey: String?): List<String> =
        relayClient.highlightRelayUrls(event, chapterPublisherPubkey, localRelayUrl)

    override suspend fun publishHighlightEventToRelays(
        event: NostrEvent,
        relayUrls: Collection<String>,
    ): PublishReport = relayClient.publishHighlightEventToRelays(
        event = event,
        relayUrls = relayUrls,
        // The immutable event may still publish anonymously. Do not ask the current signer to
        // authenticate a queued event authored by a different account.
        allowRelayAuthentication = _activeSession.value?.pubkey.equals(event.pubkey, ignoreCase = true),
    )

    override fun setLocalRelayUrl(relayUrl: String?) {
        localRelayUrl = relayUrl
        relayClient.setConfiguredRelayUrls(defaultRelayUrls + listOfNotNull(relayUrl))
        _activeSession.value?.let { session ->
            _state.value = BookshelfSyncState.Ready(session.pubkey, relayClient.relayUrls.size)
        }
    }
    @Serializable
    private data class UnsignedNostrEvent(
        val pubkey: String,
        @SerialName("created_at")
        val createdAt: Long,
        val kind: Int,
        val tags: List<List<String>>,
        val content: String,
    )
    private fun requireValidRatingCoordinate(coordinate: String) {
        val parts = coordinate.split(':', limit = 3)
        require(parts.size == 3 && parts[0] == BookKinds.PUBLICATION_INDEX.toString() && HEX_64.matches(parts[1]) && parts[2].isNotBlank()) { "Rating target must be a kind-30040 publication coordinate." }
    }

    private fun requireValidRatingEntityType(entityType: String) {
        require(':' !in entityType.trim()) { "Rating entity type must not contain a colon." }
    }

    private fun String.lowercaseCoordinate(): String {
        val parts = split(':', limit = 3)
        return "${parts[0]}:${parts[1].lowercase()}:${parts[2]}"
    }

    private fun parseNormalizedRating(value: String): Double? {
        if (!NORMALIZED_RATING.matches(value)) return null
        val decimal = value.toBigDecimalOrNull() ?: return null
        return decimal.takeIf { it >= java.math.BigDecimal.ZERO && it <= java.math.BigDecimal.ONE }?.toDouble()
    }
    private fun List<List<String>>.valuesFor(name: String): List<String> = asSequence().filter { it.getOrNull(0) == name }.mapNotNull { it.getOrNull(1) }.distinct().toList()
    private fun List<List<String>>.singleTagValue(name: String): String? = valuesFor(name).singleOrNull()
    private companion object {
        val HEX_64 = Regex("^[a-f0-9]{64}$", RegexOption.IGNORE_CASE)
        val NORMALIZED_RATING = Regex("^(?:0(?:\\.\\d+)?|1(?:\\.0+)?)$")
    }
}
