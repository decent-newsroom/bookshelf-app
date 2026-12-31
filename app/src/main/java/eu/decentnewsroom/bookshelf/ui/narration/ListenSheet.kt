package eu.decentnewsroom.bookshelf.ui.narration

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.narration.*
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

internal enum class ListenStart(val label: String, val action: String) {
    Here("From here", "Listen from here"),
    Chapter("Chapter start", "Listen from start"),
    Resume("Resume listening", "Resume"),
}

internal fun NarrationChapter.startChoices(saved: NarrationAnchor?) = buildList {
    if (startOffset != null) add(ListenStart.Here)
    add(ListenStart.Chapter)
    if (saved != null && saved.matches(publication, saved.occurrence) &&
        (saved.occurrence == occurrence || source != null)
    ) add(ListenStart.Resume)
}

/** Resolve a different chapter only after the user picks a voice and presses Resume. */
internal suspend fun NarrationChapter.listeningTarget(start: ListenStart, saved: NarrationAnchor?): NarrationChapter {
    if (start !in startChoices(saved)) throw NarrationException(NarrationError.ChapterUnavailable)
    return when (start) {
        ListenStart.Here -> copy(startAnchor = null)
        ListenStart.Chapter -> copy(startOffset = null, startAnchor = null)
        ListenStart.Resume -> {
            val anchor = requireNotNull(saved)
            val target = if (occurrence == anchor.occurrence) this else source?.at(anchor.occurrence)
            if (target == null || !anchor.matches(target.publication, target.occurrence)) {
                throw NarrationException(NarrationError.ChapterUnavailable)
            }
            target.copy(startOffset = null, startAnchor = anchor)
        }
    }
}

