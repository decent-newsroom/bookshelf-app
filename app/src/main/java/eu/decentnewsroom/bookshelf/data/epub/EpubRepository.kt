package eu.decentnewsroom.bookshelf.data.epub

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** Metadata for an app-private, unchanged EPUB file. The id identifies the exact file bytes. */
data class EpubBook(
    val id: String,
    val title: String,
    val author: String,
    val coverPath: String? = null,
    val language: String = "",
    val identifier: String = "",
    val publisher: String = "",
    val description: String = "",
)

class EpubRepository(context: Context) {
    private val directory = File(context.filesDir, "bookshelf/epubs").apply { mkdirs() }
    private val resolver = context.contentResolver
    private val readerPreferences = context.getSharedPreferences("epub-reading-v1", Context.MODE_PRIVATE)

    /** Copies and validates before making an import visible; identical files are deduplicated. */
    suspend fun importEpub(uri: Uri): EpubBook = withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("import-", ".tmp", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = resolver.openInputStream(uri) ?: error("Cannot open EPUB")
            input.use { source ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var size = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= MAX_ARCHIVE_BYTES) { "EPUB is too large" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val id = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            synchronized(LOCK) {
                readBook(id)?.takeIf { file(it).isFile } ?: run {
                    val parsed = inspect(temporary, id)
                    val destination = File(directory, "$id.epub")
                    require(temporary.renameTo(destination)) { "Could not save EPUB" }
                    try {
                        parsed.cover?.let { File(directory, "$id.cover").writeBytes(it) }
                        writeBook(parsed.book)
                    } catch (e: Exception) {
                        destination.delete()
                        File(directory, "$id.cover").delete()
                        throw e
                    }
                    parsed.book
                }
            }
        } finally {
            temporary.delete()
        }
    }

    fun books(): List<EpubBook> = synchronized(LOCK) {
        directory.listFiles().orEmpty().filter { it.name.matches(Regex("[0-9a-f]{64}\\.json")) }
            .sortedBy { it.lastModified() }
            .mapNotNull { readBook(it.name.removeSuffix(".json")) }
            .filter { file(it).isFile }
    }

    fun file(book: EpubBook): File {
        require(book.id.matches(Regex("[0-9a-f]{64}")))
        return File(directory, "${book.id}.epub")
    }

    fun remove(id: String) = synchronized(LOCK) {
        require(id.matches(Regex("[0-9a-f]{64}")))
        File(directory, "$id.json").delete()
        File(directory, "$id.json.bak").delete()
        File(directory, "$id.cover").delete()
        File(directory, "$id.epub").delete()
        readerPreferences.edit().remove("$id.path").remove("$id.scroll").remove("$id.locator").apply()
        Unit
    }

    private fun readBook(id: String): EpubBook? = runCatching {
        val json = JSONObject(AtomicFile(File(directory, "$id.json")).openRead().bufferedReader().use { it.readText() })
        EpubBook(id, json.getString("title"), json.optString("author"),
            File(directory, "$id.cover").takeIf { it.isFile }?.absolutePath,
            json.optString("language"), json.optString("identifier"), json.optString("publisher"),
            json.optString("description"))
    }.getOrNull()

    private fun writeBook(book: EpubBook) {
        val atomic = AtomicFile(File(directory, "${book.id}.json"))
        val output = atomic.startWrite()
        try {
            val json = JSONObject().put("title", book.title).put("author", book.author)
                .put("language", book.language).put("identifier", book.identifier)
                .put("publisher", book.publisher).put("description", book.description)
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw e
        }
    }

    private data class Parsed(val book: EpubBook, val cover: ByteArray?)

