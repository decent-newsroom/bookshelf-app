package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference
import eu.decentnewsroom.bookshelf.domain.NostrEvent

internal data class SectionMatch(val coordinate: String, val rank: Int, val event: NostrEvent)

/** The best search rank and newest revision of a section may come from different results. */
internal class SectionMatches(
    exactEvents: List<NostrEvent>,
    chapterEvents: List<NostrEvent>,
    sectionEvents: List<NostrEvent>,
) {
    val coordinates: Set<String>
    private val matches: List<SectionMatch>

    init {
        val indexed = linkedMapOf<String, SectionMatch>()
        fun add(events: List<NostrEvent>, replaceRank: Boolean = false) {
            events.forEachIndexed { index, event ->
                val coordinate = publicationContentCoordinate(event) ?: return@forEachIndexed
                val previous = indexed[coordinate]
                val rank = if (replaceRank) index else previous?.rank ?: index
                val prior = previous?.event
                val latest = if (prior == null || event.createdAt > prior.createdAt ||
                    (event.createdAt == prior.createdAt && event.id < prior.id)
                ) event else prior
                indexed[coordinate] = SectionMatch(coordinate, rank, latest)
            }
        }
        add(exactEvents)
        add(chapterEvents, replaceRank = true)
        add(sectionEvents)
        coordinates = indexed.keys
        matches = indexed.values.sortedBy(SectionMatch::rank)
    }

    fun firstIn(book: BookSummary): SectionMatch? {
        val targets = book.chapterRefs.mapTo(mutableSetOf(), ChapterReference::coordinate)
        return matches.firstOrNull { it.coordinate in targets }
    }
}

/** Pure result fusion. Transport success and partial results are handled by MercurySearch. */
internal class SearchRanking(private val mapper: PublicationMapper) {
    fun rank(
        query: BookSearchQuery,
        plan: SearchPlan,
        exactEvents: List<NostrEvent>,
        coordinateEvents: List<NostrEvent>,
        naddrRelayEvents: List<NostrEvent>,
        publicationEvents: List<NostrEvent>,
        sections: SectionMatches,
        parents: List<NostrEvent>,
    ): List<BookSearchResult> {
        val hits = linkedMapOf<String, SearchHit>()
        val newest = mutableMapOf<String, BookSummary>()

        fun index(event: NostrEvent): BookSummary? {
            val book = mapper.mapIndexEvent(event) ?: return null
            val previous = newest[book.coordinate]
            if (previous == null || revisionOrder.compare(book, previous) < 0) {
                newest[book.coordinate] = book
            }
            return book
        }

        fun metadataHit(book: BookSummary, provenance: Set<MatchProvenance>, rank: Int) {
            val previous = hits[book.coordinate]
            hits[book.coordinate] = SearchHit(
                provenance = previous?.provenance.orEmpty() + provenance,
                metadataRank = minOf(previous?.metadataRank ?: rank, rank),
            )
        }

        exactEvents.forEachIndexed { rank, event ->
            index(event)?.let { metadataHit(it, setOf(MatchProvenance.EXACT_EVENT), rank) }
        }
        // Each channel starts at zero even if earlier results came from the other source.
        for (events in listOf(coordinateEvents, naddrRelayEvents)) {
            events.forEachIndexed { rank, event ->
                val book = index(event) ?: return@forEachIndexed
                if (book.coordinate == plan.publicationCoordinate?.coordinate) {
                    metadataHit(book, setOf(MatchProvenance.EXACT_COORDINATE), rank)
                }
            }
        }
        plan.publicationSearch?.let { search ->
            publicationEvents.forEachIndexed { rank, event ->
                val book = index(event) ?: return@forEachIndexed
                metadataHit(book, metadataProvenance(book, query.normalizedText, search.provenance), rank)
            }
        }

        // A reverse lookup must still refer to a matched chapter. Recheck the latest
        // edition across all channels before attaching context or a chapter jump.
        val parentGroups = parents.mapNotNull(::index).groupBy { it.coordinate }
        for ((coordinate, revisions) in parentGroups) {
            val parent = revisions.minWith(revisionOrder)
            if (parent.chapterRefs.none { it.coordinate in sections.coordinates }) continue
            val section = sections.firstIn(newest.getValue(coordinate)) ?: continue
            val previous = hits[coordinate] ?: SearchHit()
            hits[coordinate] = previous.copy(
                section = section,
                provenance = previous.provenance + sectionProvenance(section.event, plan.sectionQuery),
            )
        }

        // Linked insertion order supplies the stable tie break for equal scores.
        return hits.entries.sortedByDescending { it.value.score }
            .take(MAX_SEARCH_RESULTS)
            .mapIndexed { rank, (coordinate, hit) ->
                BookSearchResult(
                    book = newest.getValue(coordinate),
                    provenance = hit.provenance,
                    matchedChapterCoordinate = hit.section?.coordinate,
                    matchedChapterTitle = hit.section?.event?.publicationTitle,
                    excerpt = hit.section?.let { boundedExcerpt(it.event.content, plan.sectionQuery) },
                    rank = rank,
                )
            }
    }

