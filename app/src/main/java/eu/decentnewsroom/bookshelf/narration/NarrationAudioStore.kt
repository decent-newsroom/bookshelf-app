package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID

/** App-private, disposable audio. Call file operations on an IO dispatcher. */
internal class NarrationAudioStore(cacheDir: File, private val maxBytes: Long = 64L * 1024 * 1024) {
    private val root = File(cacheDir, "narration")
    private val sessions = mutableSetOf<File>()
    private val published = mutableSetOf<File>()

    @Synchronized
    fun cleanAbandonedSessions() {
        if (!root.isDirectoryWithoutLinks()) return
        root.listFiles()?.forEach { directory ->
            if (directory.name.startsWith("session-") && directory !in sessions) deleteSession(directory)
        }
    }

    @Synchronized
    fun newSession(): Session {
        root.mkdirs()
        val directory = File(root, "session-${UUID.randomUUID()}")
        if (!root.isDirectoryWithoutLinks() || !directory.mkdir()) throw NarrationException(NarrationError.Storage)
        sessions.add(directory)
        return Session(directory)
    }

    /** A local URI is insufficient. Media3 may open only an exact file we just published. */
    @Synchronized
    fun isNarrationFile(file: File): Boolean =
        file in published && root.isDirectoryWithoutLinks() && file.parentFile?.isDirectoryWithoutLinks() == true &&
            Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)

    inner class Session internal constructor(private val directory: File) {
        suspend fun synthesize(index: Int, generate: suspend (File) -> SynthesizedAudio): File {
            // Seeking back can regenerate an index while its old file is still in the player.
            val name = "segment-${index.toString().padStart(4, '0')}-${UUID.randomUUID()}"
            val staging = File(directory, "$name.part")
            try {
                synchronized(this@NarrationAudioStore) {
                    requireOpen()
                    if (!staging.createNewFile()) throw NarrationException(NarrationError.Storage)
                }
                val audio = coroutineScope {
                    // A system engine writes asynchronously. Interrupt excessive output even before onDone.
                    val guard = launch {
                        while (true) {
                            delay(500L)
                            if (staging.length() > maxBytes) throw NarrationException(NarrationError.Storage)
                        }
                    }
                    try {
                        generate(staging)
                    } finally {
                        guard.cancel()
                    }
                }
                currentCoroutineContext().ensureActive()
                return synchronized(this@NarrationAudioStore) {
                    requireOpen()
                    if (audio.file != staging || !Files.isRegularFile(staging.toPath(), NOFOLLOW_LINKS) ||
                        staging.length() !in 1L..(maxBytes - published.sumOf(File::length))
                    ) throw NarrationException(NarrationError.Storage)

                    val target = File(directory, "$name.wav")
                    Files.move(staging.toPath(), target.toPath(), ATOMIC_MOVE)
                    published.add(target)
                    target
                }
            } catch (_: IOException) {
                throw NarrationException(NarrationError.Storage)
            } finally {
                staging.delete()
            }
        }

        /** The playback owner calls this after retiring the item from the player. */
        fun remove(file: File) {
            synchronized(this@NarrationAudioStore) {
                if (file.parentFile == directory && published.remove(file)) file.delete()
            }
        }

        fun close() {
            synchronized(this@NarrationAudioStore) {
                if (!sessions.remove(directory)) return
                published.removeAll { it.parentFile == directory }
                deleteSession(directory)
            }
        }

        private fun requireOpen() {
            if (directory !in sessions || !root.isDirectoryWithoutLinks() || !directory.isDirectoryWithoutLinks()) {
                throw NarrationException(NarrationError.Storage)
            }
        }
    }

    private fun deleteSession(directory: File) {
        if (!root.isDirectoryWithoutLinks()) return
        // Sessions are flat. Never recurse into an unexpected directory or follow links.
        if (directory.isDirectoryWithoutLinks()) directory.listFiles()?.forEach { it.delete() }
        directory.delete()
    }

    private fun File.isDirectoryWithoutLinks(): Boolean = Files.isDirectory(toPath(), NOFOLLOW_LINKS)
}
