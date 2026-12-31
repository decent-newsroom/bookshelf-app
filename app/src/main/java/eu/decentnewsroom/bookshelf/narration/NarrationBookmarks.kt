package eu.decentnewsroom.bookshelf.narration

import android.content.Context
import eu.decentnewsroom.bookshelf.data.reader.ReaderPublicationId
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Separate local listening and explicit read-here positions. Excluded by both Android backup rules. */
internal class NarrationBookmarks(context: Context) {
    private val storage = context.applicationContext.getSharedPreferences("bookshelf_narration_positions", Context.MODE_PRIVATE)

    fun listening(book: ReaderPublicationId) = load("listen", book)
    fun reading(book: ReaderPublicationId) = load("read", book)

    fun saveListening(anchor: NarrationAnchor) = save("listen", anchor)
    fun saveReading(anchor: NarrationAnchor) = save("read", anchor)
    fun clearReading(book: ReaderPublicationId) = storage.edit().remove("read/${book.narrationKey}").apply()

    fun forget(book: ReaderPublicationId) {
        storage.edit().remove("read/${book.narrationKey}").remove("listen/${book.narrationKey}").apply()
    }

    private fun save(kind: String, anchor: NarrationAnchor) {
        storage.edit().putString("$kind/${anchor.publicationKey}", Json.encodeToString(anchor)).apply()
    }

    private fun load(kind: String, book: ReaderPublicationId): NarrationAnchor? {
        val value = storage.getString("$kind/${book.narrationKey}", null) ?: return null
        return runCatching { Json.decodeFromString<NarrationAnchor>(value) }.getOrNull()
            ?.takeIf { it.matches(book, it.occurrence) && it.context.length <= 80 }
    }
}
