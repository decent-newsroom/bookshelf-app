package eu.decentnewsroom.bookshelf.data.highlights

import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromIdentifier
import eu.decentnewsroom.bookshelf.data.epub.gutenbergIdFromUrl
import eu.decentnewsroom.bookshelf.data.epub.normalizeIsbn
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.domain.BookSummary
import java.util.Locale
import java.util.MissingResourceException

internal const val EPUB_MEDIA_TYPE = "application/epub+zip"
private const val MIME_NAMESPACE = "MIME"
internal val EPUB_MIME_LABEL = listOf("l", EPUB_MEDIA_TYPE, MIME_NAMESPACE)

/** A local handle for checking the import generation, plus the citation shown before signing. */
class EpubHighlightSource internal constructor(
    val bookId: String,
    val generation: Long,
    internal val metadata: EpubCitation,
) {
    val citation get() = metadata.display
    val isbn get() = metadata.isbn
    val sourceUrl get() = metadata.gutenbergUrl
    val language get() = metadata.language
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
    // Keep the four bibliographic fields and separators within one UTF-8 tag.
    val display: String get() = listOf(title, author, chapter, publisher)
        .filter(String::isNotEmpty)
        .map { it.take(320).trimEnd { char -> char.isWhitespace() || char.isHighSurrogate() } }
        .joinToString(" · ")

    fun tags() = referenceTags(display, gutenbergUrl, isbn, language)

    /** A heading or other metadata can itself contain the selected passage. */
    fun withoutQuote(quote: String): EpubCitation {
        val passage = quote.replace(whitespace, " ").trim()
        if (passage.isEmpty()) return this
        fun clean(value: String) = field(value.replace(passage, ""))
        val result = copy(title = clean(title), author = clean(author), chapter = clean(chapter), publisher = clean(publisher))
        return if (result.display.isBlank()) result.copy(title = if (passage == "—") "EPUB" else "—") else result
    }

    companion object {
        private val whitespace = Regex("[\\s\\p{Cc}\\p{Cf}]+")
        private val location = Regex("""(?i)(?:\b(?:content|file|https?|data):|(?:^|[^\p{L}\p{N}])/\S|/\S*/|/\S+\.(?:epub|opf|x?html?|ncx)\b|\\|[0-9a-f]{64})""")
        val gutenberg = Regex("""https://www\.gutenberg\.org/ebooks/[1-9][0-9]{0,9}""")

        private val languages by lazy {
            Locale.getISOLanguages().filter { it.length == 2 }.toSet()
        }
        private val threeLetterCodes by lazy {
            buildMap {
                for (language in languages) {
                    try {
                        put(Locale.forLanguageTag(language).getISO3Language(), language)
                    } catch (_: MissingResourceException) {
                        // This device has no three-letter mapping for the language.
                    }
                }
            }
        }

        private fun languageCode(value: String): String {
            val code = Locale.forLanguageTag(value.take(64).trim().replace('_', '-')).language
            return when {
                code in languages -> code
                code.length == 3 -> threeLetterCodes[code].orEmpty()
                else -> ""
            }
        }

        internal fun field(value: String, limit: Int = 512): String {
            val text = value.take(limit).trimEnd { it.isHighSurrogate() }.replace(whitespace, " ").trim()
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
                language = languageCode(book.language),
                chapter = "EPUB",
                isbn = isbn?.let(::normalizeIsbn),
                gutenbergUrl = id?.let { "https://www.gutenberg.org/ebooks/$it" }?.takeIf(gutenberg::matches),
            )
        }

        /** The text source uses exactly the same citation as the signing preview. */
        fun referenceTags(text: String, url: String?, isbn: String?, language: String): List<List<String>> = buildList {
            val limit = NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH
            require(text.isNotBlank() && text.toByteArray(Charsets.UTF_8).size <= limit && field(text, limit) == text) {
                "Invalid EPUB source citation."
            }
            add(listOf("r", text, "source"))
            if (url != null) {
                require(gutenberg.matches(url)) { "Invalid EPUB source URL." }
                add(listOf("r", url, "source"))
            }
            if (isbn != null) {
                require(normalizeIsbn(isbn) == isbn) { "Invalid EPUB ISBN." }
                add(listOf("i", "isbn:$isbn"))
                add(listOf("k", "isbn"))
            }
            add(listOf("L", MIME_NAMESPACE))
            add(EPUB_MIME_LABEL)
            if (language.isNotEmpty()) {
                require(language in languages) { "Invalid EPUB language label." }
                add(listOf("L", BookSummary.LANGUAGE_LABEL_NAMESPACE))
                add(listOf("l", language, BookSummary.LANGUAGE_LABEL_NAMESPACE))
            }
        }
    }
}
