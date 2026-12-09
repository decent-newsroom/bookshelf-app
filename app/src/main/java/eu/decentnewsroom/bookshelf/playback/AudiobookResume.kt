package eu.decentnewsroom.bookshelf.playback

import android.content.Context
import eu.decentnewsroom.bookshelf.domain.BookChapter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class AudiobookSelection(val chapterKey: String?, val positionMs: Long = 0)

@Serializable
internal data class AudiobookCheckpoint(
    val chapterKey: String,
    val recordingKey: String,
    val positionMs: Long,
)

internal class AudiobookResumeStore(context: Context) {
    private val preferences = context.getSharedPreferences("bookshelf_audiobook_progress", Context.MODE_PRIVATE)

    fun load(coordinate: String): AudiobookCheckpoint? = runCatching {
        preferences.getString(coordinate, null)?.let { Json.decodeFromString(AudiobookCheckpoint.serializer(), it) }
    }.getOrNull()

    fun save(coordinate: String, checkpoint: AudiobookCheckpoint) {
        if (load(coordinate) == checkpoint) return
        preferences.edit().putString(coordinate, Json.encodeToString(AudiobookCheckpoint.serializer(), checkpoint)).apply()
    }

    fun remove(coordinate: String) {
        if (preferences.contains(coordinate)) preferences.edit().remove(coordinate).apply()
    }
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
