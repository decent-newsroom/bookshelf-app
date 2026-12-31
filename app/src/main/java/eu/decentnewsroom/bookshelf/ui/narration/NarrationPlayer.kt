package eu.decentnewsroom.bookshelf.ui.narration

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.narration.NarrationControls
import eu.decentnewsroom.bookshelf.narration.NarrationPhase
import eu.decentnewsroom.bookshelf.narration.NarrationState
import eu.decentnewsroom.bookshelf.ui.audiobook.PlaybackSpeedControl
import eu.decentnewsroom.bookshelf.ui.components.BackCloseButton
import eu.decentnewsroom.bookshelf.ui.reader.ReaderNarration
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun NarrationStrip(
    controls: NarrationControls,
    publication: ReaderPublicationId,
    sync: ReaderNarration,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!NARRATION_UI_ENABLED) return
    val state by controls.state.collectAsStateWithLifecycle()
    if (state.phase == NarrationPhase.Idle || state.isPreview) return
    var expanded by rememberSaveable(state.sessionId) { mutableStateOf(true) }
    if (!visible) return
    Box(modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
        if (!expanded && !state.terminal) {
            Surface(
                modifier = Modifier.align(Alignment.BottomEnd),
                shape = CircleShape,
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { expanded = true },
                        modifier = Modifier.semantics { contentDescription = "Expand narration controls, ${state.status()}" },
                    ) { VoicePulse(state.phase) }
                    PlayPause(controls, state)
                }
            }
        } else {
            Surface(
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                shadowElevation = 8.dp,
                tonalElevation = 3.dp,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val title = if (publication == state.publication) {
                            state.chapterTitle.ifBlank { state.bookTitle }
                        } else "${state.bookTitle} · ${state.chapterTitle}"
                        NarrationTitle(controls, state, Modifier.weight(1f), title)
                        if (state.terminal) {
                            IconButton(onClick = controls::stop) { Icon(Icons.Default.Close, "Dismiss narration") }
                        } else {
                            IconButton(onClick = { expanded = false }) {
                                Icon(Icons.Default.KeyboardArrowDown, "Collapse narration controls")
                            }
                        }
                    }
                    state.error?.let {
                        Text(it.message(), Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error)
                    }
                    if (state.canRetry || sync.active != null) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            if (state.canRetry) TextButton(onClick = controls::retry) { Text("Retry") }
                            if (sync.active != null) {
                                FilterChip(
                                    selected = sync.following,
                                    onClick = { if (sync.following) sync.detach() else sync.follow() },
                                    enabled = !sync.readingHere,
                                    label = { Text(if (sync.following) "Following" else "Follow") },
                                    leadingIcon = { Icon(Icons.Default.MyLocation, null, Modifier.size(18.dp)) },
                                )
                                AssistChip(
                                    onClick = sync::readHere,
                                    enabled = !sync.readingHere,
                                    label = { Text(if (sync.readingHere) "Finding passage…" else "Read here") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, null, Modifier.size(18.dp)) },
                                )
                            }
                        }
                        sync.notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                    if (!state.terminal) {
                        if (state.count > 0) {
                            val progress = state.index.toFloat() / state.count
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            )
                        }
                        Transport(controls, state)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Transport(controls: NarrationControls, state: NarrationState) {
    var showSettings by remember { mutableStateOf(false) }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        TextButton(
            onClick = { showSettings = true },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Playback speed and sleep timer" },
            contentPadding = PaddingValues(horizontal = 4.dp),
        ) {
            Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("${state.speed}×", fontWeight = FontWeight.SemiBold)
        }
        IconButton(onClick = controls::previous, enabled = state.hasPrevious) {
            Icon(Icons.Default.SkipPrevious, "Previous passage")
        }
        PlayPause(controls, state)
        IconButton(onClick = controls::next, enabled = state.hasNext) {
            Icon(Icons.Default.SkipNext, "Next passage")
        }
        IconButton(onClick = controls::stop) {
            Icon(Icons.Default.Stop, "Stop narration")
        }
    }
    if (showSettings) {
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Narration", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    )
                    BackCloseButton(onClick = { showSettings = false }, close = true)
                }
                PlaybackSpeedControl(state.speed, controls::setSpeed)
                if (state.count > 0) {
                    val remaining = if (state.sleepMinutes > 0) "${state.sleepMinutes} min left" else "Off"
                    Text("Sleep timer · $remaining", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "The timer continues across chapters and while paused.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (minutes in listOf(0, 5, 15, 30, 60)) {
                            OutlinedButton(
                                onClick = { controls.setSleepTimer(minutes) },
                                enabled = minutes > 0 || state.sleepMinutes > 0,
                                contentPadding = PaddingValues(horizontal = 10.dp),
                            ) { Text(if (minutes == 0) "Off" else "$minutes min") }
                        }
                    }
                }
                HorizontalDivider()
                Text(state.bookTitle, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val pack = controls.voicePacks.catalogue.firstOrNull { it.id == state.engineName }
                state.voice?.let { voice ->
                    val language = VoiceChoice(voice).name
                    Text(if (pack?.isPiper == true) language else "$language · ${voice.id}", style = MaterialTheme.typography.bodyMedium)
                }
                Text(pack?.name ?: "Android default · ${state.engineName}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun NarrationMiniPlayer(controls: NarrationControls, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    if (!NARRATION_UI_ENABLED) return
    val state by controls.state.collectAsStateWithLifecycle()
    if (state.phase == NarrationPhase.Idle || state.isPreview) return
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NarrationTitle(
                controls,
                state,
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Open book", onClick = onOpen),
                state.bookTitle,
            )
            if (state.canRetry) TextButton(onClick = controls::retry) { Text("Retry") }
            if (!state.terminal) PlayPause(controls, state)
            IconButton(onClick = controls::stop) {
                if (state.terminal) Icon(Icons.Default.Close, "Dismiss narration")
                else Icon(Icons.Default.Stop, "Stop narration")
            }
        }
    }
}

