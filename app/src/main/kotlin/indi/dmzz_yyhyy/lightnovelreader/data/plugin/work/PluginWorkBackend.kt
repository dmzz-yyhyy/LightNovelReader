package indi.dmzz_yyhyy.lightnovelreader.data.plugin.work

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.RequiresApi
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.getError
import com.github.michaelbull.result.onErr
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PluginWorkBackend @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workManager: Lazy<WorkManager>
) {
    suspend fun enqueue(request: PluginWorkRequest): Result<Unit, Throwable> = runSuspendCatching {
        val data = request.toData()
        if (request.backend == PluginWorkBackendType.UIDT) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                return@runSuspendCatching Err(IllegalStateException("UIDT requires Android 14"))
            }
            return@runSuspendCatching enqueueTransfer(request)
        }
        val work = OneTimeWorkRequestBuilder<PluginWorker>()
            .setId(UUID.fromString(request.id))
            .setInputData(data)
            .addTag(PluginWorkRequest.ownerTag(request.owner))
            .build()
        workManager.get().enqueue(work).await()
        Ok(Unit)
    }.flatten()

    suspend fun cancel(request: PluginWorkRequest): Result<Unit, Throwable> = runSuspendCatching {
        if (request.backend == PluginWorkBackendType.UIDT) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val scheduler = jobScheduler()
                scheduler.allPendingJobs.firstOrNull {
                    it.extras.getString(PluginWorkRequest.INSTANCE_ID) == request.id
                }?.let { scheduler.cancel(it.id) }
            }
        } else {
            workManager.get().cancelWorkById(UUID.fromString(request.id)).await()
        }
    }

    suspend fun cancelOwner(owner: String): Result<Unit, Throwable> {
        val work = runSuspendCatching<Unit> {
            workManager.get().cancelAllWorkByTag(PluginWorkRequest.ownerTag(owner)).await()
        }
        val transfers = runSuspendCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val scheduler = jobScheduler()
                for (job in scheduler.allPendingJobs) {
                    if (job.extras.getString(PluginWorkRequest.OWNER) == owner) scheduler.cancel(job.id)
                }
            }
        }
        val failure = work.getError() ?: return transfers
        transfers.onErr { if (it !== failure) failure.addSuppressed(it) }
        return work
    }

    @Synchronized
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun enqueueTransfer(request: PluginWorkRequest): Result<Unit, Throwable> {
        val scheduler = jobScheduler()
        val pendingIds = scheduler.allPendingJobs.mapTo(mutableSetOf()) { it.id }
        var id = UUID.fromString(request.id).hashCode() and Int.MAX_VALUE
        while (id == 0 || id in pendingIds) id = (id + 1) and Int.MAX_VALUE
        val extras = PersistableBundle().apply {
            putString(PluginWorkRequest.INPUT, Json.encodeToString(request))
            putString(PluginWorkRequest.OWNER, request.owner)
            putString(PluginWorkRequest.INSTANCE_ID, request.id)
        }
        val job = JobInfo.Builder(id, ComponentName(context, PluginTransferJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setExtras(extras)
            .build()
        val status = scheduler.schedule(job)
        return if (status == JobScheduler.RESULT_SUCCESS) Ok(Unit) else {
            Err(IllegalStateException("JobScheduler rejected plugin download with result $status"))
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun jobScheduler(): JobScheduler =
        context.getSystemService(JobScheduler::class.java).forNamespace("plugin_transfers")
}
