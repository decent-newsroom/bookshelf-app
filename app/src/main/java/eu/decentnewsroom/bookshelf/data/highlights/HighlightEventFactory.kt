package eu.decentnewsroom.bookshelf.data.highlights

import eu.decentnewsroom.bookshelf.data.nostr.NostrEventContext
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI

/** The exact unsigned input submitted to an external signer for a NIP-84 highlight. */
data class HighlightEventDraft(
    val pubkey: String,
    val createdAt: Long,
    val tags: List<List<String>>,
    val content: String,
    val kind: Int = BookKinds.HIGHLIGHT,
)

/** Builds and validates signed NIP-84 highlights for signed Nostr chapters and external EPUB citations. */
object HighlightEventFactory {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val hex64 = Regex("^[a-f0-9]{64}$", RegexOption.IGNORE_CASE)
    private val urlPattern = Regex("https?://[^\\s<>()\\[\\]\\\"']+", RegexOption.IGNORE_CASE)
    private val trackerParameters = setOf("fbclid", "gclid", "dclid", "mc_cid", "mc_eid", "ref", "ref_", "source")

    fun create(
        pubkey: String,
        bookCoordinate: String,
        chapter: NostrEvent,
        quote: String,
        context: String? = null,
        comment: String? = null,
        createdAt: Long = System.currentTimeMillis() / 1_000L,
    ): HighlightEventDraft {
        require(hex64.matches(pubkey)) { "Highlight author public key is invalid." }
        NostrEventVerifier.requireVerified(
            chapter,
            context = NostrEventContext(expectedKind = BookKinds.PUBLICATION_CONTENT),
        )
        val identifier = chapter.tags.firstNotNullOfOrNull { tag ->
            tag.getOrNull(1)?.takeIf { tag.getOrNull(0) == "d" && it.isNotBlank() }
        } ?: throw IllegalArgumentException("A highlighted chapter requires a d tag.")
        require(hex64.matches(chapter.pubkey)) { "Highlighted chapter publisher public key is invalid." }
        require(hex64.matches(chapter.id)) { "Highlighted chapter event ID is invalid." }
        val bookCoordinateParts = requireAddressCoordinate(
            coordinate = bookCoordinate,
            expectedKind = BookKinds.PUBLICATION_INDEX,
            label = "Highlight book index",
        )
        val normalizedBookCoordinate = "${BookKinds.PUBLICATION_INDEX}:${bookCoordinateParts[1].lowercase()}:${bookCoordinateParts[2]}"

        val sourceCoordinate = "${BookKinds.PUBLICATION_CONTENT}:${chapter.pubkey.lowercase()}:$identifier"
        val tags = buildList {
            add(listOf("A", normalizedBookCoordinate))
            add(listOf("K", BookKinds.PUBLICATION_INDEX.toString()))
            add(listOf("P", bookCoordinateParts[1].lowercase()))
            add(listOf("a", sourceCoordinate))
            add(listOf("k", BookKinds.PUBLICATION_CONTENT.toString()))
            add(listOf("e", chapter.id.lowercase()))
            // A chapter signer is the publisher of this source event, not necessarily its literary author.
            add(listOf("p", chapter.pubkey.lowercase(), "", "publisher"))
            chapterSourceUrl(chapter)?.let { add(listOf("r", it, "source")) }
            addAnnotation(context, comment)
        }
        return HighlightEventDraft(
            pubkey = pubkey.lowercase(),
            createdAt = createdAt,
            tags = tags,
            content = quote,
        )
    }

    internal fun createEpub(
        pubkey: String,
        source: EpubHighlightSource,
        quote: String,
        context: String? = null,
        comment: String? = null,
        createdAt: Long = System.currentTimeMillis() / 1_000L,
    ): HighlightEventDraft {
        require(hex64.matches(pubkey)) { "Highlight author public key is invalid." }
        require(quote.isNotBlank() && quote.length <= 16_384) { "Invalid EPUB highlight text." }
        return HighlightEventDraft(pubkey.lowercase(), createdAt, epubTags(source.metadata.withoutQuote(quote), context, comment), quote)
    }

    private fun epubTags(citation: EpubCitation, context: String?, comment: String?) = buildList {
        addAll(citation.tags())
        addAnnotation(context, comment)
    }

    private fun MutableList<List<String>>.addAnnotation(context: String?, comment: String?) {
        val normalizedContext = context?.takeIf { it.isNotBlank() }
        val normalizedComment = comment?.takeIf { it.isNotBlank() }
        requireTagLength(normalizedContext, "Highlight context")
        requireTagLength(normalizedComment, "Highlight comment")
        normalizedContext?.let { add(listOf("context", it)) }
        normalizedComment?.let { value ->
            add(listOf("comment", value))
            commentUrls(value).forEach { add(listOf("r", it, "mention")) }
        }
    }

