package eu.decentnewsroom.bookshelf.ui.narration

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.narration.NarrationControls
import eu.decentnewsroom.bookshelf.narration.NarrationPhase
import eu.decentnewsroom.bookshelf.narration.NarrationVoice
import java.util.Locale

internal class VoiceChoice(val voice: NarrationVoice) {
    val locale: Locale = Locale.forLanguageTag(voice.languageTag)
    val name: String = locale.displayName.ifBlank { voice.languageTag }

    fun matches(query: String): Boolean = name.contains(query, ignoreCase = true) ||
        voice.languageTag.contains(query, ignoreCase = true) || voice.id.contains(query, ignoreCase = true)
}

internal fun narrationVoiceChoices(voices: List<NarrationVoice>, preferred: Locale): List<VoiceChoice> =
    voices.map(::VoiceChoice).sortedWith(compareBy<VoiceChoice> {
        when {
            it.locale == preferred -> 0
            it.locale.language == preferred.language -> 1
            else -> 2
        }
    }.thenBy { it.name }.thenBy { it.voice.id })

/** A matching installed pack comes first. The Android engine always needs an explicit choice. */
internal fun packPriority(voices: List<NarrationVoice>, preferred: Locale, installed: Boolean): Int {
    val matches = voices.any { Locale.forLanguageTag(it.languageTag).language == preferred.language }
    return (if (matches) 0 else 2) + (if (installed) 0 else 1)
}

internal fun filterVoiceChoices(choices: List<VoiceChoice>, language: Locale?, query: String): List<VoiceChoice> {
    val search = query.trim()
    return choices.filter { (language == null || it.locale.language == language.language) && it.matches(search) }
}

@Composable
internal fun VoiceFilter(
    languages: List<Locale>,
    selected: Locale?,
    query: String,
    searchable: Boolean,
    onLanguage: (Locale?) -> Unit,
    onQuery: (String) -> Unit,
) {
    if (languages.size > 1) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selected?.displayLanguage ?: "All languages", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Default.ArrowDropDown, "Filter by language")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text("All languages") },
                    onClick = {
                        expanded = false
                        onLanguage(null)
                    },
                )
                languages.forEach { locale ->
                    DropdownMenuItem(
                        text = { Text(locale.displayLanguage) },
                        onClick = {
                            expanded = false
                            onLanguage(locale)
                        },
                    )
                }
            }
        }
    }
    if (searchable) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Find a voice") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Clear, "Clear search") }
            },
            singleLine = true,
        )
    }
}

@Composable
internal fun VoiceRow(choice: VoiceChoice, checked: Boolean, onSelect: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Row(
            Modifier.fillMaxWidth().selectable(checked, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(checked, onClick = null)
            Column(Modifier.weight(1f)) {
                Text(choice.voice.id, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(choice.name, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun VoiceActions(
    controls: NarrationControls,
    engine: String,
    voice: NarrationVoice?,
    action: String,
    onListen: ((String, NarrationVoice) -> Unit)?,
) {
    val state by controls.state.collectAsStateWithLifecycle()
    val preview = state.takeIf { it.isPreview && it.engineName == engine && it.voice == voice }
    val active = preview != null && preview.phase != NarrationPhase.Completed && preview.phase != NarrationPhase.Failed
    val preparing = preview?.phase == NarrationPhase.Initializing || preview?.phase == NarrationPhase.Buffering
    HorizontalDivider()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val message = when {
            voice == null -> "Choose a voice to hear a sample."
            preview?.error != null -> preview.error.message()
            preparing -> "Preparing ${voice.id}…"
            preview?.phase == NarrationPhase.Paused -> "Sample paused"
            active -> "Previewing ${voice.id}"
            else -> "Preview replaces current playback."
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview?.phase == NarrationPhase.Playing) VoicePulse(preview.phase)
            Text(
                message,
                color = if (preview?.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = voice != null,
                onClick = {
                    if (active) controls.stopPreview()
                    else if (voice != null) controls.preview(engine, voice)
                },
            ) {
                if (preparing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(if (active) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (active) "Stop sample" else "Preview")
            }
            if (onListen != null) {
                Button(
                    enabled = voice != null,
                    onClick = { if (voice != null) onListen(engine, voice) },
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) { Text(action) }
            }
        }
    }
}
