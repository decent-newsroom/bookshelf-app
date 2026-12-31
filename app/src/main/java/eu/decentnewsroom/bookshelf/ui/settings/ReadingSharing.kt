package eu.decentnewsroom.bookshelf.ui.settings

import androidx.annotation.StringRes
import eu.decentnewsroom.bookshelf.R
import eu.decentnewsroom.bookshelf.data.reading.ReadingPrivacy
import eu.decentnewsroom.bookshelf.data.reading.ReadingState

/** All switches read as "on means publish", independent of the stored preference polarity. */
internal enum class ReadingSharing(
    @param:StringRes val label: Int,
    @param:StringRes val detail: Int,
    @param:StringRes val confirmation: Int,
) {
    ReadingList(R.string.privacy_publish_reading, R.string.privacy_reading_detail, R.string.privacy_confirm_reading),
    Finished(R.string.privacy_publish_finished, R.string.privacy_finished_detail, R.string.privacy_confirm_finished),
    Labels(R.string.privacy_publish_labels, R.string.privacy_labels_detail, R.string.privacy_confirm_labels);

    fun isPublic(preferences: ReadingPrivacy): Boolean = when (this) {
        ReadingList -> !preferences.readingDeviceOnly
        Finished -> !preferences.finishedDeviceOnly
        Labels -> preferences.publishLabels
    }

    fun setPublic(actions: SettingsActions, publish: Boolean, coordinates: Set<String> = emptySet()) {
        when (this) {
            ReadingList -> actions.setReadingPrivacy(!publish, null, coordinates)
            Finished -> actions.setReadingPrivacy(null, !publish, coordinates)
            Labels -> actions.setPublishLabels(publish)
        }
    }

    fun privateEntries(reading: ReadingState): Sequence<SharingEntry> = when (this) {
        ReadingList -> reading.tracked.asSequence().filterNot { it.isPublic }.map {
            SharingEntry(it.bookCoordinate, it.book?.title ?: it.bookCoordinate)
        } + reading.privateReadingRemovals.asSequence().map {
            SharingEntry(it.bookCoordinate, it.book?.title ?: it.bookCoordinate, removal = true)
        }
        Finished -> reading.finished.asSequence().filterNot { it.isPublic }.map {
            SharingEntry(it.bookCoordinate, it.book?.title ?: it.bookCoordinate)
        }
        Labels -> emptySequence() // All account labels are included together.
    }
}

internal data class SharingEntry(val coordinate: String, val title: String, val removal: Boolean = false)
