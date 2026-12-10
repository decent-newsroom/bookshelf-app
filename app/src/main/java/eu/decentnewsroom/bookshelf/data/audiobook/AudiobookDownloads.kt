package eu.decentnewsroom.bookshelf.data.audiobook

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.ProgressiveDownloader
import androidx.media3.exoplayer.scheduler.Requirements
import eu.decentnewsroom.bookshelf.data.reader.hasOlderChaptersThan
import eu.decentnewsroom.bookshelf.data.connectivity.isPublicMediaUrl
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

@OptIn(markerClass = [UnstableApi::class])
class AudiobookDownloads(context: Context, private val isOnline: () -> Boolean) {
    private val context = context.applicationContext
    private val directory = File(this.context.filesDir, "bookshelf/audiobook-downloads-v1")
    private val catalog = AudiobookDownloadCatalog(directory)
    private val database by lazy { StandaloneDatabaseProvider(this.context) }
    private val index by lazy { DefaultDownloadIndex(database, "Audiobooks") }
    private val cache by lazy { SimpleCache(directory.resolve("audio"), NoOpCacheEvictor(), database) }
    private val upstream by lazy { audiobookNetwork(isOnline) }
    private val writes by lazy {
        val sinkFactory = CacheDataSink.Factory().setCache(cache)
        CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
            .setCacheWriteDataSinkFactory { CapacityLimitedSink(cache, sinkFactory.createDataSink()) }
    }
    private val mutex = Mutex()
    private val refreshes = Channel<Unit>(Channel.CONFLATED)
    private val failures = ConcurrentHashMap<String, String>()
    private val pendingDispatches = mutableSetOf<String>()
    private val mutableState = MutableStateFlow<Map<String, AudiobookDownloadStatus>>(emptyMap())
    val state = mutableState.asStateFlow()

    @Volatile private var completedKeys = emptySet<String>()

