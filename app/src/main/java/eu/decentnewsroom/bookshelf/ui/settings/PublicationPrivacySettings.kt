@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package eu.decentnewsroom.bookshelf.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.R
import eu.decentnewsroom.bookshelf.ui.components.SecondaryButton
import eu.decentnewsroom.bookshelf.ui.tutorials.TutorialTopic

internal fun LazyListScope.privacyGuide(
    @StringRes title: Int,
    @StringRes body: Int,
    @StringRes help: Int,
    topic: TutorialTopic,
    onOpenTutorial: (TutorialTopic) -> Unit,
) {
    sectionTitle(title)
    item { Text(stringResource(body), style = MaterialTheme.typography.bodyMedium) }
    item {
        SecondaryButton(
            onClick = { onOpenTutorial(topic) },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(help)) }
    }
}

/** Both queues span the whole device. Only Storage & Offline offers manual completion. */
internal fun LazyListScope.pendingPublications(
    state: SettingsUiState,
    retryNow: () -> Unit,
    clearPending: (() -> Unit)? = null,
) {
    sectionTitle(R.string.privacy_pending_on_device)
    item {
        val highlights = state.pendingHighlightCount
        val reviews = state.pendingReviewCount
        Text(
            stringResource(
                R.string.privacy_pending_summary,
                if (state.highlightReadError == null) pluralStringResource(R.plurals.privacy_pending_highlights, highlights, highlights)
                else stringResource(R.string.privacy_highlights_unavailable),
                if (state.reviewReadError == null) pluralStringResource(R.plurals.privacy_pending_reviews, reviews, reviews)
                else stringResource(R.string.privacy_reviews_unavailable),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    listOfNotNull(state.highlightReadError, state.reviewReadError).forEach { error ->
        item { Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
    state.publicationMessage?.let { message ->
        item { Text(message, style = MaterialTheme.typography.bodySmall) }
    }
    if (!state.hasPendingPublications) return

    item { Text(stringResource(R.string.privacy_pending_visibility), style = MaterialTheme.typography.bodySmall) }
    if (!state.isOnline) {
        item {
            val offline = if (state.localRelayUrl == null) R.string.privacy_pending_offline else R.string.privacy_pending_local
            Text(stringResource(offline), style = MaterialTheme.typography.bodySmall)
        }
    }
    item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = retryNow,
                enabled = state.canRetryPublications,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(if (state.isRetrying) R.string.privacy_retrying else R.string.privacy_retry_publications))
            }
            if (clearPending != null) {
                SecondaryButton(
                    onClick = clearPending,
                    enabled = !state.isRetrying && !state.isClearingPending,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(if (state.isClearingPending) R.string.privacy_clearing else R.string.privacy_clear_pending))
                }
            }
        }
    }
    if (clearPending != null) {
        item { Text(stringResource(R.string.privacy_clear_explanation), style = MaterialTheme.typography.bodySmall) }
    }
    if (state.pendingHighlightCount > 0) {
        item { Text(stringResource(R.string.privacy_pending_chapter), style = MaterialTheme.typography.bodySmall) }
    }
    items(state.pendingHighlightDetails) { Text(it, style = MaterialTheme.typography.bodySmall) }
    items(state.pendingReviewDetails) { Text(it, style = MaterialTheme.typography.bodySmall) }
}
