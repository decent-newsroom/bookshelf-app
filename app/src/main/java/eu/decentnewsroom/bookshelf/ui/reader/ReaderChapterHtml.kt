package eu.decentnewsroom.bookshelf.ui.reader

import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.AnnotatedString
import java.util.UUID

internal data class ChapterImage(val source: String, val altText: String)

internal sealed interface ReaderChapterPart {
    val anchorText: String

    data class Text(val text: AnnotatedString, val inlineImages: Map<String, ChapterImage> = emptyMap()) : ReaderChapterPart {
        override val anchorText get() = text.text
    }

    data class Figure(
        val image: ChapterImage,
        val caption: AnnotatedString?,
        val captionLeadingText: String = "",
    ) : ReaderChapterPart {
        val captionStart get() = 1 + captionLeadingText.length
        // The original HTML conversion left this character in the chapter-wide anchor text.
        override val anchorText get() = "\uFFFC" + captionLeadingText + caption?.text.orEmpty()
    }

    data class Audio(val source: String) : ReaderChapterPart {
        override val anchorText get() = ""
    }

    data class Block(
        val kind: ChapterBlockKind,
        val parts: List<ReaderChapterPart>,
        val label: String? = null,
    ) : ReaderChapterPart {
        override val anchorText = parts.joinToString("") { it.anchorText }
    }

    data class Verbatim(val text: AnnotatedString, val isVerse: Boolean) : ReaderChapterPart {
        override val anchorText get() = text.text
    }

    data class Table(val caption: List<ReaderChapterPart>, val rows: List<List<ChapterTableCell>>) : ReaderChapterPart {
        val captionText = caption.joinToString("") { it.anchorText }
        override val anchorText = captionText + rows.flatten().joinToString(separator = "") {
            it.anchorText + "\n"
        }
    }

    data object Divider : ReaderChapterPart {
        override val anchorText get() = ""
    }
}

internal enum class ChapterBlockKind { Quote, Attribution, Admonition, Callout, CalloutList }

internal data class ChapterTableCell(
    val parts: List<ReaderChapterPart>,
    val isHeader: Boolean,
    val columns: Int,
    val rows: Int,
) {
    val anchorText = parts.joinToString("") { it.anchorText }
}

private sealed interface ChapterEmbed {
    data class Figure(val image: ChapterImage, val hasCaption: Boolean) : ChapterEmbed
    data class Audio(val source: String) : ChapterEmbed
    data class InlineImage(val image: ChapterImage) : ChapterEmbed
}

internal fun parseChapterMedia(
    html: String,
    annotate: (String) -> AnnotatedString,
): List<ReaderChapterPart> {
    if (!ChapterEmbedTag.containsMatchIn(html)) return listOf(ReaderChapterPart.Text(annotate(html)))
    val embeds = mutableListOf<ChapterEmbed>()
    // Let Compose convert the full fragment so nested formatting and links survive around media.
    val marker = "chapter-embed-${UUID.randomUUID()}"
    val annotated = annotate(ChapterEmbedTag.replace(html) { match ->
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
    var text = AnnotatedString.Builder()
    var inlineImages = mutableMapOf<String, ChapterImage>()
    var start = 0
    embeds.forEachIndexed { index, embed ->
        val end = annotated.indexOf(marker, start)
        if (end < 0) return listOf(ReaderChapterPart.Text(annotate(html)))
        text.append(annotated.subSequence(start, end))
        start = end + marker.length
        val block = when (embed) {
            is ChapterEmbed.InlineImage -> {
                val id = "chapter-image-$index"
                inlineImages[id] = embed.image
                text.appendInlineContent(id, "\uFFFC")
                return@forEachIndexed
            }
            is ChapterEmbed.Figure -> {
                if (embed.hasCaption) {
                    val captionMarker = annotated.indexOf(marker, start)
                    if (captionMarker < 0) return listOf(ReaderChapterPart.Text(annotate(html)))
                    val captionStart = captionMarker + marker.length
                    val captionEnd = annotated.indexOf(marker, captionStart)
                    if (captionEnd < 0) return listOf(ReaderChapterPart.Text(annotate(html)))
                    val caption = annotated.subSequence(captionStart, captionEnd)
                    val leadingText = annotated.text.substring(start, captionMarker)
                    start = captionEnd + marker.length
                    ReaderChapterPart.Figure(embed.image, caption, leadingText)
                } else {
                    ReaderChapterPart.Figure(embed.image, caption = null)
                }
            }
            is ChapterEmbed.Audio -> ReaderChapterPart.Audio(embed.source)
        }
        parts.add(ReaderChapterPart.Text(text.toAnnotatedString(), inlineImages))
        parts.add(block)
        text = AnnotatedString.Builder()
        inlineImages = mutableMapOf()
    }
    text.append(annotated.subSequence(start, annotated.length))
    parts.add(ReaderChapterPart.Text(text.toAnnotatedString(), inlineImages))
    return parts
}

private fun String.readImage(): ChapterImage {
    val attributes = HtmlAttribute.findAll(this).associate { match ->
        match.groupValues[1].lowercase() to (match.groups[2]?.value ?: match.groupValues[3]).decodeHtmlAttribute()
    }
    return ChapterImage(attributes["src"].orEmpty(), attributes["alt"].orEmpty())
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
