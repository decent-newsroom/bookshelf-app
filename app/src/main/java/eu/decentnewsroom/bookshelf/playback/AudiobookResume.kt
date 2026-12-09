package eu.decentnewsroom.bookshelf.playback

import android.content.Context
import eu.decentnewsroom.bookshelf.data.audiobook.audioCacheKey
import eu.decentnewsroom.bookshelf.data.audiobook.audioPlaylistRevision
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class AudiobookSelection(val chapterKey: String?, val positionMs: Long = 0)

@Serializable
internal data class AudiobookCheckpoint(
    val chapterKey: String,
    val recordingKey: String,
    val positionMs: Long,
    val endedPlaylistRevision: String? = null,
)

internal class AudiobookResumeStore(context: Context) {
    private val preferences = context.getSharedPreferences("bookshelf_audiobook_progress", Context.MODE_PRIVATE)
    private val mutableChanges = MutableStateFlow(0L)
    val changes = mutableChanges.asStateFlow()

    fun load(coordinate: String): AudiobookCheckpoint? = runCatching {
        preferences.getString(coordinate, null)?.let { Json.decodeFromString(AudiobookCheckpoint.serializer(), it) }
    }.getOrNull()

    fun save(coordinate: String, checkpoint: AudiobookCheckpoint) {
        if (load(coordinate) == checkpoint) return
        preferences.edit().putString(coordinate, Json.encodeToString(AudiobookCheckpoint.serializer(), checkpoint)).apply()
        mutableChanges.update { it + 1 }
    }
}

internal data class AudiobookListeningProgress(
    val chapterNumber: Int? = null,
    val chapterCount: Int? = null,
    val chapterTitle: String? = null,
    val positionMs: Long = 0,
    val fraction: Float? = null,
    val isFinished: Boolean = false,
)

internal fun AudiobookCheckpoint.endedOn(detail: BookDetail): Boolean =
    endedPlaylistRevision != null && endedPlaylistRevision == audioPlaylistRevision(detail)

internal fun audiobookListeningProgress(
    detail: BookDetail,
    checkpoint: AudiobookCheckpoint?,
): AudiobookListeningProgress? {
    if (checkpoint == null) return null
    val chapters = detail.chapters
    val index = chapters.indexOfFirst { it.occurrenceKey == checkpoint.chapterKey && it.audio != null }
    if (index < 0) return AudiobookListeningProgress()

    val chapter = chapters[index]
    val positionMs = checkpoint.positionMs.takeIf { audioCacheKey(chapter) == checkpoint.recordingKey }
        ?.coerceAtLeast(0L) ?: 0L
    val fullSequence = detail.summary.sectionStreamKnown && !detail.truncated &&
        chapters.size == detail.summary.chapterCount
    val isFinished = fullSequence && chapters.all { it.available && it.audio != null } && checkpoint.endedOn(detail)
    val durations = chapters.map { it.audio?.durationSeconds?.toDouble() ?: 0.0 }
    val fraction = when {
        isFinished -> 1f
        fullSequence && durations.all { it > 0.0 } -> {
            val seconds = durations.take(index).sum() + (positionMs / 1_000.0).coerceAtMost(durations[index])
            (seconds / durations.sum()).toFloat().coerceIn(0f, 0.99f)
        }
        else -> null
    }
    return AudiobookListeningProgress(
        chapterNumber = (index + 1).takeIf { fullSequence },
        chapterCount = chapters.size.takeIf { fullSequence },
        chapterTitle = chapter.title,
        positionMs = positionMs,
        fraction = fraction,
        isFinished = isFinished,
    )
}

internal fun audiobookSelection(
    tracks: List<BookChapter>,
    requestedChapterKey: String?,
    checkpoint: AudiobookCheckpoint?,
    recordingKey: (BookChapter) -> String?,
): AudiobookSelection {
    tracks.firstOrNull { it.occurrenceKey == requestedChapterKey }?.let {
        return AudiobookSelection(it.occurrenceKey)
    }
    val saved = tracks.firstOrNull { it.occurrenceKey == checkpoint?.chapterKey }
        ?: return AudiobookSelection(tracks.firstOrNull()?.occurrenceKey)
    val offset = checkpoint?.takeIf { it.recordingKey == recordingKey(saved) }?.positionMs ?: 0L
    return AudiobookSelection(saved.occurrenceKey, offset.coerceAtLeast(0L))
}

/** Use one continuous run of available chapters so the player stops at gaps during offline listening. */
internal fun audiobookQueueWindow(
    tracks: List<BookChapter>,
    startIndex: Int,
    isAccessible: (BookChapter) -> Boolean,
): IntRange {
    require(startIndex in tracks.indices && isAccessible(tracks[startIndex]))
    var first = startIndex
    var last = startIndex
    while (first > 0 && isAccessible(tracks[first - 1])) first--
    while (last < tracks.lastIndex && isAccessible(tracks[last + 1])) last++
    return first..last
}
