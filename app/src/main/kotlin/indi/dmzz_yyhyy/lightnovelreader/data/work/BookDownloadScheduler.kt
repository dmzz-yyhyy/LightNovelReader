package indi.dmzz_yyhyy.lightnovelreader.data.work

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.get
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onErr
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadProgressRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadType
import indi.dmzz_yyhyy.lightnovelreader.ui.book.detail.ExportType
import io.nightfish.lightnovelreader.api.identifier.Identifier
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BookDownloadScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workManager: WorkManager,
    private val downloadProgress: Lazy<DownloadProgressRepository>
) {
    private class Execution {
        val mutex = Mutex()
        var users = 0
    }

    private val mutex = Mutex()
    private val executions = mutableMapOf<String, Execution>()
    private val states = ConcurrentHashMap<String, MutableStateFlow<BookDownloadState>>()

    suspend fun enqueue(
        request: BookDownloadRequest,
        userInitiated: Boolean = true
    ): Result<Flow<BookDownloadState>, Throwable> = runSuspendCatching {
        mutex.withLock {
            withContext(NonCancellable) {
                val supportsUidt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                if (supportsUidt) {
                    findUidt(request.uniqueName)?.let { job ->
                        val token = job.extras.getString(TOKEN) ?: return@withContext Err(
                            IllegalStateException("Missing token for UIDT job ${job.id}")
                        )
                        return@withContext Ok(stateFor(token))
                    }
                }
                val existing = workManager.getWorkInfosForUniqueWorkFlow(request.uniqueName).first()
                    .firstOrNull { !it.state.isFinished }
                if (existing != null) return@withContext Ok(observeWork(existing.id))

                if (supportsUidt && userInitiated &&
                    (request !is BookDownloadRequest.Export || hasInternetNetwork())
                ) {
                    scheduleUidt(request).onErr { error ->
                        Log.w(TAG, "JobScheduler could not schedule ${request.type}; using WorkManager", error)
                    }.get()?.let {
                        downloadProgress.get().trackDownload(request.type, request.bookId)
                        return@withContext Ok(it)
                    }
                }

                val work = request.workRequest()
                workManager.enqueueUniqueWork(request.uniqueName, ExistingWorkPolicy.KEEP, work).await()
                Ok(observeWork(work.id))
            }
        }
    }.flatten().map { states ->
        states.distinctUntilChanged().transformWhile {
            emit(it)
            !it.finished
        }
    }

    suspend fun cancel(type: DownloadType, bookId: Identifier.Book): Result<Unit, Throwable> = runSuspendCatching {
        mutex.withLock {
            withContext(NonCancellable) {
                val uniqueName = when (type) {
                    DownloadType.CACHE -> CacheBookWork.ofId(bookId)
                    DownloadType.EPUB_EXPORT -> ExportBookToEPUBWork.ofId(bookId)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    findUidt(uniqueName)?.let { uidt ->
                        jobScheduler().cancel(uidt.id)
                        updateState(uidt.extras, BookDownloadState.CANCELLED)
                        return@withContext
                    }
                }
                workManager.cancelUniqueWork(uniqueName).await()
            }
        }
    }

    suspend fun <T> runUnique(request: BookDownloadRequest, execute: suspend () -> T): T {
        val name = request.uniqueName
        val execution = synchronized(executions) {
            executions.getOrPut(name, ::Execution).also { it.users++ }
        }
        try {
            return execution.mutex.withLock { execute() }
        } finally {
            synchronized(executions) {
                if (--execution.users == 0) executions.remove(name)
            }
        }
    }

    suspend fun restorePendingDownloads(): Result<Unit, Throwable> = runSuspendCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@runSuspendCatching
        mutex.withLock {
            for (job in jobScheduler().allPendingJobs) {
                val token = job.extras.getString(TOKEN)
                if (token == null) {
                    Log.w(TAG, "Missing token for pending UIDT job ${job.id}")
                    continue
                }
                if (states[token]?.value?.finished == true) continue
                val request = readRequest(job.extras).onErr { error ->
                    Log.w(TAG, "Could not read pending UIDT job ${job.id}", error)
                }.get() ?: continue
                downloadProgress.get().trackDownload(request.type, request.bookId)
            }
        }
    }

    fun updateState(extras: PersistableBundle, state: BookDownloadState) {
        val token = extras.getString(TOKEN) ?: return
        stateFor(token).update { if (it.finished) it else state }
    }

    private fun stateFor(token: String): MutableStateFlow<BookDownloadState> =
        states.computeIfAbsent(token) {
            MutableStateFlow(BookDownloadState.QUEUED)
        }

    private fun observeWork(id: UUID): Flow<BookDownloadState> =
        workManager.getWorkInfoByIdFlow(id).filterNotNull().map {
            when (it.state) {
                WorkInfo.State.RUNNING -> BookDownloadState.RUNNING
                WorkInfo.State.SUCCEEDED -> BookDownloadState.SUCCEEDED
                WorkInfo.State.FAILED -> BookDownloadState.FAILED
                WorkInfo.State.CANCELLED -> BookDownloadState.CANCELLED
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> BookDownloadState.QUEUED
            }
        }

    private fun hasInternetNetwork(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun jobScheduler(): JobScheduler =
        context.getSystemService(JobScheduler::class.java).forNamespace(JOB_NAMESPACE)

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun findUidt(uniqueName: String): JobInfo? {
        val jobs = jobScheduler().allPendingJobs
        val pendingTokens = jobs.mapNotNullTo(mutableSetOf()) { it.extras.getString(TOKEN) }
        states.keys.removeAll { it !in pendingTokens }
        return jobs.firstOrNull { it.extras.getString(UNIQUE_NAME) == uniqueName }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun scheduleUidt(request: BookDownloadRequest): Result<Flow<BookDownloadState>, Throwable> {
        val scheduler = jobScheduler()
        val activeIds = scheduler.allPendingJobs.mapTo(mutableSetOf()) { it.id }
        val token = UUID.randomUUID()
        var id = token.hashCode() and Int.MAX_VALUE
        while (id == 0 || id in activeIds) id = (id + 1) and Int.MAX_VALUE

        val extras = request.jobExtras().apply {
            putString(TOKEN, token.toString())
            putString(TYPE, request.type.name)
            putString(UNIQUE_NAME, request.uniqueName)
        }
        val job = JobInfo.Builder(id, ComponentName(context, BookDownloadJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setExtras(extras)
            .apply {
                if (request is BookDownloadRequest.Export) {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    setClipData(
                        ClipData.newRawUri("EPUB", request.uri),
                        if (request.exportType == ExportType.VOLUMES) {
                            flags or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                        } else flags
                    )
                }
            }.build()

        val tokenString = token.toString()
        val state = stateFor(tokenString)
        var accepted = false
        try {
            return runSuspendCatching { scheduler.schedule(job) }.andThen { status ->
                if (status == JobScheduler.RESULT_SUCCESS) {
                    accepted = true
                    Ok(state)
                } else {
                    Err(IllegalStateException("JobScheduler rejected ${request.type} with result $status"))
                }
            }
        } finally {
            if (!accepted) states.remove(tokenString, state)
        }
    }

    companion object {
        private const val TAG = "BookDownloadScheduler"
        private const val TYPE = "type"
        private const val UNIQUE_NAME = "uniqueName"
        const val TOKEN = "token"
        private const val JOB_NAMESPACE = "book_downloads"

        fun readRequest(extras: PersistableBundle): Result<BookDownloadRequest, Throwable> {
            val type = DownloadType.entries.find { it.name == extras.getString(TYPE) }
                ?: return Err(IllegalArgumentException("Missing or invalid UIDT download type"))
            return BookDownloadRequest.read(type, extras::getString, extras::getBoolean)
        }
    }
}
