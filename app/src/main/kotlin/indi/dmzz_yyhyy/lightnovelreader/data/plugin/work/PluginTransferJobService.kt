package indi.dmzz_yyhyy.lightnovelreader.data.plugin.work

import android.annotation.SuppressLint
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.fold
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.runCatching
import dagger.hilt.android.AndroidEntryPoint
import io.nightfish.lightnovelreader.api.plugin.PluginWorkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject

@SuppressLint("SpecifyJobSchedulerIdRange")
@AndroidEntryPoint
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class PluginTransferJobService : JobService() {
    @Inject lateinit var runtime: PluginWorkRuntime

    private class Active(val task: Job) {
        var stopped = false
        var stopState: PluginWorkState = PluginWorkState.Cancelled
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val active = mutableMapOf<Int, Active>()

    override fun onStartJob(params: JobParameters): Boolean {
        val encoded = params.extras.getString(PluginWorkRequest.INPUT) ?: return false
        val request = runCatching { Json.decodeFromString<PluginWorkRequest>(encoded) }.getOrElse { error ->
            Log.e(TAG, "Could not read plugin download request", error)
            return false
        }
        val title = request.title ?: run {
            runtime.publish(request, PluginWorkState.Failed(IllegalArgumentException("Missing download title")))
            return false
        }
        val notificationId = runtime.nextNotificationId()
        val notification = runCatching {
            PluginTransferNotification(this, title).also {
                setNotification(params, notificationId, it.build(), JOB_END_NOTIFICATION_POLICY_REMOVE)
            }
        }.getOrElse { error ->
            Log.e(TAG, "Could not display plugin download notification", error)
            runtime.publish(request, PluginWorkState.Failed(error))
            return false
        }
        val task = scope.launch(start = CoroutineStart.LAZY) {
            runSuspendCatching {
                runtime.run(request) { bytes, total ->
                    withContext(Dispatchers.Main.immediate) {
                        if (active[params.jobId]?.stopped != false) {
                            return@withContext Err(IllegalStateException("The plugin download has stopped"))
                        }
                        runSuspendCatching {
                            setNotification(
                                params,
                                notificationId,
                                notification.build(bytes, total),
                                JOB_END_NOTIFICATION_POLICY_REMOVE
                            )
                        }
                    }
                }
            }.flatten().fold(
                success = { runtime.publish(request, PluginWorkState.Succeeded) },
                failure = { error ->
                    Log.e(TAG, "Plugin download ${request.name} failed for ${request.owner}", error)
                    runtime.publish(request, PluginWorkState.Failed(error))
                }
            )
        }
        val execution = Active(task)
        active[params.jobId] = execution
        task.invokeOnCompletion { error ->
            if (active[params.jobId] === execution) active.remove(params.jobId)
            if (error != null) runtime.publish(request, execution.stopState)
            if (!execution.stopped) {
                runCatching { jobFinished(params, false) }.onErr { reason ->
                    Log.w(TAG, "Could not finish plugin download job ${params.jobId}", reason)
                }
            }
        }
        task.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val execution = active[params.jobId] ?: return false
        execution.stopped = true
        if (params.stopReason != JobParameters.STOP_REASON_CANCELLED_BY_APP &&
            params.stopReason != JobParameters.STOP_REASON_USER
        ) {
            execution.stopState = PluginWorkState.Failed(
                IllegalStateException("Android stopped the plugin download with reason ${params.stopReason}")
            )
        }
        execution.task.cancel()
        return false
    }

    override fun onDestroy() {
        active.values.forEach { it.stopped = true }
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "PluginTransferJobService"
    }
}
