package eu.decentnewsroom.bookshelf.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import eu.decentnewsroom.bookshelf.narration.NarrationAudioStore
import eu.decentnewsroom.bookshelf.narration.NarrationOutput
import eu.decentnewsroom.bookshelf.narration.NarrationPassage
import java.io.IOException

/** Only in-process narration can supply these sources. The player's default factory stays HTTPS-only. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class Media3NarrationOutput(
    private val player: ExoPlayer,
    private val store: NarrationAudioStore,
) : NarrationOutput {
    override fun begin(first: NarrationPassage, playWhenReady: Boolean) {
        player.setPauseAtEndOfMediaItems(false)
        player.setMediaSource(source(first))
        player.playWhenReady = playWhenReady
        player.prepare()
    }

    override fun append(next: NarrationPassage) = player.addMediaSource(source(next))

    override fun discardFirst() = player.removeMediaItem(0)

    override fun discardLast() = player.removeMediaItem(player.mediaItemCount - 1)

    override fun advance() = player.seekToNextMediaItem()

    override fun clear() {
        player.pause()
        player.stop()
        player.clearMediaItems()
    }

    private fun source(passage: NarrationPassage): ProgressiveMediaSource {
        val uri = Uri.parse("narration://passage/${passage.mediaId}.wav")
        val item = MediaItem.Builder()
            .setMediaId(passage.mediaId)
            .setUri(uri)
            .setMimeType("audio/wav")
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(passage.title)
                .setArtist(passage.book)
                .build())
            .build()
        val factory = DataSource.Factory { PassageSource(passage, uri, store) }
        return ProgressiveMediaSource.Factory(factory).createMediaSource(item)
    }

    private class PassageSource(
        private val passage: NarrationPassage,
        private val expected: Uri,
        private val store: NarrationAudioStore,
        private val source: FileDataSource = FileDataSource(),
    ) : DataSource by source {
        private var acquired = false

        override fun open(dataSpec: DataSpec): Long {
            if (dataSpec.uri != expected) throw IOException("Unexpected passage")
            // No path from a MediaItem, book or controller can select the file to open.
            val file = passage.acquire()
            acquired = true
            if (!store.isNarrationFile(file)) throw IOException("Passage unavailable")
            return source.open(dataSpec.withUri(Uri.fromFile(file)))
        }

        override fun getUri(): Uri? = if (acquired) expected else null

        override fun close() {
            try {
                source.close()
            } finally {
                if (acquired) {
                    acquired = false
                    passage.release()
                }
            }
        }
    }
}
