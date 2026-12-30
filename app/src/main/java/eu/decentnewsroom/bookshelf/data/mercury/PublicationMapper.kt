package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import java.net.URI
import java.util.Locale

/** Pure projection of events already verified by the HTTP and relay adapters. */
internal class PublicationMapper(private val relayHint: String?) {
    fun mapIndexEvent(event: NostrEvent): BookSummary? {
        if (event.kind != BookKinds.PUBLICATION_INDEX) {
            return null
        }

        val childRefs = parsePublicationChildren(event.tags)
        val chapterRefs = childRefs.filter { it.kind == BookKinds.PUBLICATION_CONTENT && validPublicationChild(it) }.map { it.asChapter() }

        val identifier = firstTagValue(event.tags, "d") ?: return null
        if (event.id.isBlank() || event.pubkey.isBlank() || identifier.isBlank()) {
            return null
        }

        val sourceUrl = httpUrlTag(event.tags, "source") ?: httpUrlTag(event.tags, "s")
        val coverImageUrl =
            TrustedCoverImagePolicy.sanitize(firstTagValue(event.tags, "image")) ?: gutenbergCoverImageUrl(
                identifier = identifier,
                sourceUrl = sourceUrl,
            )

        val type = firstTagValue(event.tags, "type").orEmpty().ifBlank { "book" }
        val labelsByNamespace = publicationLabels(event.tags)
        return BookSummary(
            id = event.id.lowercase(),
            coordinate = "${BookKinds.PUBLICATION_INDEX}:${event.pubkey.lowercase()}:$identifier",
            pubkey = event.pubkey.lowercase(),
            identifier = identifier,
            title = event.publicationTitle ?: identifier,
            summary = firstNonEmptyTagValue(event.tags, listOf("summary", "description")),
            authors = tagValues(event.tags, "author").ifEmpty { tagValues(event.tags, "N") },
            coverImageUrl = coverImageUrl,
            sourceUrl = sourceUrl,
            language = labelsByNamespace[BookSummary.LANGUAGE_LABEL_NAMESPACE]?.firstOrNull(),
            releaseDate = firstNonEmptyTagValue(event.tags, listOf("release_date", "published_on")),
            version = firstTagValue(event.tags, "version"),
            type = type,
            topics = tagValues(event.tags, "t"),
            relay = relayHint,
            createdAt = event.createdAt,
            chapterCount = chapterRefs.size,
            chapterRefs = chapterRefs,
            childRefs = childRefs,
            sectionStreamKnown = childRefs.none { it.kind == BookKinds.PUBLICATION_INDEX || !validPublicationChild(it) },
            audioDurationSeconds = if (type.equals(BookSummary.AUDIOBOOK_TYPE, ignoreCase = true)) {
                AudiobookMetadata.duration(event.tags)
            } else null,
            labelsByNamespace = labelsByNamespace,
        )
    }

    fun mapChapter(
        ref: ChapterReference,
        event: NostrEvent?,
        position: Int,
        audiobook: Boolean,
    ): BookChapter {
        if (event == null) {
            return BookChapter(
                reference = ref,
                position = position,
                available = false,
                title = humanizeIdentifier(ref.identifier),
                summary = null,
                content = null,
                id = null,
                createdAt = null,
            )
        }

        return BookChapter(
            reference = ref,
            position = position,
            available = true,
            title = event.publicationTitle ?: humanizeIdentifier(ref.identifier),
            summary = firstNonEmptyTagValue(event.tags, listOf("summary", "description")),
            content = event.content.takeUnless { audiobook },
            id = event.id.lowercase(),
            createdAt = event.createdAt,
            audio = if (audiobook) AudiobookMetadata.parseTrack(event.tags) else null,
        )
    }

    private fun publicationLabels(tags: List<List<String>>): Map<String, List<String>> {
        val declaredNamespaces = tags.filter { it.firstOrNull() == "L" }.map { it.getOrNull(1) }.toSet()
        val labels = tags.mapNotNull { tag ->
            if (tag.firstOrNull() != "l") return@mapNotNull null
            val value = tag.getOrNull(1)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val mark = tag.getOrNull(2)
            if (declaredNamespaces.isNotEmpty() && (mark == null || mark !in declaredNamespaces)) {
                return@mapNotNull null
            }
            (mark ?: "ugc") to value
        }
        return labels.groupBy({ it.first }, { it.second }).mapValues { (_, values) -> values.distinct() }
    }

