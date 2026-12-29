package eu.decentnewsroom.bookshelf.data.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlossomLinkTest {
    private val hash = "ab".repeat(32)

    @Test fun acceptsBlobLinksWithOptionalExtensionAndQuery() {
        assertEquals(hash, blossomHash(" https://blossom.example/$hash.epub?token=123 "))
        assertEquals(hash, blossomHash("https://blossom.example/${hash.uppercase()}"))
    }

    @Test fun rejectsNonHttpsCredentialsAndInvalidAddresses() {
        assertNull(blossomHash("http://blossom.example/$hash"))
        assertNull(blossomHash("https://user:pass@blossom.example/$hash"))
        assertNull(blossomHash("https://blossom.example/not-a-hash.epub"))
        assertNull(blossomHash("https://blossom.example/$hash/other"))
    }
}
