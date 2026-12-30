package eu.decentnewsroom.bookshelf.data.rendering

import java.util.UUID

internal fun String.withReaderParagraphSpacing(): String =
    replace(ParagraphClosingTagRegex) { match -> "${match.value}<br>" }

private val ParagraphClosingTagRegex = Regex("</p\\s*>", RegexOption.IGNORE_CASE)

/** Compatibility projection for old chapter fragments and highlight coordinates. */
internal interface LegacyChapterAnnotations {
    fun html(fragment: String): ReaderChapterText
    fun plain(text: String): ReaderChapterText
    fun join(parts: List<ReaderChapterText>): ReaderChapterText
}

private sealed interface ChapterEmbed {
    data class Figure(val image: ChapterImage, val hasCaption: Boolean) : ChapterEmbed
    data class Audio(val source: String) : ChapterEmbed
    data class InlineImage(val image: ChapterImage) : ChapterEmbed
}

internal fun parseLegacyChapterMedia(
    html: String,
    annotations: LegacyChapterAnnotations,
): List<ReaderChapterPart> {
    if (!ChapterEmbedTag.containsMatchIn(html)) return listOf(ReaderChapterPart.Text(annotations.html(html)))
    val embeds = mutableListOf<ChapterEmbed>()
    // Let Compose convert the full fragment so nested formatting and links survive around media.
    val marker = "chapter-embed-${UUID.randomUUID()}"
    val annotated = annotations.html(ChapterEmbedTag.replace(html) { match ->
        val figure = match.groups["figure"] ?: match.groups["legacyFigure"]
        val audio = match.groups["audio"]?.value
        when {
            figure != null -> {
                val caption = match.groups["caption"]
                embeds.add(ChapterEmbed.Figure(figure.value.readImage(), caption != null))
                val offset = match.range.first
                val tagged = StringBuilder(match.value)
                if (caption != null) {
                    tagged.insert(caption.range.last + 1 - offset, marker)
                    tagged.insert(caption.range.first - offset, marker)
                }
                tagged.replace(figure.range.first - offset, figure.range.last + 1 - offset, marker).toString()
            }
            audio != null -> {
                embeds.add(ChapterEmbed.Audio(audio.decodeHtmlAttribute()))
                marker
            }
            else -> {
                embeds.add(ChapterEmbed.InlineImage(match.value.readImage()))
                marker
            }
        }
    })
    val parts = mutableListOf<ReaderChapterPart>()
    var text = mutableListOf<ReaderChapterText>()
    var length = 0
    var inlineImages = mutableMapOf<Int, ChapterImage>()
    var start = 0
    embeds.forEach { embed ->
        val end = annotated.text.indexOf(marker, start)
        if (end < 0) return listOf(ReaderChapterPart.Text(annotations.html(html)))
        text.add(annotated.slice(start, end))
        length += end - start
        start = end + marker.length
        val block = when (embed) {
            is ChapterEmbed.InlineImage -> {
                inlineImages[length] = embed.image
                text.add(annotations.plain("\uFFFC"))
                length++
                return@forEach
            }
            is ChapterEmbed.Figure -> {
                if (embed.hasCaption) {
                    val captionMarker = annotated.text.indexOf(marker, start)
                    if (captionMarker < 0) return listOf(ReaderChapterPart.Text(annotations.html(html)))
                    val captionStart = captionMarker + marker.length
                    val captionEnd = annotated.text.indexOf(marker, captionStart)
                    if (captionEnd < 0) return listOf(ReaderChapterPart.Text(annotations.html(html)))
                    val caption = annotated.slice(captionStart, captionEnd)
                    val leadingText = annotated.text.substring(start, captionMarker)
                    start = captionEnd + marker.length
                    ReaderChapterPart.Figure(embed.image, caption, leadingText)
                } else {
                    ReaderChapterPart.Figure(embed.image, caption = null)
                }
            }
            is ChapterEmbed.Audio -> ReaderChapterPart.Audio(embed.source)
        }
        parts.add(ReaderChapterPart.Text(annotations.join(text), inlineImages))
        parts.add(block)
        text = mutableListOf()
        length = 0
        inlineImages = mutableMapOf()
    }
    text.add(annotated.slice(start, annotated.text.length))
    parts.add(ReaderChapterPart.Text(annotations.join(text), inlineImages))
    return parts
}

private fun String.readImage(): ChapterImage {
    val attributes = HtmlAttribute.findAll(this).associate { match ->
        match.groupValues[1].lowercase() to (match.groups[2]?.value ?: match.groupValues[3]).decodeHtmlAttribute()
    }
    return ChapterImage(ChapterImageSource.Remote(attributes["src"].orEmpty()), attributes["alt"].orEmpty())
}

private fun String.decodeHtmlAttribute(): String =
    replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

private const val ImageTag = """<img(?=\s|/?>)(?:[^<>"']|"[^"]*"|'[^']*')*+>"""
private const val FigureTag = """<div\b[^<>]*\sclass="imageblock(?:\s[^"]*)?"[^<>]*>\s*""" +
    """(?:(?<figure>$ImageTag)|<div class="content">\s*(?:<a\b[^<>]*>\s*)?""" +
    """(?<legacyFigure>$ImageTag)\s*(?:</a>\s*)?</div>)\s*""" +
    """(?:<div class="title">(?<caption>[\s\S]*?)</div>\s*)?</div>"""
private const val AudioTag =
    """<audio\s+(?:controls\s+)?src="(?<audio>[^"<>]*)"(?:\s+[\w-]+(?:="[^"<>]*")?)*+\s*>[^<]*</audio\s*>"""
// Matches the current renderer's fragments and the image and audio blocks in older cached HTML.
private val ChapterEmbedTag = Regex("$FigureTag|$AudioTag|$ImageTag")
private val HtmlAttribute = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
