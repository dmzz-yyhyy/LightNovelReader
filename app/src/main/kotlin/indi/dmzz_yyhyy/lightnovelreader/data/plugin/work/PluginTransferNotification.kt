package indi.dmzz_yyhyy.lightnovelreader.data.plugin.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import indi.dmzz_yyhyy.lightnovelreader.R

class PluginTransferNotification(private val context: Context, private val title: String) {
    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL, context.getString(R.string.plugin_transfer_notification_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    fun build(bytesTransferred: Long = 0, totalBytes: Long? = null): Notification {
        val fraction = if (totalBytes == null || totalBytes == 0L) null else bytesTransferred.toDouble() / totalBytes
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.downloading_24px)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.plugin_transfer_notification_progress))
            .setProgress(100, fraction?.times(100)?.toInt() ?: 0, fraction == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private companion object {
        const val CHANNEL = "plugin_transfers"
    }
}
