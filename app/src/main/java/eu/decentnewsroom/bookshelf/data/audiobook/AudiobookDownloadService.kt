package eu.decentnewsroom.bookshelf.data.audiobook

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import eu.decentnewsroom.bookshelf.AppGraph
import eu.decentnewsroom.bookshelf.MainActivity
import eu.decentnewsroom.bookshelf.R

@UnstableApi
class AudiobookDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.audiobook_download_channel,
    0,
) {
    override fun getDownloadManager(): DownloadManager {
        AppGraph.initialize(applicationContext)
        return AppGraph.audiobookDownloads.manager
    }

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification {
        AppGraph.audiobookDownloads.refresh()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return DownloadNotificationHelper(this, CHANNEL_ID).buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            PendingIntent.getActivity(this, NOTIFICATION_ID, intent, PendingIntent.FLAG_IMMUTABLE),
            getString(R.string.audiobook_download_channel),
            downloads,
            notMetRequirements,
        )
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppGraph.audiobookDownloads.pauseUntilForeground()
        super.onTimeout(startId, fgsType)
    }
}

private const val NOTIFICATION_ID = 202
private const val CHANNEL_ID = "audiobook_downloads"
