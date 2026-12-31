package eu.decentnewsroom.bookshelf.ui.settings

import eu.decentnewsroom.bookshelf.data.reading.FinishedBook
import eu.decentnewsroom.bookshelf.data.reading.ReadingPrivacy
import eu.decentnewsroom.bookshelf.data.reading.ReadingState
import eu.decentnewsroom.bookshelf.data.reading.TrackedBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingSharingTest {
    @Test
    fun allSwitchesDefaultToOffAndReflectTheExistingAccountPreferences() {
        val defaults = ReadingPrivacy()
        assertTrue(ReadingSharing.entries.none { it.isPublic(defaults) })
        val preferences = defaults.copy(readingDeviceOnly = false, publishLabels = true)
        assertEquals(
            listOf(ReadingSharing.ReadingList, ReadingSharing.Labels),
            ReadingSharing.entries.filter { it.isPublic(preferences) },
        )
        assertTrue(ReadingSharing.Finished.isPublic(defaults.copy(finishedDeviceOnly = false)))
    }

    @Test
    fun eachSwitchChangesOnlyItsOwnSettingAndForwardsTheExplicitSelection() {
        val changes = mutableListOf<Triple<Boolean?, Boolean?, Set<String>>>()
        val labels = mutableListOf<Boolean>()
        val actions = SettingsActions(
            setReadingPrivacy = { reading, finished, selected -> changes.add(Triple(reading, finished, selected)) },
            setPublishLabels = { labels.add(it) },
        )

        ReadingSharing.ReadingList.setPublic(actions, true, setOf("track", "remove"))
        ReadingSharing.ReadingList.setPublic(actions, false)
        ReadingSharing.Finished.setPublic(actions, true, setOf("finished"))
        ReadingSharing.Finished.setPublic(actions, false)
        ReadingSharing.Labels.setPublic(actions, true)
        ReadingSharing.Labels.setPublic(actions, false)

        assertEquals(
            listOf(
                Triple(false, null, setOf("track", "remove")),
                Triple(true, null, emptySet<String>()),
                Triple(null, false, setOf("finished")),
                Triple(null, true, emptySet<String>()),
            ),
            changes,
        )
        assertEquals(listOf(true, false), labels)
    }

    @Test
    fun previewsExcludePublicEntriesAndDistinguishRemovalsFromBooks() {
        val tracked = TrackedBook("local", position = 1, total = 4, updatedAt = 1)
        val reading = ReadingState(
            tracked = listOf(tracked, tracked.copy(bookCoordinate = "public", isPublic = true)),
            privateReadingRemovals = listOf(tracked.copy(bookCoordinate = "removed")),
            finished = listOf(
                FinishedBook("finished", finishedAt = 2),
                FinishedBook("imported", finishedAt = 3, isPublic = true),
            ),
        )

        assertEquals(
            listOf(SharingEntry("local", "local"), SharingEntry("removed", "removed", removal = true)),
            ReadingSharing.ReadingList.privateEntries(reading).toList(),
        )
        assertEquals(listOf(SharingEntry("finished", "finished")), ReadingSharing.Finished.privateEntries(reading).toList())
        assertTrue(ReadingSharing.Labels.privateEntries(reading).none())
    }
}
