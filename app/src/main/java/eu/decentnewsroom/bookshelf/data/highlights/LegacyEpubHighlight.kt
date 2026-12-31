package eu.decentnewsroom.bookshelf.data.highlights

import eu.decentnewsroom.bookshelf.data.epub.normalizeIsbn

/** Read-only compatibility for immutable events signed before EPUB citations moved to r tags. */
internal fun requireLegacyEpubSource(tags: List<List<String>>) {
    var index = 0
    fun consume(name: String): String? {
        val tag = tags.getOrNull(index) ?: return null
        if (tag.firstOrNull() != name) return null
        require(tag.size == 2 && tag[1].isNotEmpty() && EpubCitation.field(tag[1]) == tag[1])
        index++
        return tag[1]
    }
    require(tags.getOrNull(index++) == listOf("m", EPUB_MEDIA_TYPE))
    require(consume("title") != null)
    consume("author")
    consume("publisher")
    consume("language")
    require(consume("chapter") != null)

    val url = tags.lastOrNull()?.takeIf { it.firstOrNull() == "r" }?.getOrNull(1)
    if (url != null) require(EpubCitation.gutenberg.matches(url))
    val external = tags.getOrNull(index)?.takeIf { it.firstOrNull() == "I" }?.getOrNull(1)
    if (external != null || url != null) {
        val id = requireNotNull(external)
        val kind = if (id == url) "web" else {
            val isbn = requireNotNull(normalizeIsbn(id))
            require(id == "isbn:$isbn")
            "isbn"
        }
        require(tags.getOrNull(index++) == listOf("I", id))
        require(tags.getOrNull(index++) == listOf("K", kind))
        require(tags.getOrNull(index++) == listOf("i", id))
        require(tags.getOrNull(index++) == listOf("k", kind))
    }
    if (url != null) require(tags.getOrNull(index++) == listOf("r", url, "source"))
    require(index == tags.size)
}
