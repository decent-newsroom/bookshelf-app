package eu.decentnewsroom.bookshelf

import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.ChapterReference

internal fun testBook(
    id: String = "edition",
    pubkey: String = "author",
    identifier: String = "book",
    chapterRefs: List<ChapterReference> = emptyList(),
) = BookSummary(
    id = id, coordinate = "30040:$pubkey:$identifier", pubkey = pubkey, identifier = identifier,
    title = "Book", summary = null, authors = emptyList(), coverImageUrl = null, sourceUrl = null,
    language = null, releaseDate = null, version = null, type = "book", topics = emptyList(),
    relay = null, createdAt = 1, chapterCount = chapterRefs.size, chapterRefs = chapterRefs,
)

internal val fourChapterBook = testBook(chapterRefs = List(4) { index ->
    ChapterReference("chapter-$index", "author", "chapter-$index", null, "event-$index")
}).copy(coordinate = "book")
