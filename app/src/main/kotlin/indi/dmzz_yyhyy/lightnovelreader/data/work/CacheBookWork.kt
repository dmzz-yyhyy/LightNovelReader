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
import com.github.michaelbull.result.runCatching
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadProgressRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.MutableDownloadItem
import io.nightfish.lightnovelreader.api.identifier.Identifier

@HiltWorker
class CacheBookWork @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val cacheBook: CacheBook,
    private val downloadProgress: DownloadProgressRepository,
    private val scheduler: BookDownloadScheduler
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val request = BookDownloadRequest.readCache(inputData).getOrElse { error ->
            Log.e(TAG, "Invalid book cache request", error)
            return Result.failure()
        }
        return scheduler.runUnique(request) {
            var item: MutableDownloadItem? = null
            var completed = false
            try {
                runSuspendCatching {
                    val download = downloadProgress.trackDownload(request.type, request.bookId)
                    item = download
                    cacheBook.run(request.bookId) { download.progress = it }
                }.flatten().fold(
                    success = {
                        item?.progress = 1f
                        Result.success()
                    },
                    failure = { error ->
                        Log.e(TAG, "Book cache failed", error)
                        item?.progress = -1f
                        Result.failure()
                    }
                ).also { completed = true }
            } finally {
                if (!completed) {
                    runCatching { item?.let(downloadProgress::removeExportItem) }
                        .onErr { Log.w(TAG, "Could not remove the cache progress item", it) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "CacheBookWork"

        fun ofId(id: Identifier.Book): String = "cache:$id"
    }
}
