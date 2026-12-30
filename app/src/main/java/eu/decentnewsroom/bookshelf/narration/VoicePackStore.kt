package eu.decentnewsroom.bookshelf.narration

import eu.decentnewsroom.bookshelf.data.connectivity.isPublicMediaUrl
import eu.decentnewsroom.bookshelf.data.connectivity.publicMediaClientBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/** Process-owned. The monitor only guards state transitions and leases, never disk or network IO. */
internal class VoicePackStore(
    private val root: File,
    private val scope: CoroutineScope,
    private val online: () -> Boolean,
    override val catalogue: List<VoicePack>,
    private val espeakSha256: String = ESPEAK_SHA256,
    clientFactory: () -> OkHttpClient = {
        publicMediaClientBuilder(online).callTimeout(30, TimeUnit.MINUTES).build()
    },
) : VoicePackControls {
    private val client by lazy(clientFactory)
    private val packs = catalogue.associateBy { it.id }
    private val statuses = MutableStateFlow(packs.mapValues { VoicePackState() })
    override val state = statuses.asStateFlow()
    private val installs = mutableMapOf<String, Job>()
    private val leases = mutableMapOf<String, Int>()
    // eSpeak keeps the first data path for the lifetime of the process. All dependent
    // packs must use this one verified directory, even when switching between models.
    private val data = File(root, ESPEAK)
    private val dependents = packs.filterValues { it.usesEspeak }.keys
    private val filesystem = Mutex()
    // Keep a batch of requested voices from allocating one BZip2 decoder per model at once.
    private val decompression = Mutex()

    init {
        val validId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}")
        require(packs.size == catalogue.size && ESPEAK !in packs && packs.keys.all(validId::matches))
        scope.launch(Dispatchers.IO) {
            // A catalogue update can retire an interrupted download's id. Never remove an
            // installed model implicitly when sweeping these private working directories.
            if (root.directoryWithoutLinks()) root.listFiles().orEmpty().forEach { child ->
                val id = child.name.removePrefix(".").removeSuffix(".partial")
                if (id !in packs && validId.matches(id) && child == staging(id)) runCatching { child.erase() }
            }
            if (root.directoryWithoutLinks()) runCatching { pruneData() }
            for ((id, pack) in packs) {
                val status = try {
                    checkRoot()
                    staging(id).erase()
                    val directory = File(root, id)
                    if (Files.exists(directory.toPath(), NOFOLLOW_LINKS)) {
                        filesystem.withLock {
                            if (pack.usesEspeak && File(directory, ESPEAK).existsWithoutLinks()) {
                                // Migrate self-contained installs without downloading anything again.
                                verifyAndShare(pack, directory, staging(id))
                                staging(id).erase()
                            } else {
                                // Defer reading model weights until the user actually listens.
                                pack.validate(directory, verifyHashes = false, shared = data)
                            }
                        }
                        VoicePackState(VoicePackPhase.Installed)
                    } else VoicePackState(VoicePackPhase.Available)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed("Voice pack is incomplete or damaged. Download it again.")
                }
                update(id, status)
            }
        }
    }

    @Synchronized
    override fun install(id: String) {
        val pack = packs[id] ?: return
        val status = statuses.value.getValue(id)
        if (status.inUse || status.phase !in setOf(VoicePackPhase.Available, VoicePackPhase.Failed)) return
        update(id, VoicePackState(VoicePackPhase.Downloading))
        var result = VoicePackState(VoicePackPhase.Available)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val stage = staging(id)
            try {
                checkRoot()
                requireOnline()
                stage.erase()
                val target = File(root, id)
                // A failed integrity check can leave a stale copy until the user requests replacement.
                filesystem.withLock {
                    target.erase()
                    pruneData()
                }
                if (root.usableSpace - RESERVE_BYTES - pack.downloadBytes < pack.installedBytes) {
                    throw PackFailure("Not enough storage to download and unpack this voice.")
                }
                if (!stage.mkdir()) throw IOException()
                val archive = File(stage, "download")
                download(pack, archive)
                update(id, VoicePackState(VoicePackPhase.Installing, pack.downloadBytes))
                val directory = File(stage, "files")
                if (!directory.mkdir()) throw IOException()
                decompression.withLock {
                    if (root.usableSpace - RESERVE_BYTES < pack.installedBytes) {
                        throw PackFailure("Not enough storage to unpack this voice.")
                    }
                    pack.extract(archive, directory)
                }
                File(directory, MARKER).writeText(pack.sha256)
                filesystem.withLock {
                    try {
                        verifyAndShare(pack, directory, File(stage, "duplicate"))
                        currentCoroutineContext().ensureActive()
                        Files.move(directory.toPath(), target.toPath(), ATOMIC_MOVE)
                    } catch (failure: Exception) {
                        runCatching { pruneData() }
                        throw failure
                    }
                }
                result = VoicePackState(VoicePackPhase.Installed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isActive) result = failed((error as? PackFailure)?.message
                    ?: "Could not install this voice. Check the connection and free storage, then retry.")
            } finally {
                if (root.directoryWithoutLinks()) runCatching { stage.erase() }
            }
        }
        installs[id] = job
        // Also runs when cancellation beats the first dispatch on IO.
        job.invokeOnCompletion {
            synchronized(this) {
                installs.remove(id)
                update(id, result)
            }
        }
        job.start()
    }

    @Synchronized
    override fun cancel(id: String) {
        installs[id]?.cancel()
    }

    @Synchronized
    override fun remove(id: String) {
        val status = statuses.value[id] ?: return
        if (status.inUse || status.phase !in setOf(VoicePackPhase.Installed, VoicePackPhase.Failed)) return
        update(id, VoicePackState(VoicePackPhase.Removing))
        scope.launch(Dispatchers.IO) {
            try {
                checkRoot()
                val stage = staging(id)
                stage.erase()
                val target = File(root, id)
                filesystem.withLock {
                    if (target.existsWithoutLinks()) Files.move(target.toPath(), stage.toPath(), ATOMIC_MOVE)
                    pruneData()
                }
                stage.erase()
                update(id, VoicePackState(VoicePackPhase.Available))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                update(id, failed("Could not remove this voice. Try again."))
            }
        }
    }

    /** Pair each successful acquire with release after native code has released the model. */
    suspend fun acquire(id: String): File {
        val pack = packs[id] ?: throw IOException("Unknown voice pack")
        synchronized(this) {
            val status = statuses.value.getValue(id)
            if (status.phase != VoicePackPhase.Installed) throw IOException("Voice pack unavailable")
            leases[id] = (leases[id] ?: 0) + 1
            update(id, status.copy(inUse = true))
        }
        try {
            return withContext(Dispatchers.IO) {
                checkRoot()
                filesystem.withLock {
                    File(root, id).also { pack.validate(it, verifyHashes = true, shared = data) }
                }
            }
        } catch (cancelled: CancellationException) {
            release(id)
            throw cancelled
        } catch (error: Exception) {
            synchronized(this) {
                update(id, failed("Voice pack is damaged. Download it again.").copy(inUse = true))
                release(id)
            }
            throw IOException("Invalid voice pack", error)
        }
    }

    @Synchronized
    fun release(id: String) {
        val count = leases[id] ?: return
        if (count > 1) leases[id] = count - 1 else {
            leases.remove(id)
            update(id, statuses.value.getValue(id).copy(inUse = false))
        }
    }

    @Synchronized
    private fun update(id: String, status: VoicePackState) {
        statuses.value = statuses.value + (id to status)
    }

    private fun failed(message: String) = VoicePackState(VoicePackPhase.Failed, error = message)
    private fun staging(id: String) = File(root, ".$id.partial")

    @Synchronized
    private fun dataLeased() = leases.keys.any { it in dependents }

    /** Called under filesystem or before publishing any startup state. */
    private fun pruneData() {
        if (!dataLeased() && dependents.none { File(root, it).existsWithoutLinks() }) data.erase()
    }

    private suspend fun verifyAndShare(pack: VoicePack, directory: File, discard: File) {
        val dataHash = pack.validate(directory, verifyHashes = true)
        if (!pack.usesEspeak) return
        verified(dataHash == espeakSha256)
        val local = File(directory, ESPEAK)
        val valid = try {
            val assets = VoiceAssets(pack.installedBytes, currentCoroutineContext())
            assets.scan(data, "$ESPEAK/")
            assets.hashes().first == espeakSha256
        } catch (_: IOException) {
            false
        }
        currentCoroutineContext().ensureActive()
        if (valid) {
            Files.move(local.toPath(), discard.toPath(), ATOMIC_MOVE)
        } else {
            if (dataLeased()) throw PackFailure("Stop narration before repairing the shared voice files.")
            data.erase()
            Files.move(local.toPath(), data.toPath(), ATOMIC_MOVE)
            // A missing shared tree can make several otherwise healthy voices fail on
            // restart. Recover verified models without requiring another download.
            for ((id, status) in statuses.value) {
                if (id !in dependents || status.phase != VoicePackPhase.Failed || status.inUse) continue
                try {
                    packs.getValue(id).validate(File(root, id), verifyHashes = true, shared = data)
                } catch (_: IOException) {
                    continue
                }
                synchronized(this) {
                    if (statuses.value[id] === status) update(id, VoicePackState(VoicePackPhase.Installed))
                }
            }
        }
    }

    private fun checkRoot() {
        root.mkdirs()
        if (!root.directoryWithoutLinks()) throw IOException()
    }

    private fun requireOnline() {
        if (!online()) throw PackFailure("Connect to the internet to download a voice.")
    }

    private suspend fun download(pack: VoicePack, archive: File) = coroutineScope {
        val url = pack.url.toHttpUrlOrNull()?.takeIf { it.isPublicMediaUrl() } ?: throw IOException()
        val call = client.newCall(Request.Builder().url(url).header("Accept-Encoding", "identity").build())
        // Break a blocking connection or read immediately, while letting the writer close before cleanup.
        val download = currentCoroutineContext()
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { if (!download.isActive) call.cancel() }
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException()
                val length = response.body.contentLength()
                verified(length == -1L || length == pack.downloadBytes)
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(BUFFER_SIZE)
                val input = response.body.byteStream()
                var size = 0L
                var reported = 0L
                archive.outputStream().use { output ->
                    while (true) {
                        ensureActive()
                        requireOnline()
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        verified(size <= pack.downloadBytes)
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        if (size - reported >= 256 * 1024 || size == pack.downloadBytes) {
                            update(pack.id, VoicePackState(VoicePackPhase.Downloading, size))
                            reported = size
                        }
                    }
                }
                verified(size == pack.downloadBytes && digest.hex() == pack.sha256)
            }
        } finally {
            cancellation.cancel()
        }
    }
}

