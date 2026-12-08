package indi.dmzz_yyhyy.lightnovelreader.data.plugin.work

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.Keep
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.fold
import com.github.michaelbull.result.getOrElse
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import io.nightfish.lightnovelreader.api.plugin.PluginTransferProgress
import io.nightfish.lightnovelreader.api.plugin.PluginWorkState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json

@Keep
@HiltWorker
class PluginWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted parameters: WorkerParameters,
    private val runtime: PluginWorkRuntime
) : CoroutineWorker(appContext, parameters) {
    override suspend fun doWork(): Result {
        val encoded = inputData.getString(PluginWorkRequest.INPUT) ?: return Result.failure()
        val request = runSuspendCatching { Json.decodeFromString<PluginWorkRequest>(encoded) }.getOrElse { error ->
            Log.e(TAG, "Could not read plugin work request", error)
            return Result.failure()
        }
        var finished = false
        try {
            return runSuspendCatching {
                val progress = if (request.backend == PluginWorkBackendType.FOREGROUND_WORK) {
                    val title = request.title ?: return@runSuspendCatching Err(IllegalArgumentException("Missing download title"))
                    val notification = PluginTransferNotification(applicationContext, title)
                    val notificationId = runtime.nextNotificationId()
                    setForeground(foregroundInfo(notificationId, notification.build()))
                    PluginTransferProgress { bytes, total ->
                        runSuspendCatching { setForeground(foregroundInfo(notificationId, notification.build(bytes, total))) }
                    }
                } else {
                    PluginTransferProgress { _, _ -> Err(IllegalStateException("This task has no download notification")) }
                }
                runtime.run(request, progress)
            }.flatten().fold(
                success = {
                    runtime.publish(request, PluginWorkState.Succeeded)
                    Result.success()
                },
                failure = { error ->
                    Log.e(TAG, "Plugin work ${request.name} failed for ${request.owner}", error)
                    runtime.publish(request, PluginWorkState.Failed(error))
                    Result.failure()
                }
            ).also { finished = true }
        } finally {
            if (!finished) runtime.workerStopped(request, platformMayReschedule = !currentCoroutineContext().isActive)
        }
    }

    private fun foregroundInfo(id: Int, notification: Notification): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(id, notification)

    private companion object {
        const val TAG = "PluginWorker"
    }
}
