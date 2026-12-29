package eu.decentnewsroom.bookshelf.data.epub

import org.jsoup.nodes.Element

/** A deliberately small subset of CSS for reading semantics. */
internal class EpubSemanticStyles {
    private data class Selector(val tag: String?, val className: String?, val id: String?) {
        val specificity = (if (id == null) 0 else 100) + (if (className == null) 0 else 10) +
            (if (tag == null) 0 else 1)

        fun matches(element: Element): Boolean =
            (tag == null || tag == element.normalName()) &&
                (id == null || id == element.id()) &&
                (className == null || element.hasClass(className))
    }

    private data class Declaration(val value: String, val important: Boolean)
    private data class Rule(val selector: Selector, val declarations: Map<String, Declaration>, val order: Int)
    private data class Applied(val value: String, val priority: Int, val order: Int)

    private val byId = mutableMapOf<String, MutableList<Rule>>()
    private val byClass = mutableMapOf<String, MutableList<Rule>>()
    private val byTag = mutableMapOf<String, MutableList<Rule>>()
    private var bytesRemaining = MAX_EPUB_CSS_BYTES
    private var ruleCount = 0
    private var selectorChecksRemaining = MAX_SELECTOR_CHECKS
    private var inlineCharsRemaining = MAX_EPUB_CSS_BYTES

    fun add(css: String, checkActive: () -> Unit) {
        if (bytesRemaining <= 0 || ruleCount >= MAX_RULES) return
        val bytes = css.toByteArray(Charsets.UTF_8).size
        if (bytes > bytesRemaining) {
            bytesRemaining = 0
            return
        }
        bytesRemaining -= bytes
        val input = stripComments(css)
        var index = 0
        while (index < input.length && ruleCount < MAX_RULES) {
            checkActive()
            val start = index
            if (input[index++].isWhitespace()) continue
            while (index < input.length && input[index] !in "{};") index++
            if (index >= input.length) break
            if (input[index++] != '{') continue
            val heading = input.substring(start, index - 1).trim()
            val bodyStart = index
            var depth = 1
            while (index < input.length && depth > 0) {
                when (input[index++]) {
                    '{' -> depth++
                    '}' -> depth--
                }
            }
            if (depth != 0 || heading.startsWith('@') || heading.length > MAX_SELECTOR_CHARS) continue
            val properties = declarations(input.substring(bodyStart, index - 1))
            if (properties.isEmpty()) continue
            heading.split(',').forEach { candidate ->
                if (ruleCount >= MAX_RULES) return@forEach
                val selector = readSelector(candidate.trim()) ?: return@forEach
                val rule = Rule(selector, properties, ruleCount++)
                when {
                    selector.id != null -> byId.getOrPut(selector.id, ::mutableListOf).add(rule)
                    selector.className != null -> byClass.getOrPut(selector.className, ::mutableListOf).add(rule)
                    selector.tag != null -> byTag.getOrPut(selector.tag, ::mutableListOf).add(rule)
                }
            }
        }
    }

    fun forElement(element: Element): Map<String, String> {
        val applied = mutableMapOf<String, Applied>()
        fun apply(declarations: Map<String, Declaration>, specificity: Int, order: Int) {
            for ((property, declaration) in declarations) {
                val priority = specificity + if (declaration.important) 10_000 else 0
                val previous = applied[property]
                if (previous == null || priority > previous.priority ||
                    (priority == previous.priority && order > previous.order)
                ) {
                    applied[property] = Applied(declaration.value, priority, order)
                }
            }
        }
        fun applyRules(rules: List<Rule>?) {
            if (rules == null) return
            for (rule in rules) {
                if (selectorChecksRemaining <= 0) return
                selectorChecksRemaining--
                if (rule.selector.matches(element)) {
                    apply(rule.declarations, rule.selector.specificity, rule.order)
                }
            }
        }
        if (selectorChecksRemaining > 0) {
            applyRules(byId[element.id()])
            applyRules(byTag[element.normalName()])
            if (element.attr("class").length <= MAX_SELECTOR_CHARS) {
                element.classNames().forEach { applyRules(byClass[it]) }
            }
        }
        val inline = element.attr("style")
        if (inline.length in 1..minOf(MAX_INLINE_CHARS, inlineCharsRemaining)) {
            inlineCharsRemaining -= inline.length
            apply(declarations(inline), 1_000, Int.MAX_VALUE)
        }
        return applied.mapValues { it.value.value }
    }

    private fun readSelector(text: String): Selector? {
        val match = SIMPLE_SELECTOR.matchEntire(text) ?: return null
        val tag = match.groups[1]?.value?.lowercase()
        val sigil = match.groups[2]?.value
        val identifier = match.groups[3]?.value
        if (tag == null && identifier == null) return null
        return Selector(tag, identifier.takeIf { sigil == "." }, identifier.takeIf { sigil == "#" })
    }

    private fun declarations(text: String): Map<String, Declaration> = buildMap {
        if (text.length > MAX_DECLARATION_CHARS || text.any { it in "{}\\" }) return@buildMap
        for (pair in text.split(';')) {
            val separator = pair.indexOf(':')
            if (separator <= 0) continue
            val property = pair.substring(0, separator).trim().lowercase()
            val rawValue = pair.substring(separator + 1).trim().lowercase()
            if (rawValue.length > 64 || rawValue.contains('(')) continue
            val important = rawValue.endsWith("!important")
            val value = rawValue.removeSuffix("!important").trim()
            val supported = when (property) {
                "font-weight" -> value in WEIGHTS
                "font-style" -> value in setOf("normal", "italic", "oblique")
                "vertical-align" -> value in setOf("baseline", "super", "sub")
                "white-space" -> value in PRESERVED_SPACE || value == "normal" || value == "nowrap"
                "text-align" -> value in ALIGNMENTS
                "display" -> value in setOf("none", "inline", "block")
                "visibility" -> value in setOf("visible", "hidden", "collapse")
                "margin-left", "margin-inline-start", "padding-inline-start", "text-indent" ->
                    SIMPLE_INDENT.matches(value)
                else -> false
            }
            if (supported && (important || get(property)?.important != true)) put(property, Declaration(value, important))
        }
    }

    private fun stripComments(source: String): String = buildString {
        var index = 0
        while (index < source.length) {
            val comment = source.indexOf("/*", index)
            if (comment < 0) {
                append(source, index, source.length)
                break
            }
            append(source, index, comment)
            append(' ')
            val end = source.indexOf("*/", comment + 2)
            if (end < 0) break
            index = end + 2
        }
    }

    companion object {
        private const val MAX_RULES = 2_000
        private const val MAX_SELECTOR_CHECKS = 100_000
        private const val MAX_SELECTOR_CHARS = 256
        private const val MAX_DECLARATION_CHARS = 2_048
        private const val MAX_INLINE_CHARS = 512
        private val SIMPLE_SELECTOR = Regex("([a-zA-Z][a-zA-Z0-9-]{0,31})?(?:([.#])([a-zA-Z_][a-zA-Z0-9_-]{0,63}))?")
        private val SIMPLE_INDENT = Regex("(?:0|[0-9]{1,3}(?:\\.[0-9]{1,2})?(?:em|rem|px|%))")
        private val WEIGHTS = setOf("normal", "bold", "bolder", "lighter", "100", "200", "300", "400", "500", "600", "700", "800", "900")
        val PRESERVED_SPACE = setOf("pre", "pre-line", "pre-wrap", "break-spaces")
        val ALIGNMENTS = setOf("left", "right", "center", "start", "end", "justify")
    }
}

internal const val MAX_EPUB_CSS_BYTES = 128 * 1024
