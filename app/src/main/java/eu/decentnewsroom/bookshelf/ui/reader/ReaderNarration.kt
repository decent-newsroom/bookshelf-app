package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import eu.decentnewsroom.bookshelf.narration.NarrationAnchor
import eu.decentnewsroom.bookshelf.narration.NarrationControls
import eu.decentnewsroom.bookshelf.narration.NarrationState
import eu.decentnewsroom.bookshelf.ui.narration.NARRATION_UI_ENABLED
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun rememberReaderNarration(
    publication: ReaderPublicationId,
    controls: NarrationControls,
    restoreEntry: String? = null,
): ReaderNarration {
    val speech = if (NARRATION_UI_ENABLED) controls.state.collectAsStateWithLifecycle()
        else remember { mutableStateOf(NarrationState()) }
    val detached = rememberSaveable(publication) { mutableStateOf<String?>(null) }
    val automatic = if (NARRATION_UI_ENABLED) rememberSaveable(publication) { mutableStateOf(false) }
        else remember { mutableStateOf(false) }
    return remember(publication, controls, speech) {
        ReaderNarration(
            publication, speech, detached, automatic,
            latest = { controls.state.value },
            pause = controls::pause,
            stop = controls::stop,
            clearReading = { controls.bookmarks.clearReading(publication) },
        ).also { sync ->
            if (NARRATION_UI_ENABLED && restoreEntry != null && speech.value.publication != publication) {
                controls.bookmarks.reading(publication)?.takeIf { it.occurrence == restoreEntry }
                    ?.let(sync::restoreReading)
            }
        }
    }
}

/** A playback-driven viewport must never advance a user's reading checkpoint or tracking. */
internal class ReaderNarration(
    private val publication: ReaderPublicationId,
    private val speech: State<NarrationState>,
    detached: MutableState<String?>,
    automatic: MutableState<Boolean>,
    private val latest: () -> NarrationState,
    private val pause: () -> Unit,
    private val stop: () -> Unit,
    private val clearReading: () -> Unit,
) {
    private var detachedSession by detached
    private var automaticViewport by automatic
    private var handoff by mutableStateOf<Pair<String, NarrationAnchor>?>(null)
    var restore by mutableStateOf<NarrationAnchor?>(null)
        private set
    private var unavailableSession by mutableStateOf<String?>(null)
    val notice: String? get() =
        if (unavailableSession != null && unavailableSession == session?.sessionId) {
            "Couldn’t locate this passage. Load the section and try again."
        } else null

    private val session get() = speech.value.takeIf { it.publication == publication && !it.isPreview }
    val active get() = session?.anchor
    val following get() = session?.sessionId?.let { it != detachedSession } == true
    val readingHere get() = handoff != null && handoff?.first == session?.sessionId && handoff?.first == latest().sessionId
    val target get() = when {
        readingHere -> handoff?.second
        following -> active
        else -> null
    }
    val suppressProgress get() = automaticViewport || following || readingHere

    fun restoreReading(anchor: NarrationAnchor) {
        restore = anchor
        automaticViewport = true
    }

    fun moving() {
        // Keep this guard after Stop, including during lifecycle flushes, until genuine user input.
        automaticViewport = true
        restore = null
    }

    fun detach() {
        detachedSession = session?.sessionId
        handoff = null
        unavailableSession = null
    }

    fun browse() {
        detach()
        if (automaticViewport || restore != null) clearReading()
        automaticViewport = false
        restore = null
    }

    fun follow() {
        unavailableSession = null
        handoff = null
        detachedSession = null
    }

    fun readHere() {
        val current = latest().takeIf { it.publication == publication && !it.isPreview } ?: return
        val anchor = current.anchor ?: return
        unavailableSession = null
        handoff = current.sessionId to anchor
        if (current.playWhenReady) pause()
    }

    fun completeRead(anchor: NarrationAnchor) {
        if (!readingHere || handoff?.second != anchor) return
        handoff = null
        automaticViewport = true
        stop()
    }

    fun unavailable() {
        detachedSession = session?.sessionId
        handoff = null
        unavailableSession = session?.sessionId
    }
}

/** Resolve the measured line after the lazy item has actually entered the viewport. */
internal suspend fun LazyListState.revealNarration(
    index: Int,
    key: String,
    force: Boolean,
    topPx: () -> Int?,
): Int? {
    fun item() = layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
    if (item() == null) scrollToItem(index)
    val top = withTimeoutOrNull(1_500) {
        snapshotFlow { if (item() != null) topPx() else null }.first { it != null }
    }?.coerceAtLeast(0) ?: return null
    val y = (item()?.offset ?: return null) + top
    // Keep a little context above the active line and room below for transport controls.
    val height = layoutInfo.viewportSize.height
    if (force || y < 0 || y > height * 0.4f) {
        scrollToItem(index, if (force) top else (top - height / 8).coerceAtLeast(0))
    }
    return top
}
