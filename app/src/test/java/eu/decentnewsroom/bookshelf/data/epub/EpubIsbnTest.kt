package eu.decentnewsroom.bookshelf.data.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpubIsbnTest {
    @Test
    fun preservesTheSuppliedIsbnLengthAndNormalizesCommonPrefixesAndSeparators() {
        assertEquals("080442957X", normalizeIsbn(" ISBN-10: 0-8044-2957-x "))
        assertEquals("0306406152", normalizeIsbn("isbn:0 306 40615 2"))
        assertEquals("9780306406157", normalizeIsbn("URN:ISBN:978-0-306-40615-7"))
        assertEquals("9791090636071", normalizeIsbn("ISBN 13: 979\u201110\u201190636\u201107\u20111"))
        assertEquals("9780140328721", normalizeIsbn("eISBN 978\u00a00\u00a014\u00a0032872\u00a01"))
    }

    @Test
    fun rejectsInvalidChecksumsOtherIdentifierTypesAndPartialMatches() {
        for (invalid in listOf(
            "", "0000000000", "9780306406158", "0804429579", "030640615X", "978030640615X",
            "X804429570", "ISBN-10: 9780306406157", "ISBN-13: 0306406152",
            "4006381333931", "9790060115615", "urn:uuid:9780306406157", "ISBN: 9780306406157 more",
            "https://example.org/9780306406157", "book-9780306406157", "9780306406157.epub",
        )) assertNull(invalid, normalizeIsbn(invalid))
    }
}
