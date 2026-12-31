package eu.decentnewsroom.bookshelf.data.highlights

import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.utils.Secp256k1InstanceKotlin
import eu.decentnewsroom.bookshelf.data.epub.EpubBook
import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.NostrEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightEventFactoryTest {
    private val createdAt = 1_700_000_000L
    private val privateKey = ByteArray(32) { 9 }
    private val author = Secp256k1InstanceKotlin.compressedPubKeyFor(privateKey).copyOfRange(1, 33).toHex()
    private val bookCoordinate = "${BookKinds.PUBLICATION_INDEX}:$author:book-one"

    @Test
    fun createAddsChapterIdentityPublisherSourceAndMentionTags() {
        val chapter = chapter()

        val draft = HighlightEventFactory.create(
            pubkey = author,
            bookCoordinate = bookCoordinate,
            chapter = chapter,
            quote = "A useful passage",
            context = "The surrounding paragraph",
            comment = "Read more at https://example.com/article?utm_source=test&part=2",
            createdAt = createdAt,
        )

        assertEquals(author, draft.pubkey)
        assertEquals(BookKinds.HIGHLIGHT, draft.kind)
        assertEquals("A useful passage", draft.content)
        assertTrue(draft.tags.contains(listOf("A", bookCoordinate)))
        assertTrue(draft.tags.contains(listOf("K", BookKinds.PUBLICATION_INDEX.toString())))
        assertTrue(draft.tags.contains(listOf("P", author)))
        assertTrue(draft.tags.contains(listOf("a", "${BookKinds.PUBLICATION_CONTENT}:${chapter.pubkey}:chapter-one")))
        assertTrue(draft.tags.contains(listOf("k", BookKinds.PUBLICATION_CONTENT.toString())))
        assertTrue(draft.tags.contains(listOf("e", chapter.id)))
        assertTrue(draft.tags.contains(listOf("p", chapter.pubkey, "", "publisher")))
        assertTrue(draft.tags.contains(listOf("r", "https://example.com/source", "source")))
        assertTrue(draft.tags.contains(listOf("context", "The surrounding paragraph")))
        assertTrue(draft.tags.contains(listOf("comment", "Read more at https://example.com/article?utm_source=test&part=2")))
        assertTrue(draft.tags.contains(listOf("r", "https://example.com/article?utm_source=test&part=2", "mention")))
    }

    @Test
    fun signedEventRoundTripsOnlyWhenItMatchesTheUnsignedDraft() {
        val draft = HighlightEventFactory.create(
            pubkey = author,
            bookCoordinate = bookCoordinate,
            chapter = chapter(),
            quote = "A useful passage",
            createdAt = createdAt,
        )
        val signed = sign(draft)

        val decoded = HighlightEventFactory.decodeSigned(json(signed), draft)

        assertEquals(signed, decoded)
    }

    @Test
    fun unsignedJsonUsesNostrFieldNamesAndDeclaredKind() {
        val draft = HighlightEventFactory.create(
            pubkey = author,
            bookCoordinate = bookCoordinate,
            chapter = chapter(),
            quote = "A useful passage",
            createdAt = createdAt,
        )

        val json = HighlightEventFactory.unsignedJson(draft)

        assertTrue(json.contains("\"created_at\":$createdAt"))
        assertTrue(json.contains("\"kind\":${BookKinds.HIGHLIGHT}"))
        assertTrue(json.contains("\"content\":\"A useful passage\""))
    }

    @Test
    fun createRejectsMalformedOrNonBookIndexRootCoordinates() {
        val malformed = runCatching {
            HighlightEventFactory.create(
                pubkey = author,
                bookCoordinate = "30040:not-a-pubkey:book-one",
                chapter = chapter(),
                quote = "A useful passage",
                createdAt = createdAt,
            )
        }.exceptionOrNull()
        val wrongKind = runCatching {
            HighlightEventFactory.create(
                pubkey = author,
                bookCoordinate = "${BookKinds.PUBLICATION_CONTENT}:$author:chapter-one",
                chapter = chapter(),
                quote = "A useful passage",
                createdAt = createdAt,
            )
        }.exceptionOrNull()

        assertTrue(malformed is IllegalArgumentException)
        assertTrue(wrongKind is IllegalArgumentException)
    }

    private val imported = EpubBook(
        id = "b".repeat(64), title = "Garden notes", author = "Jo Green",
        language = "en", publisher = "Beech Press", identifier = "urn:uuid:private-identifier",
        coverPath = "/data/private/book.cover", description = "Private description",
    )

    @Test
    fun signedEpubCitesTheEditionWithoutExposingTheImportOrClaimingANostrChapter() {
        val citation = EpubCitation.from(imported, "0-8044-2957-x").copy(chapter = "Winter")
        val source = EpubHighlightSource(imported.id, 123, citation)
        val draft = HighlightEventFactory.createEpub(
            author, source, "Snow", "Snow covered the bulbs.", "See https://example.org/notes", createdAt,
        )
        val payload = HighlightEventFactory.unsignedJson(draft)
        val event = sign(draft)
        assertEquals(event, HighlightEventFactory.decodeSigned(json(event), draft))
        HighlightEventFactory.requireEpubHighlight(event)
        assertEquals(BookKinds.HIGHLIGHT, draft.kind)
        assertEquals("Snow", draft.content)
        assertEquals("Garden notes · Jo Green · Winter · Beech Press", source.citation)
        assertEquals("080442957X", source.isbn)
        assertEquals(
            listOf(
                listOf("r", source.citation, "source"),
                listOf("i", "isbn:080442957X"),
                listOf("k", "isbn"),
                listOf("L", "MIME"),
                listOf("l", "application/epub+zip", "MIME"),
                listOf("L", "ISO-639-1"),
                listOf("l", "en", "ISO-639-1"),
                listOf("context", "Snow covered the bulbs."),
                listOf("comment", "See https://example.org/notes"),
                listOf("r", "https://example.org/notes", "mention"),
            ),
            event.tags,
        )
        listOf(imported.id, imported.identifier, imported.description, requireNotNull(imported.coverPath)).forEach {
            assertFalse(payload.contains(it))
            assertFalse(source.citation.contains(it))
        }
        val altered = sign(draft.copy(tags = listOf(listOf("r", "Other title", "source")) + draft.tags.drop(1)))
        assertThrows(IllegalArgumentException::class.java) { HighlightEventFactory.decodeSigned(json(altered), draft) }
    }

    @Test
    fun epubCitationOmitsSelectedHeadingText() {
        val citation = EpubCitation.from(imported, null).copy(chapter = "Winter garden")
        val source = EpubHighlightSource(imported.id, 123, citation)
        val draft = HighlightEventFactory.createEpub(author, source, "Winter", createdAt = createdAt)

        assertEquals("Winter", draft.content)
        assertEquals(listOf("r", "Garden notes · Jo Green · garden · Beech Press", "source"), draft.tags.first())
        HighlightEventFactory.unsignedJson(draft)
        HighlightEventFactory.requireEpubHighlight(sign(draft))
    }

    @Test
    fun epubWithoutAnIsbnUsesTextAndOnlyRecognizedPublicLinks() {
        val book = imported.copy(identifier = "file:///data/books/Garden.epub", publisher = "content://picker/item", language = "")
        fun draftFor(book: EpubBook): HighlightEventDraft {
            val source = EpubHighlightSource(book.id, 4, EpubCitation.from(book, null).copy(chapter = "Winter"))
            return HighlightEventFactory.createEpub(author, source, "Snow", createdAt = createdAt)
        }
        val local = draftFor(book)
        val payload = HighlightEventFactory.unsignedJson(local)
        val citation = listOf("r", "Garden notes · Jo Green · Winter", "source")
        val mime = listOf(listOf("L", "MIME"), listOf("l", "application/epub+zip", "MIME"))
        assertEquals(listOf(citation) + mime, local.tags)
        assertFalse(payload.contains(book.identifier))
        val gutenberg = draftFor(book.copy(identifier = "http://www.gutenberg.org/ebooks/123?utm_source=private"))
        val url = "https://www.gutenberg.org/ebooks/123"
        assertEquals(listOf(citation, listOf("r", url, "source")) + mime, gutenberg.tags)
        HighlightEventFactory.requireEpubHighlight(sign(gutenberg))
        assertFalse(HighlightEventFactory.unsignedJson(gutenberg).contains("utm_source"))
        for (path in listOf("Notes (/storage/emulated/0/Books/diary.epub)", "OPS/Text/part.xhtml", "text/part.html")) {
            assertEquals("", EpubCitation.field(path))
        }
        val unexpected = local.copy(tags = local.tags + listOf(listOf("context", "Winter", "file:///private")))
        assertThrows(IllegalArgumentException::class.java) { HighlightEventFactory.unsignedJson(unexpected) }
        val mention = local.copy(tags = local.tags + listOf(listOf("r", "https://example.org", "mention")))
        assertThrows(IllegalArgumentException::class.java) { HighlightEventFactory.unsignedJson(mention) }
        val mixed = local.copy(tags = local.tags + listOf(listOf("e", chapter().id)))
        assertThrows(IllegalArgumentException::class.java) { HighlightEventFactory.unsignedJson(mixed) }
        val corrupt = local.copy(tags = local.tags + listOf(listOf("i", "isbn:9780306406158")))
        assertThrows(IllegalArgumentException::class.java) { HighlightEventFactory.unsignedJson(corrupt) }
    }

    @Test
    fun isbnAndGutenbergReferencesCoexistWithoutDuplicatingTheIsbnInEitherSource() {
        val book = imported.copy(identifier = "pg123")
        val source = EpubHighlightSource(book.id, 4, EpubCitation.from(book, "978-0-306-40615-7"))
        val draft = HighlightEventFactory.createEpub(author, source, "Snow", createdAt = createdAt)
        assertEquals(
            listOf(
                listOf("r", "Garden notes · Jo Green · EPUB · Beech Press", "source"),
                listOf("r", "https://www.gutenberg.org/ebooks/123", "source"),
                listOf("i", "isbn:9780306406157"),
                listOf("k", "isbn"),
            ),
            draft.tags.take(4),
        )
        HighlightEventFactory.requireEpubHighlight(sign(draft))
        for (invalid in listOf(
            draft.tags.filterNot { it.first() == "i" },
            draft.tags.filterNot { it.first() == "k" },
            draft.tags.map { if (it.first() == "i") listOf("i", "isbn:978-0-306-40615-7") else it },
            draft.tags.map { if (it.first() == "i") listOf("i", "isbn:9780306406158") else it },
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                HighlightEventFactory.unsignedJson(draft.copy(tags = invalid))
            }
        }
    }

    @Test
    fun epubLanguageUsesAnIsoLabelOnlyWhenTheCodeCanBeIdentified() {
        for ((language, expected) in listOf(
            "EN-us" to "en", "pt_BR" to "pt", "deu" to "de", "zh-Hant" to "zh",
            "und" to "", "unknown" to "", "xx" to "", "" to "",
        )) {
            val citation = EpubCitation.from(imported.copy(language = language), null)
            assertEquals(expected, citation.language)
            assertEquals("Garden notes · Jo Green · EPUB · Beech Press", citation.display)
            val labels = citation.tags().drop(3)
            if (expected.isEmpty()) assertTrue(labels.isEmpty())
            else assertEquals(listOf(listOf("L", "ISO-639-1"), listOf("l", expected, "ISO-639-1")), labels)
        }
    }

    @Test
    fun epubRejectsMalformedLabelsAndUnexpectedSources() {
        val source = EpubHighlightSource(imported.id, 4, EpubCitation.from(imported, null))
        val draft = HighlightEventFactory.createEpub(author, source, "Snow", createdAt = createdAt)
        val tags = draft.tags
        for (invalid in listOf(
            tags.drop(1),
            tags.dropLast(1),
            tags.filterNot { it == listOf("L", "MIME") },
            tags.filterNot { it == listOf("L", "ISO-639-1") },
            tags.dropLast(1) + listOf(listOf("l", "en", "MIME")),
            tags.dropLast(1) + listOf(listOf("l", "xx", "ISO-639-1")),
            tags + listOf(listOf("title", "Extra")),
            listOf(listOf("r", "file:///private", "source")) + tags.drop(1),
            tags.take(1) + listOf(listOf("r", "https://other.example/book", "source")) + tags.drop(1),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                HighlightEventFactory.unsignedJson(draft.copy(tags = invalid))
            }
        }
    }

    @Test
    fun longUnicodeCitationsKeepTheIsbnSeparateFromTheTextReference() {
        val long = "雪".repeat(319) + "🌙" + "雪".repeat(180)
        val book = imported.copy(title = long, author = long, publisher = long)
        val citation = EpubCitation.from(book, "9780306406157").copy(chapter = long)
        val source = EpubHighlightSource(book.id, 4, citation)
        val draft = HighlightEventFactory.createEpub(author, source, "Snow", createdAt = createdAt)
        assertEquals(source.citation, draft.tags.first()[1])
        assertEquals(source.citation, source.citation.toByteArray().decodeToString())
        assertTrue(source.citation.toByteArray().size <= 4096)
        assertFalse(source.citation.contains("9780306406157"))
        assertEquals(listOf("i", "isbn:9780306406157"), draft.tags[1])
        assertEquals(listOf("k", "isbn"), draft.tags[2])
        HighlightEventFactory.unsignedJson(draft)
    }

    @Test
    fun highlightContextDoesNotSplitSurrogatePairsAtEitherEnd() {
        val emoji = "🌙"
        val padding = "a".repeat(239)
        val text = "$emoji${padding}x$padding$emoji"
        val start = text.indexOf('x')
        assertEquals("${padding}x$padding", HighlightAnchors.context(text, start, start + 1))
    }

    private fun chapter(): NostrEvent = signChapter(
        NostrEvent(
            createdAt = createdAt,
            kind = BookKinds.PUBLICATION_CONTENT,
            tags = listOf(
                listOf("d", "chapter-one"),
                listOf("r", "https://example.com/source?utm_source=test"),
            ),
            content = "A chapter passage",
            pubkey = author,
        ),
    )

    private fun signChapter(event: NostrEvent): NostrEvent {
        val tagArray = event.tags.map { it.toTypedArray() }.toTypedArray()
        val id = EventHasher.hashId(event.pubkey, event.createdAt, event.kind, tagArray, event.content)
        return event.copy(
            id = id,
            sig = Secp256k1InstanceKotlin.signSchnorr(id.hexBytes(), privateKey, ByteArray(32)).toHex(),
        )
    }
    private fun sign(draft: HighlightEventDraft): NostrEvent {
        val tagArray = draft.tags.map { it.toTypedArray() }.toTypedArray()
        val id = EventHasher.hashId(draft.pubkey, draft.createdAt, draft.kind, tagArray, draft.content)
        return NostrEvent(
            id = id,
            pubkey = draft.pubkey,
            createdAt = draft.createdAt,
            kind = draft.kind,
            tags = draft.tags,
            content = draft.content,
            sig = Secp256k1InstanceKotlin.signSchnorr(id.hexBytes(), privateKey, ByteArray(32)).toHex(),
        )
    }

    private fun json(event: NostrEvent): String = kotlinx.serialization.json.Json.encodeToString(NostrEvent.serializer(), event)

    private fun ByteArray.toHex(): String = joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
    private fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
