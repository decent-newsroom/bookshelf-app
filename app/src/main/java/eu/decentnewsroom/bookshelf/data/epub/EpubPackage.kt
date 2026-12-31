package eu.decentnewsroom.bookshelf.data.epub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.SAXNotRecognizedException
import org.xml.sax.SAXNotSupportedException
import org.xml.sax.ext.DefaultHandler2
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory

internal const val EPUB_ARCHIVE_BYTES = 256L * 1024 * 1024
internal const val EPUB_MAX_ENTRIES = 10_000
private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
private const val MAX_EXPANDED_BYTES = 512L * 1024 * 1024
private const val MAX_XML_BYTES = 4 * 1024 * 1024
private const val MAX_XML_DEPTH = 256
private const val MAX_COVER_BYTES = 16 * 1024 * 1024
private const val MAX_REFERENCE_LENGTH = 4096
private const val XHTML = "application/xhtml+xml"
private const val NCX = "application/x-dtbncx+xml"
private const val ROOT_MEDIA_TYPE = "application/oebps-package+xml"
private val WHITESPACE = Regex("\\s+")
private val FONT_OBFUSCATION = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
private val FONT_TYPES = setOf(
    "application/font-sfnt", "application/font-woff", "application/vnd.ms-opentype",
    "application/x-font-opentype", "application/x-font-otf", "application/x-font-ttf",
    "font/otf", "font/sfnt", "font/ttf", "font/woff", "font/woff2",
)

internal class EpubPackageException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {
    enum class Reason { INVALID, LIMIT, FIXED_LAYOUT, DRM, UNSUPPORTED }
}

private fun invalid(message: String): Nothing =
    throw EpubPackageException(EpubPackageException.Reason.INVALID, message)

internal fun epubLimit(message: String): Nothing =
    throw EpubPackageException(EpubPackageException.Reason.LIMIT, message)

private fun fixedLayout(): Nothing =
    throw EpubPackageException(EpubPackageException.Reason.FIXED_LAYOUT, "Fixed-layout EPUBs are not supported")

private fun drm(): Nothing =
    throw EpubPackageException(EpubPackageException.Reason.DRM, "Encrypted or DRM-protected EPUB content is not supported")

internal data class EpubReference(val path: String, val fragment: String?)
internal data class EpubResource(val path: String, val mediaType: String, val properties: Set<String>)
internal data class EpubSpineOccurrence(val ordinal: Int, val path: String, val linear: Boolean, val key: String)
internal data class EpubTarget(val occurrence: EpubSpineOccurrence, val fragment: String? = null)
internal data class EpubOutlineEntry(
    val key: String,
    val parentKey: String?,
    val depth: Int,
    val title: String,
    val target: EpubTarget?,
)

internal class EpubPackage(
    val hash: String,
    private val file: File,
    private val resources: Map<String, EpubResource>,
    val spine: List<EpubSpineOccurrence>,
    val contents: List<EpubOutlineEntry>,
    val isbn: String? = null,
) {
    private val occurrences = spine.groupBy(EpubSpineOccurrence::path)

    fun resource(path: String): EpubResource? = resources[path]

    fun resolve(basePath: String, href: String): EpubReference? =
        resolveArchiveReference(basePath, href)?.takeIf { resources.containsKey(it.path) }

    fun target(reference: EpubReference, currentOccurrence: EpubSpineOccurrence? = null): EpubTarget? {
        if (resources[reference.path]?.mediaType != XHTML) return null
        val matching = occurrences[reference.path].orEmpty()
        val occurrence = currentOccurrence?.takeIf { it.path == reference.path } ?: matching.firstOrNull()
            ?: EpubSpineOccurrence(-1, reference.path, false, occurrenceKey(hash, -1, reference.path))
        return EpubTarget(occurrence, reference.fragment)
    }

    suspend fun read(path: String, limit: Int): ByteArray = withContext(Dispatchers.IO) {
        if (path !in resources) invalid("The EPUB resource is unavailable")
        val coroutine = currentCoroutineContext()
        checkedZip(file) { zip -> zip.readEntry(path, limit, coroutine::ensureActive) }
    }
}

internal data class EpubInspection(val book: EpubBook, val cover: ByteArray?, val index: EpubPackage)

