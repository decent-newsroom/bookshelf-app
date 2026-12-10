package eu.decentnewsroom.bookshelf.data.rendering

import org.markup.poet.asciidoc.asg.AsgDocument
import org.markup.poet.asciidoc.asg.LeafBlock
import org.markup.poet.asciidoc.asg.LeafBlockName
import org.markup.poet.asciidoc.asg.visitBlocks

private const val AttributeName = "[A-Za-z0-9_][A-Za-z0-9_-]*"
private val AttributeUnsetLine = Regex("""^:(?:!($AttributeName)|($AttributeName)!):[ \t]*\r?$""", RegexOption.MULTILINE)
private val AttributeEntryLine = Regex("""^:($AttributeName):(?: [^\r]*)?\r?$""")

internal fun String.hasAttributeUnsetLines(): Boolean = AttributeUnsetLine.containsMatchIn(this)

internal fun AsgDocument.withoutLeakedAttributeUnsets(source: String): String {
    if (!source.hasAttributeUnsetLines()) return source
    val lines = source.split('\n')
    val unsets = mutableMapOf<Int, String>()

    // The pinned parser treats unset entries as prose. Inspect only parsed prose so examples
    // in code, literal, and verse blocks retain their original text.
    visitBlocks(blocks) { block ->
        if (block is LeafBlock && block.name == LeafBlockName.PARAGRAPH) {
            block.location?.let { location ->
                for (index in (location.start.line - 1) until location.end.line) {
                    val match = lines.getOrNull(index)?.let(AttributeUnsetLine::matchEntire) ?: continue
                    unsets[index] = match.groupValues[1].ifEmpty { match.groupValues[2] }
                }
            }
        }
    }
    if (unsets.isEmpty()) return source

    val removed = unsets.keys.toMutableSet()
    val headerLocation = header?.location
    var headerSeparator = -1
    if (headerLocation != null) {
        // Header parsing stops at the first unrecognized unset. Include any entries
        // immediately following it and drop earlier assignments to attributes it unsets.
        var headerEnd = headerLocation.end.line
        while (headerEnd < lines.size && (headerEnd in unsets || AttributeEntryLine.matches(lines[headerEnd]))) {
            headerEnd++
        }
        val lastUnset = mutableMapOf<String, Int>()
        for (index in headerLocation.start.line until headerEnd) {
            unsets[index]?.let { lastUnset[it] = index }
        }
        for (index in headerLocation.start.line until headerEnd) {
            val name = AttributeEntryLine.matchEntire(lines[index])?.groupValues?.get(1) ?: continue
            if (index < (lastUnset[name] ?: -1)) removed.add(index)
        }
        if (lastUnset.isNotEmpty() && (headerLocation.start.line until headerEnd).all(removed::contains)) {
            // Keep the first body line from being reinterpreted as an author after stripping the header entries.
            if (lines.getOrNull(headerEnd)?.isNotBlank() == true) headerSeparator = headerEnd
        }
    }
    return buildList {
        lines.forEachIndexed { index, line ->
            if (index == headerSeparator) add("")
            if (index !in removed) add(line)
        }
    }.joinToString("\n")
}
