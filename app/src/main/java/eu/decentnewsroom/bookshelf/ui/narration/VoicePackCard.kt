package eu.decentnewsroom.bookshelf.ui.narration

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.narration.ESPEAK_BYTES
import eu.decentnewsroom.bookshelf.narration.VoicePack
import eu.decentnewsroom.bookshelf.narration.VoicePackControls
import eu.decentnewsroom.bookshelf.narration.VoicePackPhase
import eu.decentnewsroom.bookshelf.narration.VoicePackState

@Composable
internal fun VoicePackCard(
    controls: VoicePackControls,
    pack: VoicePack,
    state: VoicePackState,
    sharesData: Boolean,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var licenseFailed by remember(pack.id) { mutableStateOf(false) }
    var remove by remember(pack.id, state.phase, state.inUse) { mutableStateOf(false) }
    val installed = state.phase == VoicePackPhase.Installed
    val bytes = if (sharesData) pack.installedBytes - ESPEAK_BYTES else pack.installedBytes
    val size = Formatter.formatShortFileSize(context, bytes)
    val download = Formatter.formatShortFileSize(context, pack.downloadBytes)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (installed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (installed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (installed) Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                val title = when (state.phase) {
                    VoicePackPhase.Checking -> "Checking installation…"
                    VoicePackPhase.Available -> if (pack.isPiper) "Offline voice" else "Offline voice pack"
                    VoicePackPhase.Downloading -> "Downloading…"
                    VoicePackPhase.Installing -> "Installing…"
                    VoicePackPhase.Installed -> if (state.inUse) "In use · $size" else "Installed · $size"
                    VoicePackPhase.Failed -> "Voice pack unavailable"
                    VoicePackPhase.Removing -> "Removing…"
                }
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Text(if (pack.isPiper) pack.name else pack.languages, style = MaterialTheme.typography.bodyMedium)
            if (state.phase == VoicePackPhase.Available) {
                Text("Speech runs on this phone. No separate speech app is needed.", style = MaterialTheme.typography.bodySmall)
            }
            when (state.phase) {
                VoicePackPhase.Downloading -> {
                    val progress = (state.downloadedBytes.toFloat() / pack.downloadBytes.coerceAtLeast(1)).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text("${Formatter.formatShortFileSize(context, state.downloadedBytes)} of $download", style = MaterialTheme.typography.bodySmall)
                }
                VoicePackPhase.Checking, VoicePackPhase.Installing, VoicePackPhase.Removing ->
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                VoicePackPhase.Available, VoicePackPhase.Failed -> {
                    val storage = if (sharesData) "$size additional storage" else "$size installed"
                    Text("$download download · $storage", style = MaterialTheme.typography.bodySmall)
                }
                VoicePackPhase.Installed -> Unit
            }
            if (sharesData) {
                val common = Formatter.formatShortFileSize(context, ESPEAK_BYTES)
                Text("Shares $common of pronunciation data with other voices.", style = MaterialTheme.typography.bodySmall)
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (!installed && pack.license.startsWith("OpenRAIL", ignoreCase = true)) {
                Text("This license restricts certain uses. Review its terms before downloading.", style = MaterialTheme.typography.bodyMedium)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { licenseFailed = runCatching { uriHandler.openUri(pack.licenseUrl) }.isFailure }) {
                    Text(if (pack.isPiper) pack.license else "Model license · ${pack.license}")
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, "Open terms", Modifier.size(16.dp))
                }
                when (state.phase) {
                    VoicePackPhase.Available, VoicePackPhase.Failed -> {
                        Button(onClick = { controls.install(pack.id) }, enabled = !state.inUse) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.phase == VoicePackPhase.Failed) "Retry download" else "Download")
                        }
                        if (state.phase == VoicePackPhase.Failed) {
                            TextButton(onClick = { remove = true }, enabled = !state.inUse) { Text("Remove files") }
                        }
                    }
                    VoicePackPhase.Downloading, VoicePackPhase.Installing ->
                        OutlinedButton(onClick = { controls.cancel(pack.id) }) { Text("Cancel") }
                    VoicePackPhase.Installed ->
                        OutlinedButton(onClick = { remove = true }, enabled = !state.inUse) { Text("Remove") }
                    VoicePackPhase.Checking, VoicePackPhase.Removing -> Unit
                }
            }
            if (licenseFailed) Text("Couldn’t open the license. ${pack.licenseUrl}", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (remove) {
        AlertDialog(
            onDismissRequest = { remove = false },
            title = { Text("Remove ${pack.name}?") },
            text = { Text("You can download ${pack.name} again later.") },
            confirmButton = {
                TextButton(onClick = {
                    remove = false
                    controls.remove(pack.id)
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { remove = false }) { Text("Cancel") } },
        )
    }
}