internal fun inspectEpub(
    file: File,
    hash: String,
    validateExpansion: Boolean,
    checkActive: () -> Unit,
): EpubInspection = checkedZip(file) { zip ->
    val names = zip.validateEntries(validateExpansion, checkActive)
    val mimetype = zip.readEntry("mimetype", 128, checkActive).toString(Charsets.US_ASCII).trim()
    if (mimetype != "application/epub+zip") invalid("This file is not an EPUB publication")

    fun xml(path: String): Document = parseEpubXml(zip.readEntry(path, MAX_XML_BYTES, checkActive), checkActive)
    val container = xml("META-INF/container.xml").documentElement
    if (container.localName != "container") invalid("Invalid EPUB container")
    val root = container.child("rootfiles")?.children("rootfile")?.firstOrNull {
        val mediaType = it.getAttribute("media-type")
        mediaType.isEmpty() || mediaType == ROOT_MEDIA_TYPE
    } ?: invalid("Missing EPUB package")
    val packagePath = resolveArchiveReference("", root.getAttribute("full-path"))
        ?.takeIf { it.fragment == null && it.path in names }?.path ?: invalid("Invalid EPUB package path")
    val packageElement = xml(packagePath).documentElement
    if (packageElement.localName != "package") invalid("Invalid EPUB package")
    val metadata = packageElement.child("metadata") ?: invalid("Missing EPUB metadata")
    if (metadata.children("meta").any {
            it.getAttribute("property").substringAfter(':') == "layout" && it.textContent.trim() == "pre-paginated" ||
                it.getAttribute("name").lowercase() in setOf("fixed-layout", "layout") &&
                it.getAttribute("content").lowercase() in setOf("true", "pre-paginated")
        }) fixedLayout()

    val manifest = packageElement.child("manifest") ?: invalid("Missing EPUB manifest")
    val seenIds = mutableSetOf<String>()
    val resolvedPaths = mutableSetOf<String>()
    val resourcesById = linkedMapOf<String, EpubResource>()
    for (item in manifest.children("item")) {
        checkActive()
        val id = item.getAttribute("id")
        if (id.isBlank() || !seenIds.add(id)) invalid("EPUB manifest contains an invalid or repeated item ID")
        val path = resolveArchiveReference(packagePath, item.getAttribute("href"))
            ?.takeIf { it.fragment == null && it.path in names }?.path ?: continue
        if (!resolvedPaths.add(path)) invalid("EPUB manifest contains ambiguous resource paths")
        resourcesById[id] = EpubResource(path, item.getAttribute("media-type").trim().lowercase(), item.tokens("properties"))
    }

    val spineElement = packageElement.child("spine") ?: invalid("EPUB has no reading order")
    val spine = spineElement.children("itemref").mapIndexedNotNull { ordinal, item ->
        checkActive()
        if (ordinal >= EPUB_MAX_ENTRIES) epubLimit("EPUB reading order contains more than 10,000 entries")
        val linear = item.getAttribute("linear") != "no"
        val resource = resourcesById[item.getAttribute("idref")]
        if (!linear && resource?.mediaType != XHTML) return@mapIndexedNotNull null
        if (resource == null) invalid("EPUB reading order refers to an unavailable document")
        if ("rendition:layout-pre-paginated" in item.tokens("properties") ||
            "rendition:layout-pre-paginated" in resource.properties
        ) fixedLayout()
        if (resource.mediaType != XHTML) throw EpubPackageException(
            EpubPackageException.Reason.UNSUPPORTED,
            "EPUB reading order contains unsupported content. Reflowable XHTML is required.",
        )
        EpubSpineOccurrence(ordinal, resource.path, linear, occurrenceKey(hash, ordinal, resource.path))
    }.toList()
    if (spine.none(EpubSpineOccurrence::linear)) invalid("EPUB has no linear reading order")

    val resources = resourcesById.values.associateBy(EpubResource::path)
    if ("META-INF/encryption.xml" in names) {
        val encrypted = xml("META-INF/encryption.xml").documentElement
        if (encrypted.localName != "encryption") drm()
        val encryptedData = encrypted.children("EncryptedData").toList()
        val declared = mutableSetOf<String>()
        val used = spine.mapTo(mutableSetOf(), EpubSpineOccurrence::path)
        if (encryptedData.isEmpty()) drm()
        for (data in encryptedData) {
            checkActive()
            val method = data.children("EncryptionMethod").singleOrNull() ?: drm()
            if (method.getAttribute("Algorithm") !in FONT_OBFUSCATION) drm()
            val reference = data.children("CipherData").singleOrNull()
                ?.children("CipherReference")?.singleOrNull() ?: drm()
            val location = resolveArchiveReference("", reference.getAttribute("URI"))
                ?.takeIf { it.fragment == null } ?: drm()
            if (resources[location.path]?.mediaType !in FONT_TYPES || location.path in used || !declared.add(location.path)) drm()
        }
        // Reject malformed nested definitions even if a separate valid font definition is present.
        if (encrypted.getElementsByTagNameNS("*", "EncryptedData").length != declared.size ||
            encrypted.getElementsByTagNameNS("*", "EncryptionMethod").length != declared.size ||
            encrypted.getElementsByTagNameNS("*", "CipherReference").length != declared.size
        ) drm()
    }

    val coverId = metadata.children("meta").firstOrNull { it.getAttribute("name") == "cover" }?.getAttribute("content")
    val coverResource = resourcesById.values.firstOrNull { "cover-image" in it.properties } ?: coverId?.let(resourcesById::get)
    val cover = if (validateExpansion && coverResource?.mediaType in COVER_TYPES) {
        optionalEpubValue { zip.readEntry(checkNotNull(coverResource).path, MAX_COVER_BYTES, checkActive) }
    } else null

    val candidates = buildList {
        resourcesById.values.asSequence().filter { "nav" in it.properties && it.mediaType == XHTML }
            .take(8).forEach { add(it.path to false) }
        resourcesById[spineElement.getAttribute("toc")]?.takeIf { it.mediaType == NCX }?.let { add(it.path to true) }
        resourcesById.values.firstOrNull { it.mediaType == NCX }?.let { add(it.path to true) }
        packageElement.child("guide")?.children("reference")?.firstOrNull { "toc" in it.tokens("type") }?.let { guide ->
            val resource = resolveArchiveReference(packagePath, guide.getAttribute("href"))?.path?.let(resources::get)
            if (resource?.mediaType == XHTML) add(resource.path to false)
        }
        resourcesById.values.firstOrNull {
            it.mediaType == XHTML && it.path.substringAfterLast('/').substringBefore('.').lowercase() in setOf("toc", "nav", "contents")
        }?.let { add(it.path to false) }
    }.distinct()

    val outline = if (validateExpansion) emptyList() else buildEpubOutline(
        spine.filter(EpubSpineOccurrence::linear),
        candidates,
        read = { path, limit, sample -> zip.readEntry(path, limit, checkActive, sample) },
        checkActive = checkActive,
    )
    fun metadataValues(name: String): List<String> = metadata.children(name)
        .map { it.textContent.trim() }.filter(String::isNotBlank).toList()

    val title = metadataValues("title").firstOrNull() ?: invalid("EPUB has no title")
    val book = EpubBook(
        hash, title, metadataValues("creator").joinToString(", "),
        language = metadataValues("language").firstOrNull().orEmpty(),
        identifier = metadataValues("identifier").firstOrNull().orEmpty(),
        publisher = metadataValues("publisher").firstOrNull().orEmpty(),
        description = metadataValues("description").firstOrNull().orEmpty(),
    )
    // Re-read all identifiers from the original OPF, including for previously imported books.
    val isbn = epubIsbn(
        packageElement.getAttribute("unique-identifier"),
        metadata.children("identifier"), metadata.children("meta"), metadata.children("source"),
    )
    EpubInspection(book, cover, EpubPackage(hash, file, resources, spine, outline, isbn))
}

