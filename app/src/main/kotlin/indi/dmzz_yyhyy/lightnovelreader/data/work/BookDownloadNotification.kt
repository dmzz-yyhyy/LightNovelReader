package indi.dmzz_yyhyy.lightnovelreader.data.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import indi.dmzz_yyhyy.lightnovelreader.R
import kotlin.math.roundToInt

class BookDownloadNotification(
    private val context: Context,
    private val request: BookDownloadRequest
) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val isExport = request is BookDownloadRequest.Export
    private val channelId = if (isExport) "BookEpubExport" else "BookCache"

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = if (isExport) R.string.epub_export_notification_channel_name
                else R.string.cache_book_notification_channel_name
            val importance = if (isExport) NotificationManager.IMPORTANCE_HIGH
                else NotificationManager.IMPORTANCE_LOW
            manager.createNotificationChannel(NotificationChannel(channelId, context.getString(name), importance))
        }
    }

    fun progress(fraction: Float? = null, detail: String? = null): Notification =
        builder()
            .setContentText(detail ?: context.getString(
                if (isExport) R.string.epub_export_notification_preparing else R.string.cache_book_running
            ))
            .setProgress(100, fraction?.times(100)?.roundToInt() ?: 0, fraction == null)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()

    fun showWorkProgress(fraction: Float? = null, detail: String? = null) =
        manager.notify(request.uniqueName, WORK_NOTIFICATION_ID, progress(fraction, detail))

    fun finish(succeeded: Boolean) {
        val message = when (request) {
            is BookDownloadRequest.Export -> if (succeeded) R.string.epub_export_notification_success
                else R.string.epub_export_notification_failed
            is BookDownloadRequest.Cache -> if (succeeded) R.string.cache_book_finished
                else R.string.cache_book_error
        }
        manager.notify(
            request.uniqueName, WORK_NOTIFICATION_ID,
            builder().setContentText(context.getString(message)).setAutoCancel(true).build()
        )
    }

    fun removeWorkProgress() = manager.cancel(request.uniqueName, WORK_NOTIFICATION_ID)

    private fun builder(): NotificationCompat.Builder {
        val title = if (request is BookDownloadRequest.Export) {
            context.getString(R.string.export_book_started, request.title)
        } else context.getString(R.string.cache_book_notification_channel_name)
        return NotificationCompat.Builder(context, channelId)
            .setContentTitle(title)
            .setSmallIcon(if (isExport) R.drawable.file_export_24px else R.drawable.downloading_24px)
            .setPriority(NotificationCompat.PRIORITY_LOW)
    }

    private companion object {
        const val WORK_NOTIFICATION_ID = 1
    }
}