private class ListenRequest(val engine: String, val voice: NarrationVoice)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListenSheet(
    controls: NarrationControls,
    chapters: List<NarrationChapter?>,
    onDismiss: () -> Unit,
    beforeStart: () -> Unit,
) {
    // When the last few sections fit on one screen they cannot all scroll to the top.
    // Always start on the reader's actual target, even when it is unavailable.
    var chosenOccurrence by rememberSaveable { mutableStateOf<String?>(null) }
    val chapter = if (chosenOccurrence == null) chapters.firstOrNull()
        else chapters.firstOrNull { it?.occurrence == chosenOccurrence }
    val saved = remember(controls, chapter?.publication) {
        chapter?.let { controls.bookmarks.listening(it.publication) }
    }
    val options = chapter?.startChoices(saved).orEmpty()
    var choice by rememberSaveable(chapter?.occurrence, chapter?.revision) { mutableStateOf<ListenStart?>(null) }
    val start = choice?.takeIf { it in options } ?: options.firstOrNull()
    // Never replay a tap (or fetch) after recreation. Leaving the sheet cancels a pending lookup.
    var request by remember(chapter?.occurrence, chapter?.revision, start) { mutableStateOf<ListenRequest?>(null) }
    var problem by remember { mutableStateOf<NarrationError?>(null) }
    fun close() {
        request = null
        onDismiss()
    }
    ModalBottomSheet(onDismissRequest = ::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        VoiceChooser(controls, chapter, action = start?.action ?: "Listen", onListen = { engine, voice ->
            if (chapter != null && request == null) request = ListenRequest(engine, voice)
        }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Headphones, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    "Listen", Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                )
                BackCloseButton(onClick = ::close, close = true)
            }
            if (chapters.any { it != null && it.occurrence != chapter?.occurrence }) {
                var expanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(chapter?.chapterTitle ?: "Choose a visible chapter", Modifier.weight(1f),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.ArrowDropDown, "Choose a visible chapter")
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        chapters.filterNotNull().forEach { candidate ->
                            DropdownMenuItem(
                                text = { Text(candidate.chapterTitle, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                onClick = {
                                    chosenOccurrence = candidate.occurrence
                                    expanded = false
                                },
                            )
                        }
                    }
                }
            } else if (chapter != null) {
                Text(chapter.chapterTitle, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (options.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { option ->
                        FilterChip(
                            selected = option == start,
                            onClick = { choice = option },
                            label = { Text(option.label) },
                        )
                    }
                }
            }
            if (chapter?.source != null) {
                Text(
                    if (start == ListenStart.Resume) "Continues from your last listening position in this book."
                    else "Listening continues across chapters.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    if (chapter != null && start != null) request?.let { selected ->
        LaunchedEffect(selected) {
            val target = try {
                chapter.listeningTarget(start, saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                if (request === selected) {
                    problem = (error as? NarrationException)?.reason ?: NarrationError.ChapterUnavailable
                    request = null
                }
                return@LaunchedEffect
            }
            ensureActive()
            if (request !== selected) return@LaunchedEffect
            beforeStart()
            controls.start(target, selected.engine, selected.voice)
            close()
        }
        if (start == ListenStart.Resume && saved?.occurrence != chapter.occurrence) {
            AlertDialog(
                onDismissRequest = { request = null },
                title = { Text("Opening saved chapter…") },
                text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
                confirmButton = { TextButton(onClick = { request = null }) { Text("Cancel") } },
            )
        }
    }
    problem?.let { error ->
        AlertDialog(
            onDismissRequest = { problem = null },
            title = { Text("Couldn’t start listening") },
            text = { Text(error.message()) },
            confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } },
        )
    }
}

@Composable
internal fun NarrationSettings(controls: NarrationControls) {
    VoiceChooser(controls, chapter = null, onListen = null) {
        Text(
            "Narration", Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
        )
        Text("Download a Piper voice for offline listening, or choose a multilingual pack. In a book, open Listen to start or resume narration.")
    }
}

@Composable
private fun VoiceChooser(
    controls: NarrationControls,
    chapter: NarrationChapter?,
    action: String = "Listen",
    onListen: ((String, NarrationVoice) -> Unit)?,
    header: @Composable () -> Unit,
) {
    val packs = controls.voicePacks
    val focus = LocalFocusManager.current
    val states by packs.state.collectAsStateWithLifecycle()
    val language = remember(chapter?.language) {
        chapter?.language?.let { Locale.forLanguageTag(it.trim().replace('_', '-')) }
            ?.takeIf { it.language.length in 2..3 }
    }
    val device = Locale.getDefault()
    val preferred = language ?: device
    val ready = chapter != null || onListen == null
    // Restore only the local browsing selection. Android discovery and playback always require a tap.
    var optionalId by rememberSaveable { mutableStateOf<String?>(null) }
    var android by remember { mutableStateOf(false) }
    fun selectLocal(id: String?) {
        android = false
        optionalId = id
    }
    val piper = remember(packs) { packs.catalogue.filter { it.isPiper } }
    val optional = remember(packs) { packs.catalogue.filterNot { it.isPiper } }
    val locales = remember(piper) {
        piper.associate { it.id to Locale.forLanguageTag(it.voices.single().languageTag) }
    }
    // Choose once, after startup checks. Finishing another download must never change this selection.
    val checked = piper.all { (states[it.id]?.phase ?: VoicePackPhase.Checking) != VoicePackPhase.Checking }
    val installed = states.filterValues { it.phase == VoicePackPhase.Installed }.keys
    val suggested = remember(locales, language, device, checked) {
        if (checked) suggestedPiperId(locales, installed, language, device) else null
    }
    var chosenPiper by rememberSaveable(locales, language) { mutableStateOf<String?>(null) }
    val selectedId = chosenPiper?.takeIf { it in locales } ?: suggested
    val selectedOptional = optional.firstOrNull { it.id == optionalId }
    val individual = !android && selectedOptional == null
    val pack = when {
        android -> null
        individual -> piper.firstOrNull { it.id == selectedId }
        else -> selectedOptional
    }
    val unsupported = locales.values.none { it.language == preferred.language }
    val alternative = remember(optional, preferred, unsupported, installed) {
        if (!unsupported) null
        else optional.map { it to packPriority(it.voices, preferred, it.id in installed) }
            .filter { it.second < 2 }.minByOrNull { it.second }?.first
    }
    val downloading = piper.filter {
        val phase = states[it.id]?.phase
        phase == VoicePackPhase.Downloading || phase == VoicePackPhase.Installing
    }
    val packState = pack?.let { states[it.id] } ?: VoicePackState()
    val sharesData = pack?.usesEspeak == true && packs.catalogue.any {
        it.usesEspeak && it.id != pack.id && it.id in installed
    }
    var attempt by remember { mutableIntStateOf(0) }
    var system by remember(android, attempt) { mutableStateOf<NarrationVoices?>(null) }
    var failure by remember(android, attempt) { mutableStateOf<NarrationError?>(null) }
    // Never even bind to an external speech engine until the user asks for Android voices.
    LaunchedEffect(controls, android, ready, attempt) {
        if (!android || !ready) return@LaunchedEffect
        try {
            system = controls.discoverVoices()
        } catch (error: NarrationException) {
            failure = error.reason
        }
    }
    val available = when {
        !ready -> null
        android -> system
        pack != null && packState.phase == VoicePackPhase.Installed -> NarrationVoices(pack.id, pack.voices)
        else -> null
    }
    val voices = available?.voices ?: pack?.voices.orEmpty()
    val choices = remember(voices, preferred) { narrationVoiceChoices(voices, preferred) }
    val languages = remember(choices) {
        choices.map { it.locale }.distinctBy { it.language }.sortedBy { it.displayLanguage }
    }
    val matching = languages.firstOrNull { it.language == preferred.language }
    var filterLanguage by remember(choices) { mutableStateOf(matching) }
    var query by remember(choices) { mutableStateOf("") }
    val filtered = remember(choices, filterLanguage, query) {
        filterVoiceChoices(choices, filterLanguage, query)
    }
    var selected by remember(available, chapter?.occurrence, chapter?.revision) { mutableStateOf<NarrationVoice?>(null) }
    val voice = if (pack?.isPiper == true) available?.voices?.singleOrNull() else selected
    DisposableEffect(controls, available?.engineName, voice, chapter?.occurrence, chapter?.revision) {
        onDispose { controls.stopPreview() }
    }

    Column(Modifier.fillMaxWidth()) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { header() } }
            if (!ready) {
                item { Text("Narration is unavailable for this section. Open a loaded chapter with readable text and try again.") }
                return@LazyColumn
            }
            item {
                Text("Voice source", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val piperStatus = when {
                        downloading.isNotEmpty() -> VoicePackPhase.Downloading
                        piper.any { it.id in installed } -> VoicePackPhase.Installed
                        else -> null
                    }
                    VoiceSourceChip("Piper", individual, piperStatus) { selectLocal(null) }
                    optional.forEach { option ->
                        VoiceSourceChip(option.name, pack == option, states[option.id]?.phase) { selectLocal(option.id) }
                    }
                    VoiceSourceChip("Android", android, null) { android = true }
                }
                downloading.filterNot { it.id == pack?.id }.forEach { pending ->
                    TextButton(onClick = {
                        selectLocal(null)
                        chosenPiper = pending.id
                    }) { Text("Show ${pending.voices.single().id} download") }
                }
            }
            if (individual) {
                if (unsupported && preferred.displayLanguage.isNotBlank()) item {
                    Text(
                        "No individual ${preferred.displayLanguage} voice here. Select another language or voice source.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (alternative != null) {
                        TextButton(onClick = { selectLocal(alternative.id) }) {
                            Text("Try ${alternative.name} for ${preferred.displayLanguage}")
                        }
                    }
                }
                item { PiperSelector(piper, locales, states, selectedId) { chosenPiper = it } }
                if (pack == null) {
                    if (!checked) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    return@LazyColumn
                }
                if (language != null && suggested != null) item {
                    Text("Book language · ${language.displayName}", style = MaterialTheme.typography.bodySmall)
                }
                item { VoicePackCard(packs, pack, packState, sharesData) }
                return@LazyColumn
            }
            if (language != null && choices.isNotEmpty()) item {
                Text(
                    if (matching != null) "Book language · ${language.displayLanguage}"
                    else "No ${language.displayLanguage} voice here. Select a different source or language.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            when {
                android -> item { AndroidVoiceStatus(system, failure) { attempt++ } }
                pack != null -> item { VoicePackCard(packs, pack, packState, sharesData) }
                else -> item { Text("Select Android to check for installed voices.") }
            }
            if (choices.isEmpty()) return@LazyColumn
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (available == null) "Explore languages before downloading" else "Choose a voice",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    VoiceFilter(
                        languages, filterLanguage, query, available != null && choices.size > 8,
                        onLanguage = {
                            filterLanguage = it
                            query = ""
                            selected = null
                        },
                        onQuery = {
                            query = it
                            selected = null
                        },
                    )
                }
            }
            if (available == null) {
                item {
                    val count = if (filtered.size == 1) "1 voice" else "${filtered.size} voices"
                    Text("$count in this selection", style = MaterialTheme.typography.bodyMedium)
                }
                return@LazyColumn
            }
            if (filtered.isEmpty()) item { Text("No matching voices.") }
            items(filtered) { choice ->
                VoiceRow(choice, checked = selected == choice.voice) {
                    focus.clearFocus()
                    selected = choice.voice
                }
            }
        }
        if (available != null) {
            VoiceActions(controls, available.engineName, voice, action, onListen)
        }
    }
}