private val COVER_TYPES = setOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/bmp", "image/avif")

private fun occurrenceKey(hash: String, ordinal: Int, path: String): String = "$hash:$ordinal:$path"

private inline fun <T> checkedZip(file: File, block: (ZipFile) -> T): T = try {
    if (file.length() > EPUB_ARCHIVE_BYTES) epubLimit("EPUB exceeds the 256 MiB import limit")
    ZipFile(file).use(block)
} catch (error: EpubPackageException) {
    throw error
} catch (error: IOException) {
    throw EpubPackageException(EpubPackageException.Reason.INVALID, "The EPUB archive is invalid or unreadable", error)
}

internal inline fun <T> optionalEpubValue(block: () -> T): T? = try {
    block()
} catch (_: IOException) {
    null
}

private fun ZipFile.validateEntries(validateExpansion: Boolean, checkActive: () -> Unit): Set<String> {
    if (size() > EPUB_MAX_ENTRIES) epubLimit("EPUB contains more than 10,000 files")
    val entries = entries()
    val seen = HashSet<String>()
    val files = HashSet<String>()
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (entries.hasMoreElements()) {
        checkActive()
        val entry = entries.nextElement()
        val name = entry.name.removeSuffix("/")
        if (!safeArchivePath(name) || !seen.add(name)) invalid("EPUB contains unsafe or duplicate archive paths")
        if (entry.isDirectory) continue
        files.add(name)
        if (entry.size > MAX_ENTRY_BYTES) epubLimit("An EPUB file expands beyond 64 MiB")
        if (validateExpansion) {
            readChecked(entry, MAX_ENTRY_BYTES, buffer, checkActive) { _, count ->
                total += count
                if (total > MAX_EXPANDED_BYTES) epubLimit("EPUB expands beyond 512 MiB")
            }
        } else {
            total += entry.size.coerceAtLeast(0)
            if (total > MAX_EXPANDED_BYTES) epubLimit("EPUB expands beyond 512 MiB")
        }
    }
    val orderedNames = java.util.TreeSet(seen)
    for (name in files) {
        checkActive()
        val prefix = "$name/"
        if (orderedNames.ceiling(prefix)?.startsWith(prefix) == true) invalid("EPUB archive paths conflict")
    }
    return files
}

