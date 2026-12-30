package eu.decentnewsroom.bookshelf.ui.narration

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.decentnewsroom.bookshelf.narration.VoicePack
import eu.decentnewsroom.bookshelf.narration.VoicePackPhase
import eu.decentnewsroom.bookshelf.narration.VoicePackState
import java.util.Locale

/** Never silently substitute a different language for a book. Catalogue order breaks regional ties. */
internal fun suggestedPiperId(
    locales: Map<String, Locale>,
    installed: Set<String>,
    book: Locale?,
    device: Locale,
): String? {
    val preferred = (book ?: device).stripExtensions()
    val matches = locales.filterValues { it.language == preferred.language }
    if (matches.isEmpty()) {
        if (book != null) return null
        return locales.keys.firstOrNull { it in installed }
    }
    return matches.keys.minWithOrNull(
        compareBy<String> { matches.getValue(it) != preferred }
            .thenBy { it !in installed }
            .thenBy { matches.getValue(it).country != preferred.country }
            .thenBy { matches.getValue(it).country != device.country },
    )
}

@Composable
internal fun PiperSelector(
    packs: List<VoicePack>,
    locales: Map<String, Locale>,
    states: Map<String, VoicePackState>,
    selectedId: String?,
    onSelected: (String) -> Unit,
) {
    val context = LocalContext.current
    val installed = packs.filter { states[it.id]?.phase == VoicePackPhase.Installed }.mapTo(mutableSetOf()) { it.id }
    val options = remember(packs, installed) {
        packs.sortedWith(compareBy<VoicePack> { it.id !in installed }.thenBy { locales.getValue(it.id).displayName })
    }
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("One download per voice · ${installed.size} installed", style = MaterialTheme.typography.bodyMedium)
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(
                    selectedId?.let { locales[it]?.displayName } ?: "Choose a language and region",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                )
                Icon(Icons.Default.ArrowDropDown, "Choose a Piper voice")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    val phase = states[option.id]?.phase ?: VoicePackPhase.Checking
                    val active = option.id == selectedId
                    val status = when (phase) {
                        VoicePackPhase.Available -> Formatter.formatShortFileSize(context, option.downloadBytes)
                        VoicePackPhase.Installed -> "Installed"
                        VoicePackPhase.Downloading -> "Downloading…"
                        VoicePackPhase.Installing -> "Installing…"
                        VoicePackPhase.Checking -> "Checking…"
                        VoicePackPhase.Removing -> "Removing…"
                        VoicePackPhase.Failed -> "Retry"
                    }
                    DropdownMenuItem(
                        modifier = Modifier.heightIn(min = 60.dp).semantics { selected = active },
                        leadingIcon = {
                            when (phase) {
                                VoicePackPhase.Installed -> Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                                VoicePackPhase.Available -> Icon(Icons.Default.Download, "Available to download")
                                VoicePackPhase.Failed -> Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                                else -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                        },
                        text = {
                            Column {
                                Text(
                                    locales.getValue(option.id).displayName,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                )
                                Text("${option.voices.single().id} · $status", style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelected(option.id)
                        },
                    )
                }
            }
        }
    }
}