@Composable
private fun VoiceSourceChip(name: String, selected: Boolean, status: VoicePackPhase?, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (status) {
                    VoicePackPhase.Installed -> Icon(Icons.Default.CheckCircle, "Installed", Modifier.size(16.dp))
                    VoicePackPhase.Downloading, VoicePackPhase.Installing ->
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else -> Unit
                }
                Text(name)
            }
        },
    )
}

@Composable
private fun AndroidVoiceStatus(voices: NarrationVoices?, failure: NarrationError?, onRetry: () -> Unit) {
    when {
        failure != null -> {
            Text(failure.message(), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text("Check again") }
        }
        voices == null -> {
            Text("Looking for installed voices…")
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
        }
        else -> Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Android default · ${voices.engineName}", style = MaterialTheme.typography.labelLarge)
                Text(
                    "Android’s speech engine receives the sample or text from each chapter you listen to. It reports these voices work offline, but Bookshelf can’t verify that. Continue only if you trust the engine.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

internal fun NarrationError.message(): String = when (this) {
    NarrationError.EngineUnavailable -> "Select a working speech engine in Android text-to-speech settings, then try again."
    NarrationError.NoOfflineVoices -> "Install an offline voice in Android text-to-speech settings, then try again."
    NarrationError.UnsupportedLanguage -> "This voice is unavailable for that language. Choose another installed voice."
    NarrationError.Synthesis -> "The speech engine could not read this passage. Try another voice."
    NarrationError.Timeout -> "The speech engine took too long to respond. Try again."
    NarrationError.Storage -> "Could not save temporary audio. Check free space and try again."
    NarrationError.Playback -> "Could not play the narration. Try again."
    NarrationError.EmptyChapter -> "This section has no narratable text. Choose another chapter."
    NarrationError.ChapterUnavailable -> "Couldn’t load the chapter. Check that the book is available and try again."
    NarrationError.VoicePackUnavailable -> "This voice pack is unavailable. Download it again or choose another voice."
    NarrationError.NeuralUnavailable -> "This device could not load the neural voice. Try another voice source."
}
