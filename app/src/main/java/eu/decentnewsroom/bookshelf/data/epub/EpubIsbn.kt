package eu.decentnewsroom.bookshelf.data.epub

import org.w3c.dom.Element

private const val OPF = "http://www.idpf.org/2007/opf"
private const val DC = "http://purl.org/dc/elements/1.1/"
private val ISBN_TYPE = Regex("""(?:e-?)?isbn(?:[ -]?(10|13))?""", RegexOption.IGNORE_CASE)
private val ISBN_PREFIX = Regex("""^(?:urn:)?${ISBN_TYPE.pattern}(?:\s*:\s*|\s+)""", RegexOption.IGNORE_CASE)
private val ISBN_NUMBER = Regex("""[0-9][0-9\s\p{Zs}\p{Pd}]*[0-9Xx]""")
private val EBOOK_IDS = setOf("eisbn", "ebook-isbn", "epub-isbn")

/** Match the entire field. Never extract a number from a URL, UUID, path or free text. */
internal fun normalizeIsbn(value: String): String? {
    if (value.length > 128) return null
    val text = value.trim()
    val prefix = ISBN_PREFIX.find(text)
    val number = text.drop(prefix?.value?.length ?: 0)
    if (!ISBN_NUMBER.matches(number)) return null
    val isbn = number.filter { it in '0'..'9' || it == 'X' || it == 'x' }.uppercase()
    val declaredLength = prefix?.groupValues?.get(1)?.toIntOrNull()
    if (declaredLength != null && isbn.length != declaredLength) return null
    val valid = when (isbn.length) {
        10 -> isbn.any { it != isbn.first() } && isbn.indices.sumOf { i ->
            (10 - i) * (if (isbn[i] == 'X') 10 else isbn[i] - '0')
        } % 11 == 0
        // The 979-0 prefix identifies printed music (ISMN).
        13 -> (isbn.startsWith("978") || (isbn.startsWith("979") && !isbn.startsWith("9790"))) &&
            isbn.last() != 'X' && isbn.indices.sumOf { i ->
                (isbn[i] - '0') * (if (i % 2 == 0) 1 else 3)
            } % 10 == 0
        else -> false
    }
    return isbn.takeIf { valid }
}

private data class IsbnCandidate(val number: String, val priority: Int)

private fun typedIsbn(type: String, text: String): String? {
    val declared = ISBN_TYPE.matchEntire(type) ?: return null
    val length = declared.groupValues[1].toIntOrNull()
    return normalizeIsbn(text)?.takeIf { length == null || it.length == length }
}

/** OPF 2 uses opf:scheme, OPF 3 can refine an identifier with an ONIX code list 5 type. */
internal fun epubIsbn(
    uniqueId: String,
    identifiers: Sequence<Element>,
    metadata: Sequence<Element>,
    sources: Sequence<Element>,
): String? {
    val fields = metadata.filter { it.namespaceURI == OPF || it.namespaceURI.isNullOrEmpty() }
    val refinements = buildMap {
        for (field in fields) {
            if (field.getAttribute("property") != "identifier-type") continue
            val ref = field.getAttribute("refines")
            if (!ref.startsWith('#') || ref.length == 1) continue
            val value = field.textContent.trim()
            val type = if (field.getAttribute("scheme").equals("onix:codelist5", ignoreCase = true)) {
                when (value) {
                    "02" -> "ISBN-10"
                    "15" -> "ISBN-13"
                    else -> value
                }
            } else value
            put(ref.drop(1), type)
        }
    }

    fun candidate(element: Element, source: Boolean): IsbnCandidate? {
        if (element.namespaceURI != DC && element.namespaceURI != OPF && !element.namespaceURI.isNullOrEmpty()) return null
        val id = element.getAttribute("id")
        val type = refinements[id] ?: element.getAttributeNS(OPF, "scheme").ifBlank { element.getAttribute("scheme") }.trim()
        val text = element.textContent.trim()
        val number = (if (type.isEmpty()) normalizeIsbn(text) else typedIsbn(type, text)) ?: return null
        val explicit = type.isNotEmpty() || text.first().isLetter()
        if (source && !explicit) return null
        val priority = when {
            type.startsWith("e", ignoreCase = true) || text.startsWith("e", ignoreCase = true) ||
                id.lowercase() in EBOOK_IDS -> 3
            id.isNotEmpty() && id == uniqueId -> 2
            explicit -> 1
            else -> 0
        }
        return IsbnCandidate(number, priority)
    }

    val byEdition = compareBy<IsbnCandidate> { it.priority }.thenBy { it.number.length }
    return identifiers.mapNotNull { candidate(it, source = false) }.maxWithOrNull(byEdition)?.number
        ?: fields.firstNotNullOfOrNull { field ->
            if (field.hasAttribute("refines")) return@firstNotNullOfOrNull null
            val name = field.getAttribute("property").ifBlank { field.getAttribute("name") }.lowercase()
            typedIsbn(name.removePrefix("schema:"), field.getAttribute("content").ifBlank { field.textContent })
        }
        // A dc:source may identify the print edition. Use it only as an explicit last resort.
        ?: sources.mapNotNull { candidate(it, source = true) }.maxWithOrNull(byEdition)?.number
}
