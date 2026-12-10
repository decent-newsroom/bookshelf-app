package eu.decentnewsroom.bookshelf.ui.search

import eu.decentnewsroom.bookshelf.data.mercury.BookSearchOutcome
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchQuery
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchResult
import eu.decentnewsroom.bookshelf.data.mercury.BookSearchStatus
import eu.decentnewsroom.bookshelf.data.mercury.SearchScope

private const val AUDIOBOOK_KEYWORD = "librivox"
private val audiobookKeywordPattern = Regex("\\b$AUDIOBOOK_KEYWORD\\b", RegexOption.IGNORE_CASE)

internal fun parseSearchInput(input: String, searchBookContents: Boolean): BookSearchQuery =
    BookSearchQuery.from(input, if (searchBookContents) SearchScope.CHAPTER_CONTENT else SearchScope.METADATA)

internal fun BookSearchQuery.audiobookKeywordToAppend(): String? {
    if (eventId != null || coordinate != null) return null
    if (scope != SearchScope.METADATA && scope != SearchScope.CHAPTER_CONTENT) return null
    val text = normalizedText
    val quote = text.firstOrNull()
    if (text.length >= 2 && (quote == '"' || quote == '\'') && quote == text.last()) return null
    return AUDIOBOOK_KEYWORD.takeUnless { audiobookKeywordPattern.containsMatchIn(text) }
}

internal fun BookSearchQuery.withAudiobookKeyword(): BookSearchQuery {
    val keyword = audiobookKeywordToAppend() ?: return this
    val text = normalizedText
    return copy(text = if (text.isEmpty()) keyword else "$text $keyword")
}

internal fun List<BookSearchResult>.withPreferredAudiobooks(preferAudiobooks: Boolean): List<BookSearchResult> =
    if (preferAudiobooks) sortedByDescending { it.book.isAudiobook } else this

internal fun searchOutcomeMessage(outcome: BookSearchOutcome): String? = when (outcome.status) {
    BookSearchStatus.COMPLETE -> if (outcome.results.isEmpty()) "No matching books in the returned results." else null
    BookSearchStatus.PARTIAL -> "Some search results could not be loaded. Available matches are shown; try again for more."
    BookSearchStatus.UNAVAILABLE -> "Search is temporarily unavailable. Try again shortly."
}