    private fun firstNonEmptyTagValue(tags: List<List<String>>, names: List<String>): String? =
        names.firstNotNullOfOrNull { name -> firstTagValue(tags, name)?.takeIf(String::isNotEmpty) }

    private fun tagValues(tags: List<List<String>>, name: String): List<String> =
        tags
            .mapNotNull { tag -> tag.getOrNull(1)?.trim()?.takeIf { tag.getOrNull(0) == name && it.isNotEmpty() } }
            .distinct()

    private fun httpUrlTag(tags: List<List<String>>, name: String): String? =
        normalizeHttpUrl(firstTagValue(tags, name))

    private fun gutenbergCoverImageUrl(identifier: String, sourceUrl: String?): String? {
        val ebookId = sourceUrl?.let(::gutenbergEbookIdFromUrl) ?: gutenbergEbookIdFromIdentifier(identifier)

        return ebookId?.let { id -> "https://www.gutenberg.org/cache/epub/$id/pg$id.cover.medium.jpg" }
    }

    private fun gutenbergEbookIdFromIdentifier(identifier: String): String? {
        val match = GUTENBERG_IDENTIFIER.matchEntire(identifier.trim()) ?: return null

        return match.groupValues[1]
    }

    private fun gutenbergEbookIdFromUrl(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US) ?: return null
        if (host != "gutenberg.org" && !host.endsWith(".gutenberg.org")) {
            return null
        }

        val path = uri.path ?: return null
        val match = GUTENBERG_URL_PATH.find(path) ?: return null

        return match.groupValues[1]
    }

    private fun normalizeHttpUrl(url: String?): String? {
        val trimmed = url?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()

        return trimmed.takeIf { scheme in setOf("http", "https") && !uri.host.isNullOrBlank() }
    }

    private fun humanizeIdentifier(identifier: String): String {
        val words =
            identifier
                .replace(Regex("^pg\\d+-chapter-\\d+-?", RegexOption.IGNORE_CASE), "")
                .replace('-', ' ')
                .replace('_', ' ')
                .trim()

        if (words.isBlank()) {
            return identifier
        }

        return words
            .split(Regex("\\s+"))
            .joinToString(" ") { word ->
                if (ROMAN_NUMERAL.matches(word)) {
                    word.uppercase()
                } else {
                    word.lowercase().replaceFirstChar { it.titlecase() }
                }
            }
    }

    private companion object {
        val ROMAN_NUMERAL = Regex("^[ivxlcdm]+$", RegexOption.IGNORE_CASE)
        val GUTENBERG_IDENTIFIER = Regex("^pg(\\d+)(?:[-_].*)?$", RegexOption.IGNORE_CASE)
        val GUTENBERG_URL_PATH = Regex("/(?:ebooks|files|cache/epub)/(\\d+)(?:/|$)")
    }
}

internal val NostrEvent.publicationTitle: String?
    get() = firstTagValue(tags, "title") ?: firstTagValue(tags, "T")

internal fun publicationContentCoordinate(event: NostrEvent): String? {
    if (event.kind != BookKinds.PUBLICATION_CONTENT || event.pubkey.isBlank()) {
        return null
    }

    val identifier = firstTagValue(event.tags, "d")?.takeIf(String::isNotBlank) ?: return null
    return "${BookKinds.PUBLICATION_CONTENT}:${event.pubkey.lowercase()}:$identifier"
}

private fun firstTagValue(tags: List<List<String>>, name: String): String? =
    tags.firstNotNullOfOrNull { tag ->
        tag.getOrNull(1)?.takeIf { tag.getOrNull(0) == name }?.let { value ->
            // Preserve d-tag whitespace when matching coordinates.
            if (name == "d") value else value.trim()
        }
    }
