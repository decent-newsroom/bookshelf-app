package eu.decentnewsroom.bookshelf.ui.audiobook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton

private val playbackSpeeds = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackSettingsSheet(
    speed: Float,
    autoPlay: Boolean,
    onSpeedChanged: (Float) -> Unit,
    onAutoPlayChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Playback settings",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                BackCloseButton(onClick = onDismiss, close = true)
            }
            PlaybackSettingsControls(speed, autoPlay, onSpeedChanged, onAutoPlayChanged)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackSettingsControls(
    speed: Float,
    autoPlay: Boolean,
    onSpeedChanged: (Float) -> Unit,
    onAutoPlayChanged: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Playback speed", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            playbackSpeeds.forEach { option ->
                FilterChip(
                    selected = speed == option,
                    onClick = { onSpeedChanged(option) },
                    label = { Text("${option}×") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = autoPlay, role = Role.Switch, onValueChange = onAutoPlayChanged)
                .heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Auto-play next chapter", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = autoPlay, onCheckedChange = null)
        }
    }
}
