package indi.dmzz_yyhyy.lightnovelreader.data.work

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.fold
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import com.github.michaelbull.result.runCatching
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadProgressRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.MutableDownloadItem
import io.nightfish.lightnovelreader.api.identifier.Identifier

@HiltWorker
class ExportBookToEPUBWork @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val exportBook: ExportBookToEpub,
    private val downloadProgress: DownloadProgressRepository,
    private val scheduler: BookDownloadScheduler
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val request = BookDownloadRequest.readExport(inputData).getOrElse { error ->
            Log.e(TAG, "Invalid EPUB export request", error)
            return Result.failure()
        }
        return scheduler.runUnique(request) {
            var item: MutableDownloadItem? = null
            var notification: BookDownloadNotification? = null
            var completed = false
            try {
                runSuspendCatching {
                    val download = downloadProgress.trackDownload(request.type, request.bookId)
                    item = download
                    val exportNotification = BookDownloadNotification(applicationContext, request)
                    notification = exportNotification
                    exportNotification.showWorkProgress()
                    exportBook.run(request, id.toString()) { progress, detail ->
                        download.progress = progress
                        exportNotification.showWorkProgress(progress, detail)
                    }.onOk { exportNotification.finish(true) }
                }.flatten().fold(
                    success = {
                        item?.progress = 1f
                        Result.success()
                    },
                    failure = { error ->
                        Log.e(TAG, "EPUB export failed", error)
                        item?.progress = -1f
                        runSuspendCatching { notification?.finish(false) }
                            .onErr { Log.w(TAG, "Could not show the EPUB failure notification", it) }
                        Result.failure()
                    }
                ).also { completed = true }
            } finally {
                if (!completed) {
                    runCatching { item?.let(downloadProgress::removeExportItem) }
                        .onErr { Log.w(TAG, "Could not remove the EPUB progress item", it) }
                    runCatching { notification?.removeWorkProgress() }
                        .onErr { Log.w(TAG, "Could not remove the EPUB progress notification", it) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "ExportEPUB"

        fun ofId(id: Identifier.Book): String = "export_to_epub:$id"
    }
}
