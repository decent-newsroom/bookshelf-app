package eu.decentnewsroom.bookshelf.ui

import eu.decentnewsroom.bookshelf.data.highlights.HighlightEventDraft
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.RatingEventDraft
import eu.decentnewsroom.bookshelf.domain.BookSummary

data class PendingDirectorySignRequest(
    val id: String,
    val session: NostrSignerSession,
    val unsignedEventJson: String,
    val createdAt: Long,
    val kind: Int,
    val content: String,
    val tags: List<List<String>>,
    val fallbackBooks: List<BookSummary> = emptyList(),
)

data class PendingRatingSignRequest(val id: String, val session: NostrSignerSession, val unsignedEventJson: String, val draft: RatingEventDraft)
data class PendingLabelSignRequest(val id: String, val session: NostrSignerSession, val unsignedEventJson: String, val draft: eu.decentnewsroom.bookshelf.data.labels.LabelEventDraft, val labelRevision: Long)

data class PendingHighlightSignRequest(
    val id: String,
    val session: NostrSignerSession,
    val unsignedEventJson: String,
    val draft: HighlightEventDraft,
    val highlightId: String,
)
