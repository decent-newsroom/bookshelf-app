package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookKinds
import java.util.Locale

/** Request planning is independent of branch execution and result ranking. */
internal data class SearchPlan(
    val publicationSearch: MetadataSearch?,
    val keywords: List<String>,
    val sectionQuery: String?,
    val exactEventId: String?,
    val publicationCoordinate: ParsedCoordinate?,
    val chapterCoordinate: ParsedCoordinate?,
    val naddrRelayHints: List<String>?,
) {
    val isEmpty: Boolean =
        publicationSearch == null && sectionQuery == null && exactEventId == null &&
            publicationCoordinate == null && chapterCoordinate == null

    companion object {
        fun from(query: BookSearchQuery): SearchPlan {
            val raw = query.normalizedText
            val coordinate = parseCoordinate(query.coordinate ?: raw)
            val eventId = query.eventId ?: raw.lowercase(Locale.US).takeIf { HEX_64.matches(it) }
            if ((raw.isBlank() && coordinate == null && eventId == null && query.language == null)) {
                return SearchPlan(null, emptyList(), null, eventId, null, null, null)
            }
            val searchText = raw
            val metadataSearch = when (query.scope) {
                SearchScope.TITLE -> MetadataSearch(MercuryPublicationSearch(title = searchText), MatchProvenance.TITLE)
                SearchScope.AUTHOR -> MetadataSearch(MercuryPublicationSearch(author = searchText), MatchProvenance.AUTHOR)
                SearchScope.SUBJECT -> MetadataSearch(MercuryPublicationSearch(subject = slugify(searchText) ?: searchText), MatchProvenance.SUBJECT)
                SearchScope.IDENTIFIER -> MetadataSearch(MercuryPublicationSearch(identifier = searchText), MatchProvenance.IDENTIFIER)
                SearchScope.SLUG -> MetadataSearch(MercuryPublicationSearch(d = slugify(searchText) ?: searchText), MatchProvenance.IDENTIFIER)
                SearchScope.METADATA, SearchScope.ALL -> MetadataSearch(
                    MercuryPublicationSearch(q = searchText.takeIf(String::isNotBlank), language = query.language?.lowercase(Locale.US)),
                    MatchProvenance.METADATA,
                )
                SearchScope.CHAPTER_CONTENT -> null
            }
            val metadata = metadataSearch.takeIf { coordinate == null && eventId == null }
            val section = when (query.scope) {
                SearchScope.ALL, SearchScope.CHAPTER_CONTENT -> searchText.takeIf(::canSearchSections)
                else -> null
            }
            return SearchPlan(
                publicationSearch = metadata,
                keywords = if (coordinate == null && eventId == null) searchKeywords(searchText) else emptyList(),
                sectionQuery = section,
                exactEventId = eventId,
                publicationCoordinate = coordinate?.takeIf { it.kind == BookKinds.PUBLICATION_INDEX },
                chapterCoordinate = coordinate?.takeIf { it.kind == BookKinds.PUBLICATION_CONTENT },
                naddrRelayHints = query.naddrRelayHints,
            )
        }
    }
}

internal data class MetadataSearch(
    val request: MercuryPublicationSearch,
    val provenance: MatchProvenance,
) {
    fun keywordRequest(keywords: List<String>): MercuryPublicationSearch? {
        val keyword = keywords.firstOrNull() ?: return null
        return when {
            request.q != null -> request.copy(q = keyword)
            request.title != null -> request.copy(title = keyword)
            request.author != null -> request.copy(author = keyword)
            else -> null
        }
    }
}

internal data class ParsedCoordinate(
    val coordinate: String,
    val kind: Int,
    val pubkey: String,
    val identifier: String,
)

private val HEX_64 = Regex("^[a-f0-9]{64}$", RegexOption.IGNORE_CASE)
internal val SEARCH_WHITESPACE = Regex("[\\s\\p{Z}]+")

private fun parseCoordinate(value: String): ParsedCoordinate? {
    val parts = value.split(":", limit = 3)
    if (parts.size != 3 || !HEX_64.matches(parts[1]) || parts[2].isBlank()) {
        return null
    }

    val kind = parts[0].toIntOrNull() ?: return null
    if (kind !in setOf(BookKinds.PUBLICATION_INDEX, BookKinds.PUBLICATION_CONTENT)) {
        return null
    }

    return ParsedCoordinate(
        coordinate = "$kind:${parts[1].lowercase(Locale.US)}:${parts[2]}",
        kind = kind,
        pubkey = parts[1].lowercase(Locale.US),
        identifier = parts[2],
    )
}

private fun slugify(value: String): String? {
    val slug =
        value
            .trim()
            .trim('"', '\'')
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')

    return slug.takeIf { it.length >= 2 }
}

internal fun canSearchSections(value: String): Boolean = value.trim().length in BookSearchLimits.SECTION_MIN..BookSearchLimits.TEXT

private fun searchKeywords(value: String): List<String> {
    if (isQuotedPhrase(value)) return emptyList()
    return value.split(SEARCH_WHITESPACE)
        .filter(String::isNotBlank)
        .distinctBy { it.lowercase(Locale.ROOT) }
        .takeIf { it.size > 1 }
        .orEmpty()
        .sortedByDescending(String::length)
}

internal fun isQuotedPhrase(value: String): Boolean =
    value.length >= 2 && value.first() == value.last() && (value.first() == '"' || value.first() == '\'')