@Composable
private fun PlayPause(controls: NarrationControls, state: NarrationState) {
    FilledIconButton(onClick = { if (state.playWhenReady) controls.pause() else controls.resume() }) {
        if (state.playWhenReady) Icon(Icons.Default.Pause, "Pause narration")
        else Icon(Icons.Default.PlayArrow, "Resume narration")
    }
}

@Composable
private fun NarrationTitle(controls: NarrationControls, state: NarrationState, modifier: Modifier, title: String) {
    Row(
        modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VoicePulse(state.phase)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            state.voice?.let { voice ->
                val source = remember(controls, state.engineName, voice) {
                    val pack = controls.voicePacks.catalogue.firstOrNull { it.id == state.engineName }
                    val engine = if (pack?.isPiper == true) "Piper" else pack?.name ?: "Android"
                    "$engine · ${VoiceChoice(voice).name}"
                }
                Text(source, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                state.status(),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val NarrationState.terminal get() = phase == NarrationPhase.Completed || phase == NarrationPhase.Failed

private fun NarrationState.status(): String {
    val status = when (phase) {
        NarrationPhase.Idle -> ""
        NarrationPhase.Initializing -> "Preparing voice…"
        NarrationPhase.Buffering -> "Buffering…"
        NarrationPhase.Playing -> "Narrating"
        NarrationPhase.Paused -> "Paused"
        NarrationPhase.Completed -> "Narration complete"
        NarrationPhase.Failed -> "Narration unavailable"
    }
    if (count <= 0 || terminal) return status
    val timer = if (sleepMinutes > 0) " · $sleepMinutes min left" else ""
    return "$status · Passage ${index + 1} of $count$timer"
}

/** Decorative playback indicator, independent of the book text and audio data. */
@Composable
internal fun VoicePulse(phase: NarrationPhase) {
    val tint = MaterialTheme.colorScheme.primary
    when (phase) {
        NarrationPhase.Initializing, NarrationPhase.Buffering ->
            CircularProgressIndicator(Modifier.size(24.dp), color = tint, strokeWidth = 2.dp)
        NarrationPhase.Completed -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tint)
        NarrationPhase.Failed -> Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        else -> {
            val pulse = if (phase == NarrationPhase.Playing) {
                rememberInfiniteTransition(label = "Narration").animateFloat(
                    0f, (2 * PI).toFloat(),
                    infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "Voice pulse",
                )
            } else null
            Canvas(Modifier.size(24.dp)) {
                repeat(5) { bar ->
                    val x = size.width * (bar + 0.5f) / 5
                    val amplitude = 0.24f + 0.16f * sin((pulse?.value ?: 0f) + bar * 1.1f)
                    val height = size.height * amplitude
                    drawLine(tint, Offset(x, center.y - height), Offset(x, center.y + height), 2.5.dp.toPx(), StrokeCap.Round)
                }
            }
        }
    }
}