    internal val manager by lazy {
        DownloadManager(this.context, index) { request -> ProgressiveDownloader(request.toMediaItem(), writes) }.apply {
            maxParallelDownloads = 1
            requirements = Requirements(Requirements.NETWORK)
            minRetryCount = 1
            addListener(object : DownloadManager.Listener {
                override fun onInitialized(downloadManager: DownloadManager) = refresh()

                override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) {
                    val key = download.request.id
                    if (download.state == Download.STATE_FAILED) {
                        failures[key] = if (generateSequence<Throwable>(finalException) { it.cause }.any {
                                it is AudiobookCapacityException || (it is ErrnoException && it.errno == OsConstants.ENOSPC)
                            }) {
                            "Audiobook storage is full. Remove a download and try again."
                        } else "An audio chapter could not be downloaded."
                    } else failures.remove(key)
                    refresh()
                }

                override fun onDownloadRemoved(manager: DownloadManager, download: Download) {
                    failures.remove(download.request.id)
                    refresh()
                }

                override fun onRequirementsStateChanged(manager: DownloadManager, requirements: Requirements, notMetRequirements: Int) = refresh()
            })
        }
    }

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (event in refreshes) {
                try {
                    mutex.withLock { reconcile() }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    // Keep the last known state; actions and Settings report their own storage failures.
                }
            }
        }
        refresh()
    }

    @UnstableApi
    fun playbackDataSource(): DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(upstream)
        .setCacheWriteDataSinkFactory(null)

    fun isDownloaded(chapter: BookChapter): Boolean = audioCacheKey(chapter) in completedKeys

    suspend fun snapshot(coordinate: String): BookDetail? = onDisk {
        val edition = catalog.load()[coordinate]?.current ?: return@onDisk null
        val detail = catalog.get(edition, coordinate) ?: return@onDisk null
        val localKeys = detail.chapters.mapNotNull(::audioCacheKey).toSet().intersect(availableKeys(readIndex()))
        if (localKeys.isEmpty()) return@onDisk null
        completedKeys = completedKeys + localKeys
        detail
    }

    suspend fun enqueue(detail: BookDetail): Unit = onDisk {
        require(detail.summary.isAudiobook && detail.chapters.any { it.downloadUrl() != null }) {
            "This audiobook has no downloadable chapters."
        }
        val albums = catalog.load()
        val coordinate = detail.summary.coordinate
        val previous = albums[coordinate]
        val previousDetail = previous?.let { catalog.get(it.current, coordinate) }
        val stagedDetail = previous?.pending?.let { catalog.get(it, coordinate) }
        val revision = audioPlaylistRevision(detail)
        val matchesExisting = previousDetail != null && audioPlaylistRevision(previousDetail) == revision
        require(listOfNotNull(previousDetail, stagedDetail).none { baseline ->
            BOOK_REVISION.compare(detail.summary, baseline.summary) < 0 || detail.hasOlderChaptersThan(baseline)
        }) { "Only older audiobook recordings are available. Your download has been kept." }
        if (previousDetail != null && !matchesExisting) {
            require(detail.summary.sectionStreamKnown && !detail.truncated && detail.missingChapterCount == 0) {
                "Could not load the full updated playlist. Your earlier download is still available."
            }
            val storedKeys = availableKeys(readIndex())
            val downloadedChapters = previousDetail.chapters.filter { audioCacheKey(it) in storedKeys }
                .mapTo(HashSet()) { it.reference.coordinate }
            require(detail.chapters.none { it.reference.coordinate in downloadedChapters && it.downloadUrl() == null }) {
                "An updated chapter cannot be downloaded. Your earlier download is still available."
            }
        }
        val edition = catalog.put(detail)
        val album = if (previous == null || matchesExisting || previousDetail == null) {
            AudiobookAlbum(edition)
        } else {
            AudiobookAlbum(previous.current.copy(paused = true), edition)
        }
        catalog.save(albums + (coordinate to album))
        reconcile(start = true, retryCoordinate = coordinate)
        Unit
    }

    suspend fun retry(coordinate: String): Unit = onDisk {
        val albums = catalog.load()
        val album = albums[coordinate] ?: return@onDisk
        val updated = if (album.pending == null) album.copy(current = album.current.copy(paused = false))
        else album.copy(pending = album.pending.copy(paused = false))
        catalog.save(albums + (coordinate to updated))
        reconcile(start = true, retryCoordinate = coordinate)
        Unit
    }

    suspend fun cancel(coordinate: String): Unit = onDisk {
        val albums = catalog.load()
        val album = albums[coordinate] ?: return@onDisk
        catalog.save(albums + (coordinate to album.copy(
            current = album.current.copy(paused = true),
            pending = album.pending?.copy(paused = true),
        )))
        reconcile()
        Unit
    }

    suspend fun remove(coordinate: String) {
        val removed = onDisk {
            catalog.save(catalog.load() - coordinate)
            reconcile()
        }
        awaitRemoval(removed)
    }

    suspend fun clear() {
        val removed = onDisk {
            catalog.save(emptyMap())
            reconcile(clearAll = true)
        }
        awaitRemoval(removed, clearAll = true)
    }

    suspend fun stats(): AudiobookDownloadStats = onDisk {
        AudiobookDownloadStats(catalog.load().size, cache.cacheSpace)
    }

    /** Called with an app window visible, so Android permits a foreground service start. */
    suspend fun resumePending() {
        onDisk { reconcile(start = true) }
    }

    internal fun pauseUntilForeground() {
        manager.pauseDownloads()
        refresh()
    }

    internal fun refresh() {
        refreshes.trySend(Unit)
    }

    private suspend fun <T> onDisk(action: suspend () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { action() } }

    /** Synchronizes Media3 with the persisted catalog, making crashes and duplicate commands recoverable. */
    private suspend fun reconcile(start: Boolean = false, retryCoordinate: String? = null, clearAll: Boolean = false): Set<String> {
        val downloads = readIndex()
        pendingDispatches.removeAll(downloads.keys)
        val completed = availableKeys(downloads)
        val saved = catalog.load()
        val albums = saved.mapValues { (coordinate, album) ->
            val pending = album.pending ?: return@mapValues album
            val keys = catalog.get(pending, coordinate)?.let { trackKeys(it) }.orEmpty()
            album.adoptCompletedUpdate(keys, completed)
        }
        if (albums != saved) catalog.save(albums)

        val retainedKeys = mutableSetOf<String>()
        val requested = linkedMapOf<String, BookChapter>()
        val replay = mutableSetOf<String>()
        val views = albums.mapNotNull { (coordinate, album) ->
            val current = catalog.get(album.current, coordinate)
            val focusEdition = album.pending ?: album.current
            val focus = catalog.get(focusEdition, coordinate) ?: current ?: return@mapNotNull null
            val keys = trackKeys(focus)
            val tracked = keys + current?.let { trackKeys(it) }.orEmpty()
            retainedKeys.addAll(tracked)
            if (!focusEdition.paused) {
                for (chapter in focus.chapters) {
                    if (chapter.downloadUrl() != null) audioCacheKey(chapter)?.let { requested[it] = chapter }
                }
                if (coordinate == retryCoordinate) replay.addAll(keys)
            }
            val count = focus.chapters.count { audioCacheKey(it) in completed }
            val previousAvailable = current?.chapters?.any { audioCacheKey(it) in completed } == true
            coordinate to AudiobookDownloadStatus(
                book = focus.summary,
                completedTrackCount = count,
                totalTrackCount = maxOf(focus.chapters.size, focus.summary.chapterCount),
                phase = downloadPhase(focus, focusEdition, keys, completed, downloads, start),
                sizeBytes = tracked.sumOf(::cachedBytes),
                previousCopyAvailable = album.pending != null && previousAvailable,
                canOpenOffline = previousAvailable,
                failureMessage = keys.firstNotNullOfOrNull(failures::get),
                playlistRevision = audioPlaylistRevision(focus),
                playbackPlaylist = if (previousAvailable) current ?: focus else focus,
            )
        }.toMap()
        completedKeys = completed.intersect(retainedKeys)
        mutableState.value = views
        catalog.prune(albums)

        val drops = downloads.values.filter { download ->
            val key = download.request.id
            key !in retainedKeys || (key !in requested && key !in completed)
        }.map { it.request.id }.toSet() + (pendingDispatches - requested.keys)
        val remove = drops.filter { downloads[it]?.state != Download.STATE_REMOVING }
        val additions = if (start) requested.filter { (key, _) ->
            val download = downloads[key]
            if (download == null) key !in pendingDispatches || key in replay
            else key in replay && key !in completed && download.state in RETRYABLE_STATES
        } else emptyMap()
        val shouldStart = start && (additions.isNotEmpty() || requested.keys.any { key ->
            downloads[key]?.state in ACTIVE_STATES
        })
        for (key in additions.keys) {
            // A completed index row can outlive a file removed by the filesystem.
            if (downloads[key]?.state == Download.STATE_COMPLETED) cache.removeResource(key)
        }
        if (clearAll || remove.isNotEmpty() || shouldStart) withContext(Dispatchers.Main.immediate) {
            if (clearAll) manager.removeAllDownloads() else remove.forEach(manager::removeDownload)
            pendingDispatches.removeAll(drops)
            if (shouldStart) {
                DownloadService.startForeground(context, AudiobookDownloadService::class.java)
                for ((key, chapter) in additions) {
                    manager.addDownload(
                        DownloadRequest.Builder(key, Uri.parse(checkNotNull(chapter.downloadUrl())))
                            .setMimeType(chapter.audio?.mimeType)
                            .setCustomCacheKey(key)
                            .build(),
                    )
                    pendingDispatches.add(key)
                }
                manager.resumeDownloads()
            }
        }
        // A crash mid-removal can leave cache spans behind without an index row.
        cache.keys.filter { it !in retainedKeys && it !in downloads }.forEach(cache::removeResource)
        return drops
    }

    private fun downloadPhase(
        detail: BookDetail,
        edition: AudiobookEdition,
        keys: Set<String>,
        completed: Set<String>,
        downloads: Map<String, Download>,
        starting: Boolean,
    ): AudiobookDownloadPhase {
        val remaining = keys - completed
        if (remaining.isEmpty()) return if (detail.summary.sectionStreamKnown && !detail.truncated &&
            detail.chapters.all { audioCacheKey(it) in completed }
        ) AudiobookDownloadPhase.COMPLETE else AudiobookDownloadPhase.PARTIAL
        if (edition.paused) return AudiobookDownloadPhase.PARTIAL
        if (!isOnline()) return AudiobookDownloadPhase.WAITING_FOR_NETWORK
        if (remaining.any { downloads[it]?.state == Download.STATE_DOWNLOADING }) return AudiobookDownloadPhase.DOWNLOADING
        if (starting || remaining.any { downloads[it]?.state in ACTIVE_STATES || downloads[it] == null }) {
            return AudiobookDownloadPhase.QUEUED
        }
        return AudiobookDownloadPhase.FAILED
    }

    private fun readIndex(): Map<String, Download> = index.getDownloads().use { cursor ->
        buildMap { while (cursor.moveToNext()) cursor.download.let { put(it.request.id, it) } }
    }

    private fun availableKeys(downloads: Map<String, Download>): Set<String> = downloads.values.asSequence()
        .filter { it.state == Download.STATE_COMPLETED }
        .map { it.request.id }
        .filter { key ->
            val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            length > 0 && cache.isCached(key, 0, length) && cache.getCachedSpans(key).all { it.file?.isFile == true }
        }.toSet()

    private fun cachedBytes(key: String): Long = cache.getCachedSpans(key).sumOf { it.length }

    private suspend fun awaitRemoval(removed: Set<String>, clearAll: Boolean = false) {
        if (removed.isEmpty() && !clearAll) return
        val finished = withTimeoutOrNull(15_000L) {
            while (onDisk {
                val downloads = readIndex()
                removed.any(downloads::containsKey) || (clearAll && withContext(Dispatchers.Main.immediate) { !manager.isIdle })
            }) delay(100)
            true
        }
        check(finished == true) { "Audiobook removal is still in progress." }
    }
}