private fun ZipFile.readEntry(
    name: String,
    limit: Int,
    checkActive: () -> Unit,
    sample: Boolean = false,
): ByteArray {
    require(limit in 1..MAX_ENTRY_BYTES.toInt())
    val entry = getEntry(name)?.takeUnless(ZipEntry::isDirectory) ?: invalid("An EPUB resource is missing")
    if (!sample && entry.size > limit) epubLimit("An EPUB resource exceeds its supported size")
    val output = ByteArrayOutputStream(minOf(entry.size.coerceAtLeast(0), limit.toLong(), 32L * 1024).toInt())
    readChecked(entry, limit.toLong(), ByteArray(16 * 1024), checkActive, sample) { chunk, count ->
        output.write(chunk, 0, count.toInt())
    }
    return output.toByteArray()
}

private inline fun ZipFile.readChecked(
    entry: ZipEntry,
    limit: Long,
    buffer: ByteArray,
    checkActive: () -> Unit,
    sample: Boolean = false,
    onRead: (ByteArray, Long) -> Unit,
): Long {
    val crc = CRC32()
    var total = 0L
    getInputStream(entry).use { input ->
        while (!sample || total < limit) {
            checkActive()
            val max = if (sample) minOf(buffer.size.toLong(), limit - total).toInt() else buffer.size
            val count = input.read(buffer, 0, max)
            if (count < 0) break
            total += count
            if (total > limit) epubLimit("An EPUB resource exceeds its supported size")
            crc.update(buffer, 0, count)
            onRead(buffer, count.toLong())
        }
    }
    if (!sample || total < limit) {
        if (entry.size != total || entry.crc != crc.value) invalid("An EPUB file is damaged")
    }
    return total
}