private const val RESERVE_BYTES = 8L * 1024 * 1024
private const val BUFFER_SIZE = 64 * 1024
private const val MAX_ENTRIES = 1024
private const val MARKER = ".archive.sha256"
private const val ESPEAK_SHA256 = "ac9faac0cfdb1234d78d794cda532c0293920f6828038fd257b66417b9ab3875"
private val SafeComponent = Regex("[a-zA-Z0-9_!. -]{1,128}")
private class PackFailure(message: String) : IOException(message)

private fun verified(condition: Boolean) {
    if (!condition) throw PackFailure("Voice pack verification failed. Download it again.")
}

private fun File.directoryWithoutLinks() = Files.isDirectory(toPath(), NOFOLLOW_LINKS)
private fun File.existsWithoutLinks() = Files.exists(toPath(), NOFOLLOW_LINKS)

private fun File.erase() {
    if (directoryWithoutLinks()) (listFiles() ?: throw IOException()).forEach { it.erase() }
    Files.deleteIfExists(toPath())
}

/** Accept only catalogue-pinned archives with one expected root and ordinary files/directories. */
private suspend fun VoicePack.extract(archive: File, directory: File) {
    val context = currentCoroutineContext()
    val buffer = ByteArray(BUFFER_SIZE)
    val entries = mutableSetOf<String>()
    var total = 0L
    archive.inputStream().buffered().use { input ->
        TarArchiveInputStream(BZip2CompressorInputStream(input).buffered()).use { tar ->
            while (true) {
                context.ensureActive()
                val entry = tar.nextEntry ?: break
                val name = entry.name.removeSuffix("/")
                verified(entry.isCheckSumOK && !entry.isSparse && entries.size < MAX_ENTRIES && entries.add(name))
                val folder = entry.linkFlag == TarConstants.LF_DIR && entry.size == 0L
                verified(folder || entry.linkFlag == TarConstants.LF_NORMAL || entry.linkFlag == TarConstants.LF_OLDNORM)
                if (name == id && folder) continue
                verified(name.startsWith("$id/"))
                val path = name.removePrefix("$id/")
                val parts = path.split('/')
                verified(path != MARKER && parts.size <= 8 && parts.all {
                    it != "." && it != ".." && SafeComponent.matches(it)
                })
                val target = File(directory, path)
                if (folder) {
                    if (!target.mkdirs() && !target.directoryWithoutLinks()) throw IOException()
                    continue
                }
                verified(entry.size in 1L..(installedBytes - total))
                target.parentFile?.mkdirs()
                verified(target.createNewFile())
                var length = 0L
                target.outputStream().use { output ->
                    while (true) {
                        context.ensureActive()
                        val count = tar.read(buffer)
                        if (count < 0) break
                        length += count
                        verified(length <= entry.size)
                        output.write(buffer, 0, count)
                    }
                }
                verified(length == entry.size)
                total += length
            }
        }
    }
    verified(total == installedBytes)
}

