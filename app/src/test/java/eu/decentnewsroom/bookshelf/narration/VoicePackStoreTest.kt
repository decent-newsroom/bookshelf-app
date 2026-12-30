package eu.decentnewsroom.bookshelf.narration

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VoicePackStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun publishedPackSurvivesRestartAndRequiresLastLeaseBeforeRemoval() = runBlocking {
        val root = temporary.newFolder()
        val store = createStore(root)
        store.await(VoicePackPhase.Available)
        store.install(ID)
        store.await(VoicePackPhase.Installed)
        assertEquals(listOf(ID), root.list()?.toList())

        val reopened = createStore(root, online = { false })
        reopened.await(VoicePackPhase.Installed)
        val pack = reopened.acquire(ID)
        assertEquals("weights", File(pack, MODEL).readText())
        assertEquals(pack, reopened.acquire(ID))
        reopened.release(ID)
        reopened.remove(ID)
        assertTrue(reopened.state.value.getValue(ID).inUse)
        assertTrue(pack.exists())
        reopened.release(ID)
        reopened.remove(ID)
        reopened.await(VoicePackPhase.Available)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun corruptWeightsNeverReachNativeCodeAndCanBeReplaced() = runBlocking {
        val root = temporary.newFolder()
        val store = createStore(root)
        store.await(VoicePackPhase.Available)
        store.install(ID)
        store.await(VoicePackPhase.Installed)
        val model = File(root, "$ID/$MODEL")
        model.writeText("damaged") // Same length, so checking sizes alone would pass.
        assertTrue(runCatching { store.acquire(ID) }.exceptionOrNull() is IOException)
        assertFalse(store.await(VoicePackPhase.Failed).inUse)
        store.install(ID)
        store.await(VoicePackPhase.Installed)
        assertEquals("weights", model.readText())
    }

    @Test
    fun startupRemovesAbandonedStagingAndRejectsAnUnmarkedDirectory() = runBlocking {
        val root = temporary.newFolder()
        val abandoned = File(root, ".$ID.partial").apply { mkdir() }
        val retired = File(root, ".retired.partial").apply { mkdir() }
        val installed = File(root, "retired").apply { mkdir() }
        File(abandoned, "download").writeText("interrupted")
        File(root, "$ID/$MODEL").also { it.parentFile?.mkdirs() }.writeText("weights")
        val store = createStore(root, online = { false })
        store.await(VoicePackPhase.Failed)
        assertFalse(abandoned.exists())
        assertFalse(retired.exists())
        assertTrue(installed.exists())
        assertTrue(runCatching { store.acquire(ID) }.exceptionOrNull() is IOException)
    }

    @Test
    fun offlineAndInsufficientSpaceFailBeforeAnyNetworkCall() = runBlocking {
        val bytes = archive()
        val root = temporary.newFolder()
        var online = false
        var opened = false
        val store = VoicePackStore(root, this, { online }, listOf(pack(bytes).copy(installedBytes = Long.MAX_VALUE))) {
            opened = true
            OkHttpClient()
        }
        store.await(VoicePackPhase.Available)
        store.install("unlisted")
        store.install(ID)
        assertTrue(store.await(VoicePackPhase.Failed).error.orEmpty().contains("internet"))
        online = true
        store.install(ID)
        assertTrue(store.await(VoicePackPhase.Failed).error.orEmpty().contains("storage"))
        assertFalse(opened)
    }

    @Test
    fun rejectsInvalidArchiveIdentityPathsLinksSizeAndAssetsWithoutPublication() = runBlocking {
        val bytes = archive()
        val valid = pack(bytes)
        val malformed = listOf(
            archive("$ID/../outside"),
            archive("different/$MODEL"),
            archive("$ID/link", TarConstants.LF_SYMLINK),
            archive("$ID/link", TarConstants.LF_LINK),
        ).map { it to pack(it) }
        val invalidCatalogue = listOf(
            valid.copy(downloadBytes = bytes.size - 1L),
            valid.copy(sha256 = "0".repeat(64)),
            valid.copy(installedBytes = 1),
            valid.copy(contentSha256 = "0".repeat(64)),
            valid.copy(requiredFiles = setOf("missing")),
        ).map { bytes to it }
        for ((content, fixture) in malformed + invalidCatalogue) {
            val root = temporary.newFolder()
            val store = createStore(root, content, fixture)
            store.await(VoicePackPhase.Available)
            store.install(ID)
            store.await(VoicePackPhase.Failed)
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun cancellationClosesInFlightRequestAndCleansStaging() = runBlocking {
        val root = temporary.newFolder()
        val requested = CompletableDeferred<Unit>()
        val resume = CountDownLatch(1)
        val store = VoicePackStore(root, this, { true }, listOf(pack(archive()))) {
            OkHttpClient.Builder().addInterceptor {
                requested.complete(Unit)
                resume.await(5, TimeUnit.SECONDS)
                throw IOException()
            }.build()
        }
        store.await(VoicePackPhase.Available)
        store.install(ID)
        withTimeout(5_000) { requested.await() }
        store.cancel(ID)
        resume.countDown()
        store.await(VoicePackPhase.Available)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun concurrentInstallsShareDataAcrossRestartAndRemoveItWithTheLastPack() = runBlocking {
        val root = temporary.newFolder()
        val store = sharedStore(root)
        store.await(VoicePackPhase.Available)
        store.await(VoicePackPhase.Available, OTHER)
        store.install(ID)
        store.install(OTHER)
        store.await(VoicePackPhase.Installed)
        store.await(VoicePackPhase.Installed, OTHER)
        assertTrue(File(root, PHONDATA).isFile)
        assertFalse(File(root, "$ID/$PHONDATA").exists())
        assertFalse(File(root, "$OTHER/$PHONDATA").exists())

        val reopened = sharedStore(root)
        reopened.await(VoicePackPhase.Installed)
        reopened.await(VoicePackPhase.Installed, OTHER)
        val active = reopened.acquire(OTHER)
        reopened.remove(ID)
        reopened.await(VoicePackPhase.Available)
        assertEquals("phonemes", File(active.parentFile, PHONDATA).readText())
        reopened.release(OTHER)
        reopened.remove(OTHER)
        reopened.await(VoicePackPhase.Available, OTHER)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun migratesAnExistingSelfContainedModelOffline() = runBlocking {
        val root = temporary.newFolder()
        val initial = sharedStore(root)
        val model = File(root, ID)
        initial.await(VoicePackPhase.Available)
        initial.install(ID)
        initial.await(VoicePackPhase.Installed)
        val data = File(root, "espeak-ng-data")
        assertTrue(data.renameTo(File(model, data.name)))

        val reopened = sharedStore(root)
        reopened.await(VoicePackPhase.Installed)
        assertEquals(model, reopened.acquire(ID))
        assertTrue(File(root, PHONDATA).isFile)
        assertFalse(File(model, PHONDATA).exists())
        reopened.release(ID)
    }

    @Test
    fun neverRepairsDamagedSharedDataDuringAnActiveLease() = runBlocking {
        val root = temporary.newFolder()
        val store = sharedStore(root)
        store.await(VoicePackPhase.Available)
        store.install(ID)
        store.await(VoicePackPhase.Installed)
        store.acquire(ID)
        File(root, PHONDATA).writeText("tampered")
        store.await(VoicePackPhase.Available, OTHER)
        store.install(OTHER)
        store.await(VoicePackPhase.Failed, OTHER)
        assertEquals("tampered", File(root, PHONDATA).readText())
        store.release(ID)
        assertTrue(runCatching { store.acquire(ID) }.exceptionOrNull() is IOException)
        store.install(OTHER)
        store.await(VoicePackPhase.Installed, OTHER)
        assertEquals("phonemes", File(root, PHONDATA).readText())
        store.await(VoicePackPhase.Installed, ID)
        assertTrue(store.acquire(ID).isDirectory)
        store.release(ID)
    }

    private fun CoroutineScope.sharedStore(root: File): VoicePackStore {
        val phonemes = "phonemes".toByteArray()
        val dataRecord = "${hash(phonemes)}  $PHONDATA\n"
        val modelRecord = "${hash("weights".toByteArray())}  $MODEL\n"
        val archives = listOf(ID, OTHER).associateWith { id ->
            val bytes = ByteArrayOutputStream()
            TarArchiveOutputStream(BZip2CompressorOutputStream(bytes, 1)).use { tar ->
                for ((name, value) in mapOf(PHONDATA to phonemes, MODEL to "weights".toByteArray())) {
                    tar.putArchiveEntry(TarArchiveEntry("$id/$name").apply { size = value.size.toLong() })
                    tar.write(value)
                    tar.closeArchiveEntry()
                }
            }
            bytes.toByteArray()
        }
        val catalogue = archives.map { (id, bytes) ->
            pack(bytes).copy(
                id = id,
                installedBytes = 7L + phonemes.size,
                contentSha256 = hash((dataRecord + modelRecord).toByteArray()),
                requiredFiles = setOf(MODEL, PHONDATA),
            )
        }
        return VoicePackStore(root, this, { true }, catalogue, hash(dataRecord.toByteArray())) {
            OkHttpClient.Builder().addInterceptor { chain ->
                val id = chain.request().url.pathSegments.last().removeSuffix(".tar.bz2")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(archives.getValue(id).toResponseBody()).build()
            }.build()
        }
    }

    private fun CoroutineScope.createStore(
        root: File,
        bytes: ByteArray = archive(),
        fixture: VoicePack = pack(bytes),
        online: () -> Boolean = { true },
    ) = VoicePackStore(root, this, online, listOf(fixture)) {
        OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(bytes.toResponseBody()).build()
        }.build()
    }

    private suspend fun VoicePackStore.await(phase: VoicePackPhase, id: String = ID) = withTimeout(5_000L) {
        state.first { it.getValue(id).phase == phase }.getValue(id)
    }

    private fun pack(bytes: ByteArray) = VoicePack(
        id = ID, name = "Fixture", languages = "English", license = "", licenseUrl = "", voices = emptyList(),
        downloadBytes = bytes.size.toLong(), installedBytes = 7L, sha256 = hash(bytes),
        contentSha256 = hash("${hash("weights".toByteArray())}  $MODEL\n".toByteArray()),
        requiredFiles = setOf(MODEL),
    )

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun archive(name: String = "$ID/$MODEL", type: Byte = TarConstants.LF_NORMAL): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(bytes, 1)).use { tar ->
            tar.putArchiveEntry(TarArchiveEntry("$ID/"))
            tar.closeArchiveEntry()
            val entry = TarArchiveEntry(name, type)
            if (type == TarConstants.LF_NORMAL) entry.size = 7 else entry.linkName = "../other"
            tar.putArchiveEntry(entry)
            if (type == TarConstants.LF_NORMAL) tar.write("weights".toByteArray())
            tar.closeArchiveEntry()
        }
        return bytes.toByteArray()
    }

    private companion object {
        const val ID = "fixture"
        const val OTHER = "fixture-two"
        const val PHONDATA = "espeak-ng-data/phondata"
        const val MODEL = "voices/model.bin"
    }
}
