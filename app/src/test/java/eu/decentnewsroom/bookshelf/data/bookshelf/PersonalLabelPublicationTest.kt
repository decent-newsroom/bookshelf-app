package eu.decentnewsroom.bookshelf.data.bookshelf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalLabelPublicationTest {
    private val owner = "a".repeat(64)
    private val other = "b".repeat(64)
    private val labels = PersonalLabelState(owner)

    @Test fun publicationRequiresMatchingOwnersAndOptIn() {
        assertTrue(labels.allowsPublication(owner, owner, true))
        assertFalse(labels.allowsPublication(owner, owner, false))
        assertFalse(labels.allowsPublication(other, owner, true))
        assertFalse(labels.allowsPublication(owner, other, true))
        assertFalse(labels.allowsPublication(null, owner, true))
        assertFalse(PersonalLabelState().allowsPublication(null, null, true))
    }

    @Test fun interruptedImportOrStoreErrorBlocksPublication() {
        assertFalse(labels.copy(importPending = true).allowsPublication(owner, owner, true))
        assertFalse(labels.copy(error = "Unavailable").allowsPublication(owner, owner, true))
    }
}