private fun parseEpubXml(bytes: ByteArray, checkActive: () -> Unit): Document {
    val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
    val handler = object : DefaultHandler2() {
        private val elements = ArrayDeque<Element>()
        private var count = 0

        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            throw SAXException("DTD prohibited")
        }

        override fun resolveEntity(publicId: String?, systemId: String?) = throw SAXException("External entity prohibited")

        override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?) =
            throw SAXException("External entity prohibited")

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            checkActive()
            if (elements.size >= MAX_XML_DEPTH || ++count > 100_000) throw SAXException(
                EpubPackageException(EpubPackageException.Reason.LIMIT, "EPUB XML exceeds its complexity limit"),
            )
            val element = document.createElementNS(uri.ifEmpty { null }, qName.ifEmpty { localName })
            for (index in 0 until attributes.length) {
                val namespace = attributes.getURI(index).ifEmpty { null }
                val name = attributes.getQName(index).ifEmpty { attributes.getLocalName(index) }
                element.setAttributeNS(namespace, name, attributes.getValue(index))
            }
            if (elements.isEmpty()) document.appendChild(element) else elements.last().appendChild(element)
            elements.addLast(element)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            elements.removeLast()
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            checkActive()
            elements.lastOrNull()?.appendChild(document.createTextNode(String(ch, start, length)))
        }
    }
    try {
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
        // Let the EPUB handler report the first excess level as LIMIT. JAXP's own cap remains a backstop.
        try {
            reader.setProperty("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", (MAX_XML_DEPTH + 1).toString())
        } catch (_: SAXNotRecognizedException) {
            // SAX providers without this property still use the handler's depth check.
        } catch (_: SAXNotSupportedException) {
            // Some providers recognize the property but do not allow setting it.
        }
        reader.setFeature("http://xml.org/sax/features/external-general-entities", false)
        reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        reader.entityResolver = handler
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.parse(org.xml.sax.InputSource(bytes.inputStream()))
    } catch (error: SAXException) {
        (error.exception as? EpubPackageException)?.let { throw it }
        throw EpubPackageException(EpubPackageException.Reason.INVALID, "EPUB contains invalid or unsupported XML", error)
    }
    return document
}

private fun Element.children(name: String): Sequence<Element> = sequence {
    var node = firstChild
    while (node != null) {
        if (node is Element && node.localName == name) yield(node)
        node = node.nextSibling
    }
}

private fun Element.child(name: String): Element? = children(name).firstOrNull()

private fun Element.tokens(attribute: String): Set<String> =
    getAttribute(attribute).trim().split(WHITESPACE).filter(String::isNotEmpty).toSet()

private fun safeArchivePath(path: String): Boolean =
    path.isNotEmpty() && path.length <= MAX_REFERENCE_LENGTH &&
        path.none { it == '\\' || it == ':' || it.isISOControl() || it == '\uFFFD' } &&
        path.split('/').none { it.isEmpty() || it == "." || it == ".." }

/** Returns an archive-only reference. Percent escapes are decoded exactly once. */
internal fun resolveArchiveReference(base: String, href: String): EpubReference? {
    if (href.isBlank() || href.length > MAX_REFERENCE_LENGTH || href.any(Char::isISOControl)) return null
    val rawPath = href.substringBefore('#').substringBefore('?')
    if (rawPath.startsWith('/') || rawPath.any { it == '\\' || it == ':' }) return null
    val fragment = href.substringAfter('#', "").takeIf(String::isNotEmpty)?.let { decodeReferencePart(it) ?: return null }
    if (rawPath.isEmpty()) return base.takeIf(::safeArchivePath)?.let { EpubReference(it, fragment) }
    val parts = if (base.isEmpty()) mutableListOf() else base.split('/').dropLast(1).toMutableList()
    for (raw in rawPath.split('/')) {
        val part = decodeReferencePart(raw) ?: return null
        if (part.any { it == '/' || it == '\\' || it == ':' }) return null
        when (part) {
            "" -> return null
            "." -> Unit
            ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
            else -> parts.add(part)
        }
    }
    val path = parts.joinToString("/").takeIf(::safeArchivePath) ?: return null
    return EpubReference(path, fragment)
}

private fun decodeReferencePart(value: String): String? {
    val decoded = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        if (value[index] != '%') {
            decoded.append(value[index++])
            continue
        }
        val bytes = ByteArrayOutputStream()
        while (index < value.length && value[index] == '%') {
            if (index + 2 >= value.length) return null
            val high = asciiHex(value[index + 1]) ?: return null
            val low = asciiHex(value[index + 2]) ?: return null
            bytes.write((high shl 4) + low)
            index += 3
        }
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            return null
        }
        decoded.append(text)
    }
    return decoded.toString().takeUnless { it.any(Char::isISOControl) }
}

private fun asciiHex(character: Char): Int? = when (character) {
    in '0'..'9' -> character - '0'
    in 'a'..'f' -> character - 'a' + 10
    in 'A'..'F' -> character - 'A' + 10
    else -> null
}
