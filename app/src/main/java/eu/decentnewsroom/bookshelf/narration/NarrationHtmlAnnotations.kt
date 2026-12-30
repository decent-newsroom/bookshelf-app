package eu.decentnewsroom.bookshelf.narration

import android.text.Html
import eu.decentnewsroom.bookshelf.data.rendering.LegacyChapterAnnotations
import eu.decentnewsroom.bookshelf.data.rendering.ReaderChapterText
import eu.decentnewsroom.bookshelf.data.rendering.ReaderStyledText
import eu.decentnewsroom.bookshelf.data.rendering.withReaderParagraphSpacing

/** Use the reader's compact Android HTML projection without UI spans, links or image loaders. */
internal object NarrationHtmlAnnotations : LegacyChapterAnnotations {
    override fun html(fragment: String): ReaderStyledText {
        val omissions = mutableListOf<IntRange>()
        var depth = 0
        var start = 0
        val rendered = Html.fromHtml(fragment.withReaderParagraphSpacing(), Html.FROM_HTML_MODE_COMPACT, null) {
            opening, tag, output, _ ->
            if (tag in SilentTags) {
                if (opening) {
                    if (depth++ == 0) start = output.length
                } else if (depth > 0 && --depth == 0) {
                    omissions.add(start until output.length)
                }
            }
        }
        if (depth > 0) omissions.add(start until rendered.length)
        if (omissions.isEmpty()) return plain(rendered.toString())
        // Preserve the original offsets through media splitting and text joins.
        val text = rendered.toString().toCharArray()
        for (range in omissions) text.fill('\uFFFC', range.first, range.last + 1)
        return plain(text.concatToString())
    }

    override fun plain(text: String) = ReaderStyledText(text)

    override fun join(parts: List<ReaderChapterText>) = plain(parts.joinToString("") { it.text })

    private val SilentTags = setOf("code", "audio", "script", "style")
}
