package eu.decentnewsroom.bookshelf.data.rendering

import org.markup.poet.asciidoc.asg.AsgDocument
import org.markup.poet.asciidoc.asg.Block
import org.markup.poet.asciidoc.asg.ConditionalBlock
import org.markup.poet.asciidoc.asg.DListBlock
import org.markup.poet.asciidoc.asg.InlineText
import org.markup.poet.asciidoc.asg.LeafBlock
import org.markup.poet.asciidoc.asg.LeafBlockForm
import org.markup.poet.asciidoc.asg.LeafBlockName
import org.markup.poet.asciidoc.asg.ListBlock
import org.markup.poet.asciidoc.asg.ParentBlock
import org.markup.poet.asciidoc.asg.ParentBlockName
import org.markup.poet.asciidoc.asg.SectionBlock
import org.markup.poet.asciidoc.parser.asg.AsgInlineParser
import org.markup.poet.asciidoc.parser.asg.SegmentMap

private val StructuredBlockSource = Regex(
    """(?m)^\h*\[\h*(?:quote|verse|source|listing|literal)\h*(?:,|])|(?:\A|^\h*\r?\n)\h+\S""",
    RegexOption.IGNORE_CASE,
)

internal fun String.needsBlockNormalization(): Boolean = StructuredBlockSource.containsMatchIn(this)

internal fun AsgDocument.withChapterBlocks(source: String): AsgDocument {
    if (!source.needsBlockNormalization()) return this
    val lines = source.replace("\r\n", "\n").split('\n')
    val inlineParser = AsgInlineParser(attributes)

    // The pinned parser treats verse delimiters as quotes and styled quotes or literals as paragraphs.
    fun rewrite(block: Block): Block = when (block) {
        is LeafBlock -> when (block.metadata?.positional?.firstOrNull()?.lowercase()) {
            "quote" -> if (block.name == LeafBlockName.PARAGRAPH) {
                ParentBlock(
                    ParentBlockName.QUOTE,
                    blocks = listOf(block.copy(metadata = null)),
                    metadata = block.metadata,
                    location = block.location,
                )
            } else block
            "verse" -> block.copy(name = LeafBlockName.VERSE).withVerseAttribution()
            "literal", "source", "listing", null -> {
                val location = block.location
                val style = block.metadata?.positional?.firstOrNull()?.lowercase()
                if (block.name == LeafBlockName.PARAGRAPH && location != null) {
                    val body = lines.subList(location.start.line - 1, location.end.line)
                    val first = body.firstOrNull()?.firstOrNull()
                    val indented = style == null && (first == ' ' || first == '\t')
                    if (style != null || indented) {
                        val text = body.joinToString("\n").let { if (indented) it.trimIndent() else it }
                        block.copy(
                            name = if (style == "source" || style == "listing") LeafBlockName.LISTING else LeafBlockName.LITERAL,
                            inlines = listOf(InlineText(text, location)),
                        )
                    } else block
                } else block
            }
            else -> block
        }
        is ParentBlock -> {
            val location = block.location
            if (block.metadata?.positional?.firstOrNull()?.equals("verse", ignoreCase = true) == true &&
                block.delimiter != null && location != null
            ) {
                val start = location.start.line
                val endLine = (location.end.line - 1).coerceIn(start.coerceAtMost(lines.lastIndex), lines.lastIndex)
                val end = if (lines[endLine] == block.delimiter) endLine else endLine + 1
                val body = lines.subList(start.coerceAtMost(end), end)
                val inlines = if (body.isEmpty()) emptyList() else {
                    inlineParser.parse(body.joinToString("\n"), SegmentMap.ofLines(body, start + 1))
                }
                LeafBlock(
                    LeafBlockName.VERSE, LeafBlockForm.DELIMITED, block.delimiter, inlines,
                    block.metadata, location,
                ).withVerseAttribution()
            } else {
                block.copy(blocks = block.blocks.map(::rewrite))
            }
        }
        is SectionBlock -> block.copy(blocks = block.blocks.map(::rewrite))
        is ListBlock -> block.copy(items = block.items.map { it.copy(blocks = it.blocks.map(::rewrite)) })
        is DListBlock -> block.copy(items = block.items.map { it.copy(blocks = it.blocks.map(::rewrite)) })
        is ConditionalBlock -> block.copy(blocks = block.blocks.map(::rewrite), elseBlocks = block.elseBlocks.map(::rewrite))
        else -> block
    }

    return copy(blocks = blocks.map(::rewrite))
}

private fun LeafBlock.withVerseAttribution(): Block {
    val attributes = metadata ?: return this
    if (attributes.positional.size < 2) return copy(metadata = attributes.copy(positional = emptyList()))
    return ParentBlock(
        ParentBlockName.QUOTE,
        blocks = listOf(copy(metadata = null)),
        metadata = attributes,
        location = location,
    )
}
