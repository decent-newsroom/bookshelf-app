package eu.decentnewsroom.bookshelf.ui.library

import android.content.Context

internal class LibraryOptionsStore(context: Context) {
    private val prefs = context.getSharedPreferences("bookshelf_my_books_options", Context.MODE_PRIVATE)
    fun read() = LibraryOptions(
        query = prefs.getString("query", "").orEmpty(),
        sort = LibrarySort.entries.firstOrNull { it.name == prefs.getString("sort", null) } ?: LibrarySort.INDEX,
        descending = prefs.getBoolean("descending", false),
        authors = prefs.getStringSet("authors", emptySet()).orEmpty().toSet(),
        labels = prefs.getStringSet("labels", emptySet()).orEmpty().toSet(),
        hideRead = prefs.getBoolean("hide_read", false),
        groupLabels = prefs.getBoolean("group_labels", false),
    )
    fun write(value: LibraryOptions) {
        prefs.edit().putString("query", value.query).putString("sort", value.sort.name)
            .putBoolean("descending", value.descending).putStringSet("authors", value.authors.toSet())
            .putStringSet("labels", value.labels.toSet()).putBoolean("hide_read", value.hideRead)
            .putBoolean("group_labels", value.groupLabels).apply()
    }
}