    private fun inspect(file: File, id: String): Parsed = ZipFile(file).use { zip ->
        val entries = zip.entries().asSequence().toList()
        require(entries.size <= MAX_ENTRIES) { "EPUB contains too many files" }
        val names = mutableSetOf<String>()
        var total = 0L
        entries.forEach { entry ->
            require(safePath(entry.name) && names.add(entry.name)) { "Invalid EPUB archive path" }
            if (!entry.isDirectory) {
                var size = 0L
                zip.getInputStream(entry).use { stream ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        size += count
                        total += count
                        require(size <= MAX_ENTRY_BYTES && total <= MAX_EXPANDED_BYTES) { "EPUB expands beyond the supported size" }
                    }
                }
            }
        }
        fun bytes(name: String, limit: Int = MAX_XML_BYTES): ByteArray {
            val entry = zip.getEntry(name) ?: error("Missing EPUB file: $name")
            require(!entry.isDirectory && entry.size in 0..limit.toLong()) { "EPUB metadata is too large" }
            return zip.getInputStream(entry).use { it.readBytes() }
        }
        require(String(bytes("mimetype", 128), Charsets.US_ASCII).trim() == "application/epub+zip") { "Not an EPUB publication" }
        if (zip.getEntry("META-INF/encryption.xml") != null) {
            val encrypted = xml(bytes("META-INF/encryption.xml"))
            val methods = encrypted.getElementsByTagNameNS("*", "EncryptionMethod")
            for (index in 0 until methods.length) {
                val algorithm = (methods.item(index) as org.w3c.dom.Element).getAttribute("Algorithm")
                require(algorithm in FONT_OBFUSCATION_ALGORITHMS) { "DRM-protected EPUBs are not supported" }
            }
            require(methods.length > 0) { "Unsupported encrypted EPUB" }
        }
        val container = xml(bytes("META-INF/container.xml"))
        val root = container.getElementsByTagNameNS("*", "rootfile").item(0) as? org.w3c.dom.Element
            ?: error("Missing EPUB package")
        val packagePath = root.getAttribute("full-path")
        require(safePath(packagePath)) { "Invalid EPUB package path" }
        val packageDoc = xml(bytes(packagePath))
        require(packageDoc.getElementsByTagNameNS("*", "itemref").length > 0) { "EPUB has no reading order" }
        val metadata = packageDoc.getElementsByTagNameNS("*", "metadata").item(0) as? org.w3c.dom.Element
            ?: error("Missing EPUB metadata")
        fun values(tag: String): List<String> {
            val nodes = metadata.getElementsByTagNameNS("*", tag)
            return (0 until nodes.length).mapNotNull { nodes.item(it).textContent?.trim()?.takeIf(String::isNotBlank) }
        }
        val title = values("title").firstOrNull() ?: error("EPUB has no title")
        val manifest = packageDoc.getElementsByTagNameNS("*", "item")
        val coverId = (0 until metadata.getElementsByTagNameNS("*", "meta").length)
            .mapNotNull { metadata.getElementsByTagNameNS("*", "meta").item(it) as? org.w3c.dom.Element }
            .firstOrNull { it.getAttribute("name") == "cover" }?.getAttribute("content")
        val items = (0 until manifest.length).mapNotNull { manifest.item(it) as? org.w3c.dom.Element }
        val coverItem = items.firstOrNull { it.getAttribute("properties").split(' ').contains("cover-image") }
            ?: items.firstOrNull { coverId != null && it.getAttribute("id") == coverId }
        val cover = coverItem?.let {
            val path = resolvePath(packagePath, it.getAttribute("href"))
            if (path == null) null else runCatching { bytes(path, MAX_COVER_BYTES) }.getOrNull()
        }
        Parsed(EpubBook(id, title, values("creator").joinToString(", "),
            if (cover != null) File(directory, "$id.cover").absolutePath else null,
            values("language").firstOrNull().orEmpty(), values("identifier").firstOrNull().orEmpty(),
            values("publisher").firstOrNull().orEmpty(), values("description").firstOrNull().orEmpty()), cover)
    }

    internal fun xml(bytes: ByteArray, allowDoctype: Boolean = false): Document {
        // Android's pull parser does not process DTDs unless explicitly enabled. Inspect
        // tokens as well, so documents with declarations or custom entities fail closed.
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(bytes.inputStream(), null)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
        val stack = ArrayDeque<Element>()
        var nodes = 0
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.DOCDECL -> if (!allowDoctype) error("EPUB XML declarations are not supported")
                XmlPullParser.START_TAG -> {
                    require(stack.size < 256 && ++nodes <= 100_000) { "EPUB XML is too complex" }
                    val element = document.createElementNS(parser.namespace.orEmpty().ifEmpty { null }, parser.name)
                    for (i in 0 until parser.attributeCount) {
                        element.setAttributeNS(parser.getAttributeNamespace(i).orEmpty().ifEmpty { null },
                            parser.getAttributeName(i), parser.getAttributeValue(i))
                    }
                    if (stack.isEmpty()) document.appendChild(element) else stack.last().appendChild(element)
                    stack.addLast(element)
                }
                XmlPullParser.END_TAG -> stack.removeLast()
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.IGNORABLE_WHITESPACE ->
                    if (stack.isNotEmpty()) stack.last().appendChild(document.createTextNode(parser.text.orEmpty()))
                XmlPullParser.ENTITY_REF -> {
                    require(parser.name in setOf("amp", "lt", "gt", "quot", "apos") || parser.name.startsWith("#")) {
                        "EPUB XML entities are not supported"
                    }
                    if (stack.isNotEmpty()) stack.last().appendChild(document.createTextNode(parser.text.orEmpty()))
                }
            }
        }
        require(document.documentElement != null && stack.isEmpty()) { "Invalid EPUB XML" }
        return document
    }

    private fun safePath(path: String): Boolean = path.isNotEmpty() && !path.startsWith('/') &&
        !path.contains('\\') && path.split('/').none { it == ".." || it == "." }

    private fun resolvePath(base: String, href: String): String? {
        val decoded = runCatching { Uri.decode(href.substringBefore('#').substringBefore('?')) }.getOrNull() ?: return null
        if (decoded.startsWith('/') || decoded.contains('\\') || decoded.contains(':')) return null
        val path = runCatching { URI(null, null, "/$base", null).resolve(URI(null, null, decoded, null)).normalize().path.removePrefix("/") }.getOrNull() ?: return null
        return path.takeIf(::safePath)
    }

    companion object {
        private val LOCK = Any()
        private const val MAX_ARCHIVE_BYTES = 256L * 1024 * 1024
        private const val MAX_EXPANDED_BYTES = 512L * 1024 * 1024
        private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
        private const val MAX_ENTRIES = 10000
        private const val MAX_XML_BYTES = 4 * 1024 * 1024
        private const val MAX_COVER_BYTES = 16 * 1024 * 1024
        private val FONT_OBFUSCATION_ALGORITHMS = setOf(
            "http://www.idpf.org/2008/embedding",
            "http://ns.adobe.com/pdf/enc#RC",
        )
    }
}

