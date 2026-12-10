package eu.decentnewsroom.bookshelf.data.rendering

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.markup.poet.asciidoc.parser.DefaultAsciidocParser
import org.markup.poet.asciidoc.render.CssMode
import org.markup.poet.asciidoc.render.OutputOptions
import org.markup.poet.asciidoc.render.RenderConfig
import org.markup.poet.asciidoc.render.DefaultBlockRenderer
import org.markup.poet.asciidoc.render.DefaultHtmlBuilder
import org.markup.poet.asciidoc.render.DefaultHtmlEscaper
import org.markup.poet.asciidoc.render.DefaultHtmlRenderer
import org.markup.poet.asciidoc.render.DefaultInlineRenderer

sealed interface RenderedChapter {
    data class PlainText(val text: String) : RenderedChapter
    data class Html(val html: String) : RenderedChapter
}

interface ChapterRenderer {
    suspend fun render(source: String): RenderedChapter
}

class PlainTextChapterRenderer : ChapterRenderer {
    override suspend fun render(source: String): RenderedChapter = RenderedChapter.PlainText(source)
}

class AsciidoctorChapterRenderer : ChapterRenderer {
    override suspend fun render(source: String): RenderedChapter =
        withContext(Dispatchers.Default) {
            val parser = DefaultAsciidocParser()
            val parsed = parser.parse(source).document.withChapterBlocks(source)
            val normalizedSource = parsed.withoutLeakedAttributeUnsets(source)
            val document = if (normalizedSource == source) parsed else {
                parser.parse(normalizedSource).document.withChapterBlocks(normalizedSource)
            }
            val builder = DefaultHtmlBuilder(DefaultHtmlEscaper())
            val inlineRenderer = DefaultInlineRenderer(builder)
            val renderer = DefaultHtmlRenderer(DefaultBlockRenderer(builder, inlineRenderer), inlineRenderer)

            val config = RenderConfig(
                outputOptions = OutputOptions(
                    standalone = false,
                    cssMode = CssMode.NONE,
                    includeMetadata = false,
                ),
            )

            RenderedChapter.Html(renderer.render(document, config).getOrThrow())
        }
}
