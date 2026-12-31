package eu.decentnewsroom.bookshelf.data.highlights

import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromIdentifier
import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromUrl
import eu.decentnewsroom.bookshelf.data.epub.normalizeIsbn

internal const val EPUB_MEDIA_TYPE = "application/epub+zip"

/** A local handle for checking the import generation, plus the citation shown before signing. */
class EpubHighlightSource internal constructor(
    val bookId: String,
    val generation: Long,
    internal val metadata: EpubCitation,
) {
    val isbn get() = metadata.isbn
    val citation get() = metadata.display
}

/** Only these bibliographic fields may enter a public event. Never serialize the import or anchor. */
internal data class EpubCitation(
    val title: String,
    val author: String,
    val publisher: String,
    val language: String,
    val chapter: String,
    val isbn: String?,
    val gutenbergUrl: String?,
) {
    val display: String get() = listOfNotNull(
        title, author, chapter, publisher, language, isbn?.let { "ISBN $it" }, gutenbergUrl,
    ).filter(String::isNotEmpty).joinToString(" · ")

    fun tags(): List<List<String>> = buildList {
        add(listOf("m", EPUB_MEDIA_TYPE))
        add(listOf("title", title))
        if (author.isNotEmpty()) add(listOf("author", author))
        if (publisher.isNotEmpty()) add(listOf("publisher", publisher))
        if (language.isNotEmpty()) add(listOf("language", language))
        add(listOf("chapter", chapter))
        // External root and parent both identify the edition. There is no signed chapter event.
        val externalId = isbn?.let { "isbn:$it" } ?: gutenbergUrl
        if (externalId != null) {
            val kind = if (isbn != null) "isbn" else "web"
            add(listOf("I", externalId))
            add(listOf("K", kind))
            add(listOf("i", externalId))
            add(listOf("k", kind))
        }
        gutenbergUrl?.let { add(listOf("r", it, "source")) }
    }

    companion object {
        private val whitespace = Regex("[\\s\\p{Cc}\\p{Cf}]+")
        private val location = Regex("""(?i)(?:\b(?:content|file|https?|data):|(?:^|[^\p{L}\p{N}])/\S|/\S*/|/\S+\.(?:epub|opf|x?html?|ncx)\b|\\|[0-9a-f]{64})""")
        private val gutenberg = Regex("""https://www\.gutenberg\.org/ebooks/[1-9][0-9]{0,9}""")

        internal fun field(value: String): String {
            val text = value.take(512).trimEnd { it.isHighSurrogate() }.replace(whitespace, " ").trim()
            return if (location.containsMatchIn(text)) "" else text
        }

        fun from(book: EpubBook, isbn: String?): EpubCitation {
            // Some Gutenberg OPFs still identify the work with its historical HTTP URL.
            val identifier = book.identifier.take(1024).trim()
            val id = gutenbergIdFromIdentifier(identifier)
                ?: gutenbergIdFromUrl(identifier.replaceFirst(Regex("^http:", RegexOption.IGNORE_CASE), "https:"))
            return EpubCitation(
                title = field(book.title).ifEmpty { "Untitled book" },
                author = field(book.author),
                publisher = field(book.publisher),
                language = field(book.language),
                chapter = "EPUB",
                isbn = isbn?.let(::normalizeIsbn),
                gutenbergUrl = id?.let { "https://www.gutenberg.org/ebooks/$it" }?.takeIf(gutenberg::matches),
            )
        }

        fun fromTags(tags: List<List<String>>): EpubCitation {
            fun value(name: String) = tags.firstOrNull { it.firstOrNull() == name }?.getOrNull(1).orEmpty()
            val source = tags.firstOrNull { it.firstOrNull() == "r" && it.getOrNull(2) == "source" }?.getOrNull(1)
            val citation = EpubCitation(
                field(value("title")), field(value("author")), field(value("publisher")), field(value("language")),
                field(value("chapter")), value("i").takeIf { it.startsWith("isbn:") }?.let(::normalizeIsbn),
                source?.takeIf(gutenberg::matches),
            )
            require(citation.title.isNotEmpty() && citation.chapter.isNotEmpty()) { "Invalid EPUB highlight citation." }
            return citation
        }
    }
}