    fun unsignedJson(draft: HighlightEventDraft): String {
        require(draft.kind == BookKinds.HIGHLIGHT) { "Highlight draft has the wrong event kind." }
        require(hex64.matches(draft.pubkey)) { "Highlight author public key is invalid." }
        require(draft.createdAt >= 0) { "Highlight creation time is invalid." }
        validateTags(draft.tags)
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

    /** Rejects signatures for a different draft, even where the event is otherwise authentic. */
    fun decodeSigned(eventJson: String, draft: HighlightEventDraft): NostrEvent {
        val event = json.decodeFromString<NostrEvent>(eventJson)
        require(event.pubkey == draft.pubkey.lowercase()) { "Signer returned an event for a different public key." }
        require(event.createdAt == draft.createdAt) { "Signer returned an event with a different creation time." }
        require(event.kind == draft.kind && event.kind == BookKinds.HIGHLIGHT) { "Signer returned the wrong event kind." }
        require(event.tags == draft.tags) { "Signer returned an event with different tags." }
        require(event.content == draft.content) { "Signer returned an event with different content." }
        validateTags(event.tags)
        NostrEventVerifier.requireVerified(
            event,
            context = NostrEventContext(expectedKind = BookKinds.HIGHLIGHT, expectedPubkey = draft.pubkey),
        )
        return event
    }

    /** Authenticity is verified separately by the signer boundary and the durable outbox. */
    internal fun requireEpubHighlight(event: NostrEvent, retry: Boolean = false) {
        require(event.kind == BookKinds.HIGHLIGHT && event.content.isNotBlank() && event.content.length <= 16_384)
        validateEpubTags(event.tags, retry)
    }

    private fun validateTags(tags: List<List<String>>) {
        if (EPUB_MIME_LABEL in tags) {
            validateEpubTags(tags)
        } else {
            validateChapter(tags)
            validateAnnotation(tags)
        }
    }

    private fun validateEpubTags(tags: List<List<String>>, retry: Boolean = false) {
        // Only URLs extracted from the comment can be mentions, never additional sources.
        fun value(key: String) = tags.firstOrNull { it.firstOrNull() == key }?.getOrNull(1)
        val annotation = buildList<List<String>> { addAnnotation(value("context"), value("comment")) }
        require(tags.takeLast(annotation.size) == annotation) { "Invalid EPUB highlight annotation." }
        val sources = tags.dropLast(annotation.size)
        if (retry && sources.firstOrNull() == listOf("m", EPUB_MEDIA_TYPE)) {
            requireLegacyEpubSource(sources)
            return
        }
        val text = sources.firstOrNull()?.getOrNull(1).orEmpty()
        val url = sources.getOrNull(1)?.takeIf { it.firstOrNull() == "r" }?.getOrNull(1)
        val isbn = value("i")?.removePrefix("isbn:")
        val language = sources.firstOrNull {
            it.firstOrNull() == "l" && it.getOrNull(2) == BookSummary.LANGUAGE_LABEL_NAMESPACE
        }?.getOrNull(1).orEmpty()
        require(sources == EpubCitation.referenceTags(text, url, isbn, language)) { "Invalid EPUB highlight citation." }
    }

    private fun validateChapter(tags: List<List<String>>) {
        val rootAddresses = tags.filter { it.getOrNull(0) == "A" }
        require(rootAddresses.size == 1) { "A highlight requires exactly one book-index root address tag." }
        val rootCoordinateParts = requireAddressCoordinate(
            coordinate = rootAddresses.single().getOrNull(1).orEmpty(),
            expectedKind = BookKinds.PUBLICATION_INDEX,
            label = "Highlight root address",
        )
        val rootKinds = tags.filter { it.getOrNull(0) == "K" }
        require(rootKinds.size == 1 && rootKinds.single().getOrNull(1) == BookKinds.PUBLICATION_INDEX.toString()) {
            "A highlight requires a kind-30040 root kind tag."
        }
        val rootAuthors = tags.filter { it.getOrNull(0) == "P" }
        require(rootAuthors.size == 1 && rootAuthors.single().getOrNull(1).equals(rootCoordinateParts[1], ignoreCase = true)) {
            "A highlight requires the book-index author root tag."
        }

        val address = tags.filter { it.getOrNull(0) == "a" }
        require(address.size == 1) { "A highlight requires exactly one chapter address tag." }
        val chapterCoordinateParts = requireAddressCoordinate(
            coordinate = address.single().getOrNull(1).orEmpty(),
            expectedKind = BookKinds.PUBLICATION_CONTENT,
            label = "Highlight chapter address",
        )
        val chapterKinds = tags.filter { it.getOrNull(0) == "k" }
        require(chapterKinds.size == 1 && chapterKinds.single().getOrNull(1) == BookKinds.PUBLICATION_CONTENT.toString()) {
            "A highlight requires a kind-30041 chapter kind tag."
        }

        val events = tags.filter { it.getOrNull(0) == "e" }
        require(events.size == 1 && hex64.matches(events.single().getOrNull(1).orEmpty())) {
            "A highlight requires exactly one chapter event tag."
        }
        val publisherTags = tags.filter { it.getOrNull(0) == "p" && it.getOrNull(3) == "publisher" }
        require(
            publisherTags.size == 1 &&
                publisherTags.single().getOrNull(1).equals(chapterCoordinateParts[1], ignoreCase = true),
        ) { "A highlight requires the chapter publisher tag." }
        tags.filter { it.getOrNull(0) == "p" }.forEach { tag ->
            require(hex64.matches(tag.getOrNull(1).orEmpty())) { "Highlight public-key tag is invalid." }
            require(tag.getOrNull(3) == "publisher" || tag.getOrNull(3) == "mention") {
                "Highlight public-key tags require publisher or mention roles."
            }
        }
    }

    private fun validateAnnotation(tags: List<List<String>>) {
        val urls = tags.filter { it.getOrNull(0) == "r" }
        require(urls.count { it.getOrNull(2) == "source" } <= 1) { "A highlight has too many source URL tags." }
        urls.forEach { tag ->
            when (tag.getOrNull(2)) {
                "source" -> require(cleanSourceUrl(tag.getOrNull(1)) == tag.getOrNull(1)) {
                    "Highlight source URL tags must be normalized."
                }
                "mention" -> require(validMentionUrl(tag.getOrNull(1))) {
                    "Highlight URL mention is invalid."
                }
                else -> throw IllegalArgumentException("Highlight URL tags require a source or mention marker.")
            }
        }
        val contexts = tags.filter { it.getOrNull(0) == "context" }
        require(contexts.size <= 1) { "A highlight has too many context tags." }
        contexts.singleOrNull()?.getOrNull(1)?.let { requireTagLength(it, "Highlight context") }
        val comments = tags.filter { it.getOrNull(0) == "comment" }
        require(comments.size <= 1) { "A highlight has too many comment tags." }
        comments.singleOrNull()?.getOrNull(1)?.let { requireTagLength(it, "Highlight comment") }
    }

    private fun requireAddressCoordinate(
        coordinate: String,
        expectedKind: Int,
        label: String,
    ): List<String> {
        val parts = coordinate.split(':', limit = 3)
        require(
            parts.size == 3 &&
                parts[0] == expectedKind.toString() &&
                hex64.matches(parts[1]) &&
                parts[2].isNotBlank(),
        ) { "$label must be a kind-$expectedKind address coordinate." }
        return parts
    }

    private fun chapterSourceUrl(chapter: NostrEvent): String? = chapter.tags.firstNotNullOfOrNull { tag ->
        tag.getOrNull(1)?.takeIf { tag.getOrNull(0) == "r" || tag.getOrNull(0) == "source" }?.let(::cleanSourceUrl)
    }

    /** URL mentions retain their original query and fragment; only source URLs are tracker-cleaned. */
    private fun commentUrls(comment: String): List<String> = urlPattern.findAll(comment)
        .map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }
        .filter(::validMentionUrl)
        .distinct()
        .toList()

