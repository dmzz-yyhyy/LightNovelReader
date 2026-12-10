package indi.dmzz_yyhyy.lightnovelreader.data.work

import android.annotation.SuppressLint
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import androidx.annotation.RequiresApi
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import com.github.michaelbull.result.runCatching
import dagger.hilt.android.AndroidEntryPoint
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadProgressRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.MutableDownloadItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import javax.inject.Inject

@SuppressLint("SpecifyJobSchedulerIdRange")
@AndroidEntryPoint
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class BookDownloadJobService : JobService() {
    @Inject lateinit var scheduler: BookDownloadScheduler
    @Inject lateinit var cacheBook: CacheBook
    @Inject lateinit var exportBook: ExportBookToEpub
    @Inject lateinit var downloadProgress: DownloadProgressRepository

    private data class Running(
        val request: BookDownloadRequest,
        val item: MutableDownloadItem,
        val notification: BookDownloadNotification,
        val task: Job
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val running = mutableMapOf<Int, Running>()

    override fun onStartJob(params: JobParameters): Boolean {
        val extras = params.extras
        val (request, taskId) = BookDownloadScheduler.readRequest(extras).andThen { request ->
            val token = extras.getString(BookDownloadScheduler.TOKEN)
                ?: return@andThen Err(IllegalArgumentException("Missing UIDT job token"))
            Ok(request to token)
        }.getOrElse { error ->
            Log.e(TAG, "Invalid book download request", error)
            scheduler.updateState(extras, BookDownloadState.FAILED)
            return false
        }
        val id = params.jobId
        val item = runCatching { downloadProgress.trackDownload(request.type, request.bookId) }
            .getOrElse { error ->
                if (error is CancellationException) {
                    scheduler.updateState(extras, BookDownloadState.CANCELLED)
                    return false
                }
                Log.e(TAG, "Could not initialize book download progress", error)
                scheduler.updateState(extras, BookDownloadState.FAILED)
                return false
            }
        val notification = runCatching {
            BookDownloadNotification(this, request).also {
                setNotification(params, id, it.progress(), JOB_END_NOTIFICATION_POLICY_REMOVE)
            }
        }.getOrElse { error ->
            if (error is CancellationException) {
                markCancelled(extras, item)
                return false
            }
            Log.e(TAG, "Could not show the initial book download notification", error)
            item.progress = -1f
            scheduler.updateState(extras, BookDownloadState.FAILED)
            return false
        }
        scheduler.updateState(extras, BookDownloadState.RUNNING)
        val task = scope.launch(start = CoroutineStart.LAZY) {
            val job = currentCoroutineContext()[Job]
            var completed = false
            try {
                val outcome = runSuspendCatching {
                    coroutineScope {
                        val progress = MutableStateFlow<Pair<Float, String?>?>(null)
                        val publisher = launch {
                            progress.filterNotNull().collect { (fraction, detail) ->
                                item.progress = fraction
                                setNotification(
                                    params, id, notification.progress(fraction, detail),
                                    JOB_END_NOTIFICATION_POLICY_REMOVE
                                )
                            }
                        }
                        try {
                            scheduler.runUnique(request) {
                                when (request) {
                                    is BookDownloadRequest.Cache -> cacheBook.run(request.bookId) { fraction ->
                                        progress.value = fraction to null
                                    }

                                    is BookDownloadRequest.Export -> exportBook.run(request, taskId) { fraction, detail ->
                                        progress.value = fraction to detail
                                    }
                                }
                            }
                        } finally {
                            publisher.cancel()
                        }
                    }.onOk {
                        if (request is BookDownloadRequest.Export) notification.finish(true)
                    }
                }.flatten().onErr { error ->
                    Log.e(TAG, "Book download failed (${request.type})", error)
                }
                item.progress = if (outcome.isOk) 1f else -1f
                scheduler.updateState(
                    extras,
                    if (outcome.isOk) BookDownloadState.SUCCEEDED else BookDownloadState.FAILED
                )
                if (outcome.isErr) showFailureNotification(notification)
                completed = true
            } finally {
                if (running[id]?.task === job) {
                    running.remove(id)
                    if (!completed) markCancelled(extras, item)
                    runCatching { jobFinished(params, false) }
                        .onErr { Log.w(TAG, "Could not notify JobScheduler that job $id finished", it) }
                }
            }
        }
        running[id] = Running(request, item, notification, task)
        task.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val id = params.jobId
        val active = running.remove(id) ?: return false
        active.task.cancel()
        val token = params.extras.getString(BookDownloadScheduler.TOKEN)
        val userStopped = params.stopReason == JobParameters.STOP_REASON_CANCELLED_BY_APP ||
            params.stopReason == JobParameters.STOP_REASON_USER
        val request = active.request
        val writingStarted = request is BookDownloadRequest.Export && token != null &&
            exportBook.hasStartedWriting(request, token)
        val retry = !userStopped && !writingStarted
        Log.i(TAG, "Book download stopped: reason=${params.stopReason}, retry=$retry")
        when {
            userStopped -> markCancelled(params.extras, active.item)

            retry -> {
                active.item.progress = 0f
                scheduler.updateState(params.extras, BookDownloadState.QUEUED)
            }

            else -> {
                active.item.progress = -1f
                scheduler.updateState(params.extras, BookDownloadState.FAILED)
                showFailureNotification(active.notification)
            }
        }
        return retry
    }

    override fun onDestroy() {
        running.clear()
        scope.cancel()
        super.onDestroy()
    }

    private fun markCancelled(extras: PersistableBundle, item: MutableDownloadItem) {
        runCatching { downloadProgress.removeExportItem(item) }
            .onErr { Log.w(TAG, "Could not remove the book download progress item", it) }
        scheduler.updateState(extras, BookDownloadState.CANCELLED)
    }

    private fun showFailureNotification(notification: BookDownloadNotification) {
        runSuspendCatching { notification.finish(false) }
            .onErr { Log.w(TAG, "Could not show the book download failure notification", it) }
    }

    private companion object {
        const val TAG = "BookDownloadJobService"
    }
}