private suspend fun VoicePack.validate(directory: File, verifyHashes: Boolean, shared: File? = null): String? {
    val marker = File(directory, MARKER)
    verified(directory.directoryWithoutLinks() && Files.isRegularFile(marker.toPath(), NOFOLLOW_LINKS) &&
        marker.length() == 64L && marker.readText() == sha256)
    val assets = VoiceAssets(installedBytes, currentCoroutineContext())
    assets.scan(directory, "")
    if (usesEspeak && shared != null) {
        verified(!File(directory, ESPEAK).existsWithoutLinks())
        assets.scan(shared, "$ESPEAK/")
    }
    verified(assets.total == installedBytes && assets.files.keys.containsAll(requiredFiles))
    if (!verifyHashes) return null
    val (packHash, dataHash) = assets.hashes()
    verified(packHash == contentSha256)
    return dataHash
}

/** Preserve the archive-relative namespace when a model and its shared data live separately. */
private class VoiceAssets(private val limit: Long, private val context: CoroutineContext) {
    val files = sortedMapOf<String, File>()
    var total = 0L
        private set
    private var entries = 0

    fun scan(folder: File, prefix: String, depth: Int = 0) {
        verified(depth <= 8 && folder.directoryWithoutLinks())
        for (file in folder.listFiles() ?: throw IOException()) {
            context.ensureActive()
            if (prefix.isEmpty() && file.name == MARKER) continue
            verified(++entries <= MAX_ENTRIES && SafeComponent.matches(file.name))
            val path = prefix + file.name
            if (file.directoryWithoutLinks()) scan(file, "$path/", depth + 1) else {
                verified(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
                val size = file.length()
                verified(size in 1L..(limit - total))
                total += size
                files[path] = file
            }
        }
    }

    // SHA-256 of sorted "lowercase-file-hash  relative/path\n" records, independently pinned in the APK.
    fun hashes(): Pair<String, String> {
        val content = MessageDigest.getInstance("SHA-256")
        val data = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        for ((path, file) in files) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val record = "${digest.hex()}  $path\n".toByteArray()
            content.update(record)
            if (path.startsWith("$ESPEAK/")) data.update(record)
        }
        return content.hex() to data.hex()
    }
}

private fun MessageDigest.hex() = digest().toHexString()
