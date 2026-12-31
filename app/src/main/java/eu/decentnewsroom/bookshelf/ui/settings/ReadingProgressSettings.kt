package eu.decentnewsroom.bookshelf.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.R
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialTopic

@Composable
internal fun ReadingProgressSettings(
    state: SettingsUiState,
    actions: SettingsActions,
    account: AccountSettingsState,
    onRetryReading: () -> Unit,
    onOpenTutorial: (TutorialTopic) -> Unit,
) {
    val reading = state.readingState
    val canPublish = state.readingReady && state.signerSession != null
    // Never carry a publication preview or its selection across signer changes.
    var preview by remember(state.signerSession, state.readingReady) { mutableStateOf<ReadingSharing?>(null) }

    SettingsScaffold(stringResource(R.string.privacy_title)) {
        privacyGuide(
            R.string.privacy_track_title, R.string.privacy_track_body, R.string.tutorial_tracking_help,
            TutorialTopic.TrackingProgress, onOpenTutorial,
        )
        sectionTitle(R.string.privacy_sharing)
        item {
            val message = when {
                !state.readingReady -> R.string.privacy_switching
                state.signerSession == null -> R.string.privacy_signed_out
                else -> R.string.privacy_signed_in
            }
            Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
        }
        ReadingSharing.entries.forEach { setting ->
            val publish = canPublish && setting.isPublic(reading.preferences)
            item {
                ReadingPrivacyToggle(setting, publish, enabled = canPublish) { checked ->
                    if (checked) preview = setting else setting.setPublic(actions, false)
                }
            }
            if (publish && setting == ReadingSharing.Labels) {
                item {
                    SecondaryButton(onClick = actions.retryLabelPublication, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.privacy_retry_labels))
                    }
                }
            } else if (publish && setting.privateEntries(reading).any()) {
                item {
                    SecondaryButton(onClick = { preview = setting }, modifier = Modifier.heightIn(min = 48.dp)) {
                        val label = if (setting == ReadingSharing.ReadingList) R.string.privacy_share_reading
                            else R.string.privacy_share_finished
                        Text(stringResource(label))
                    }
                }
            }
        }

        val sharingLists = !reading.preferences.readingDeviceOnly || !reading.preferences.finishedDeviceOnly
        if (canPublish && reading.pendingCount > 0) {
            item {
                val status = if (sharingLists) R.string.privacy_pending_reading else R.string.privacy_paused_reading
                Text(stringResource(status, reading.pendingCount), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (canPublish && sharingLists) {
            item {
                Button(
                    onClick = onRetryReading,
                    enabled = !reading.isSyncing && !account.isPublishing,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(if (reading.isSyncing) R.string.privacy_syncing else R.string.privacy_sync)) }
            }
        }
        listOfNotNull(reading.error, state.privacyError).forEach { error ->
            item { Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }

        privacyGuide(
            R.string.privacy_highlights, R.string.privacy_highlights_body, R.string.privacy_highlights_help,
            TutorialTopic.Highlights, onOpenTutorial,
        )
        privacyGuide(
            R.string.privacy_reviews, R.string.privacy_reviews_body, R.string.privacy_reviews_help,
            TutorialTopic.Reviews, onOpenTutorial,
        )
        pendingPublications(state, actions.retryPending)
    }

    preview?.let { setting ->
        SharingConfirmation(
            setting = setting,
            alreadyPublic = setting.isPublic(reading.preferences),
            entries = setting.privateEntries(reading).toList(),
            onConfirm = { selected ->
                setting.setPublic(actions, true, selected)
                preview = null
            },
            onDismiss = { preview = null },
        )
    }
}

@Composable
internal fun ReadingPrivacyToggle(
    setting: ReadingSharing,
    publish: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
            value = publish,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onChange,
        ).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(setting.label), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(setting.detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = publish, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun SharingConfirmation(
    setting: ReadingSharing,
    alreadyPublic: Boolean,
    entries: List<SharingEntry>,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(setting) { mutableStateOf(emptySet<SharingEntry>()) }
    // A book can leave a list or become a removal while the dialog is open.
    val currentSelection = entries.filter { it in selected }.mapTo(mutableSetOf()) { it.coordinate }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(setting.label)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!alreadyPublic) item { Text(stringResource(setting.confirmation)) }
                if (entries.isNotEmpty()) item { Text(stringResource(R.string.privacy_select_entries)) }
                else if (alreadyPublic) item { Text(stringResource(R.string.privacy_no_entries)) }
                items(entries, key = { it.coordinate }) { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                            value = entry in selected,
                            role = Role.Checkbox,
                            onValueChange = { checked -> selected = if (checked) selected + entry else selected - entry },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = entry in selected, onCheckedChange = null)
                        Text(
                            if (entry.removal) stringResource(R.string.privacy_remove_book, entry.title) else entry.title,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !alreadyPublic || currentSelection.isNotEmpty(),
                onClick = { onConfirm(currentSelection) },
            ) {
                Text(stringResource(if (alreadyPublic) R.string.privacy_publish_selected else R.string.privacy_enable))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.privacy_cancel)) } },
    )
}