    private fun sectionProvenance(event: NostrEvent, query: String?): Set<MatchProvenance> {
        val rawNeedle = query?.trim()?.takeIf(String::isNotBlank)
            ?: return setOf(MatchProvenance.CHAPTER_TEXT)
        val quoted = isQuotedPhrase(rawNeedle)
        val needle = rawNeedle.trim { it == 34.toChar() || it == 39.toChar() }
        val title = event.publicationTitle.orEmpty()
        val matches = linkedSetOf<MatchProvenance>()
        if (matchesSearchTerms(title, needle, quoted)) matches += MatchProvenance.CHAPTER_TITLE
        if (matchesSearchTerms(event.content, needle, quoted)) matches += MatchProvenance.CHAPTER_BODY
        return matches.ifEmpty { setOf(MatchProvenance.CHAPTER_TEXT) }
    }

    private fun metadataProvenance(
        book: BookSummary,
        query: String,
        fallback: MatchProvenance,
    ): Set<MatchProvenance> {
        val quoted = isQuotedPhrase(query)
        val needle = query.trim('"', '\'')
        if (needle.isBlank()) return setOf(fallback)
        val matches = linkedSetOf<MatchProvenance>()
        if (matchesSearchTerms(book.title, needle, quoted)) matches += MatchProvenance.TITLE
        if (book.authors.any { matchesSearchTerms(it, needle, quoted) }) matches += MatchProvenance.AUTHOR
        if (book.topics.any { matchesSearchTerms(it, needle, quoted) }) matches += MatchProvenance.SUBJECT
        if (book.identifier.contains(needle, ignoreCase = true)) matches += MatchProvenance.IDENTIFIER
        return matches.ifEmpty { setOf(fallback) }
    }

    private fun boundedExcerpt(content: String, query: String?, maxLength: Int = MAX_EXCERPT_LENGTH): String? {
        val rawNeedle = query?.trim()?.takeIf(String::isNotBlank) ?: return null
        val quoted = isQuotedPhrase(rawNeedle)
        val needle = rawNeedle.trim { it == 34.toChar() || it == 39.toChar() }
        val compact = content.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').replace(Regex(" +"), " ").trim()
        if (compact.isBlank() || !matchesSearchTerms(compact, needle, quoted)) return null
        val matchIndex = compact.indexOf(needle.split(Regex("\\s+")).first(), ignoreCase = true).coerceAtLeast(0)
        val start = (matchIndex - maxLength / 3).coerceAtLeast(0)
        val end = (start + maxLength).coerceAtMost(compact.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < compact.length) "…" else ""
        return (prefix + compact.substring(start, end).trim() + suffix).take(maxLength)
    }

    private fun matchesSearchTerms(value: String, query: String, quoted: Boolean = false): Boolean {
        val terms = query.split(SEARCH_WHITESPACE).filter(String::isNotBlank)
        return if (terms.size <= 1 || quoted) {
            value.contains(query, ignoreCase = true)
        } else {
            terms.all { value.contains(it, ignoreCase = true) }
        }
    }

    private data class SearchHit(
        val provenance: Set<MatchProvenance> = emptySet(),
        val metadataRank: Int? = null,
        val section: SectionMatch? = null,
    ) {
        val score: Double
            get() = (metadataRank?.let { 1.0 / (RRF_K + it + 1) } ?: 0.0) +
                (section?.let { 1.0 / (RRF_K + it.rank + 1) } ?: 0.0)
    }

    private companion object {
        val revisionOrder = compareByDescending<BookSummary> { it.createdAt }.thenBy { it.id }
        const val MAX_SEARCH_RESULTS = 40
        const val MAX_EXCERPT_LENGTH = 320
        const val RRF_K = 60.0
    }
}
