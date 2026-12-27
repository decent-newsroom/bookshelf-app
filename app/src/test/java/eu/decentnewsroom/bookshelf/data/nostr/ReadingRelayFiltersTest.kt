package eu.decentnewsroom.bookshelf.data.nostr

import eu.decentnewsroom.bookshelf.domain.BookKinds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingRelayFiltersTest {
    @Test
    fun personalLabelAndDeletionQueriesAreAuthorScopedAndPaged() {
        val pubkey = "A".repeat(64)
        val labels = personalLabelHistoryFilter(pubkey, BookKinds.FINISHED_LABEL, 100, 100, 251)
        assertEquals(listOf(pubkey.lowercase()), labels.authors)
        assertEquals(listOf(BookKinds.FINISHED_LABEL), labels.kinds)
        assertEquals(mapOf("L" to listOf("ugc")), labels.tags)
        assertEquals(100L, labels.until)
        assertEquals(100L, labels.since)
        assertEquals(251, labels.limit)
        val deletions = personalLabelHistoryFilter(pubkey, 5)
        assertEquals(listOf(5), deletions.kinds)
        assertEquals(emptyMap<String, List<String>>(), deletions.tags)
        assertEquals(250, deletions.limit)
    }

    @Test
    fun finishedHistoryPagesUseInclusiveTimestampBoundariesAndAuthor() {
        val pubkey = "A".repeat(64)
        val first = finishedLabelsFilter(pubkey)
        assertEquals(listOf(BookKinds.FINISHED_LABEL), first.kinds)
        assertEquals(listOf(pubkey.lowercase()), first.authors)
        assertEquals(mapOf("l" to listOf("read")), first.tags)
        assertEquals(500, first.limit)
        assertNull(first.until)
        val boundary = finishedLabelsFilter(pubkey, until = 100L, since = 100L, limit = 501)
        assertEquals(100L, boundary.since)
        assertEquals(100L, boundary.until)
        assertEquals(501, boundary.limit)
        assertEquals(99L, finishedLabelsFilter(pubkey, until = 99L).until)
    }
}