private fun trackKeys(detail: BookDetail): Set<String> = detail.chapters.mapNotNull { chapter ->
    audioCacheKey(chapter)?.takeIf { chapter.downloadUrl() != null }
}.toSet()

@OptIn(markerClass = [UnstableApi::class])
private fun BookChapter.downloadUrl(): String? {
    val track = audio ?: return null
    return track.url.takeIf { url ->
        id != null && url.toHttpUrlOrNull()?.isPublicMediaUrl() == true &&
            Util.inferContentTypeForUriAndMimeType(Uri.parse(url), track.mimeType) == C.CONTENT_TYPE_OTHER
    }
}

@UnstableApi
private class CapacityLimitedSink(private val cache: SimpleCache, private val delegate: DataSink) : DataSink {
    private var remainingBytes = 0L

    override fun open(dataSpec: DataSpec) {
        // The manager has one writer. Count from open so uncommitted bytes also consume this limit.
        remainingBytes = AUDIO_CAPACITY - cache.cacheSpace
        if (remainingBytes <= 0) throw AudiobookCapacityException()
        delegate.open(dataSpec)
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        if (length > remainingBytes) throw AudiobookCapacityException()
        delegate.write(buffer, offset, length)
        remainingBytes -= length
    }

    override fun close() = delegate.close()
}

private class AudiobookCapacityException : IOException("Audiobook storage is full.")
private const val AUDIO_CAPACITY = 2L * 1024 * 1024 * 1024
private val BOOK_REVISION = compareBy<BookSummary> { it.createdAt }.thenBy { it.id }
@OptIn(markerClass = [UnstableApi::class])
private val ACTIVE_STATES = setOf(Download.STATE_QUEUED, Download.STATE_DOWNLOADING, Download.STATE_RESTARTING)
@OptIn(markerClass = [UnstableApi::class])
private val RETRYABLE_STATES = setOf(Download.STATE_FAILED, Download.STATE_STOPPED, Download.STATE_COMPLETED, Download.STATE_REMOVING)