    /** Removes fragments and common tracking query parameters while retaining existing percent encoding. */
    private fun cleanSourceUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf(::validMentionUrl) ?: return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val scheme = uri.scheme.lowercase()
        val host = uri.host?.lowercase() ?: return null
        val query = uri.rawQuery
            ?.split('&')
            ?.filter { parameter ->
                val name = parameter.substringBefore('=').lowercase()
                name !in trackerParameters && !name.startsWith("utm_")
            }
            ?.joinToString("&")
            ?.takeIf { it.isNotBlank() }
        val authority = host + if (uri.port >= 0) ":${uri.port}" else ""
        return "$scheme://$authority${uri.rawPath.orEmpty()}" + query?.let { "?$it" }.orEmpty()
    }

    private fun validMentionUrl(value: String?): Boolean {
        val uri = value?.let { runCatching { URI(it) }.getOrNull() } ?: return false
        return (uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)) &&
            uri.host != null && uri.rawUserInfo == null
    }

    private fun requireTagLength(value: String?, label: String) {
        require(value == null || value.toByteArray(Charsets.UTF_8).size <= NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH) {
            "$label is too long."
        }
    }

    @Serializable
    private data class UnsignedNostrEvent(
        val pubkey: String,
        @SerialName("created_at") val createdAt: Long,
        val kind: Int,
        val tags: List<List<String>>,
        val content: String,
    )
}
