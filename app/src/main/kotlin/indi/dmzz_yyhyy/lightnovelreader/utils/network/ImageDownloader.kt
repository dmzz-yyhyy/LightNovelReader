package indi.dmzz_yyhyy.lightnovelreader.utils.network

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import indi.dmzz_yyhyy.lightnovelreader.utils.ImageUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import kotlin.time.Duration.Companion.milliseconds

class ImageDownloader(
    private val context: Context,
    private val tasks: List<Task>,
    val onProgress: (Int, Int) -> Unit,
) {
    var count = 0
        private set

    data class Task(val file: File, val uri: Uri)

    suspend fun run(): Result<Unit, Throwable> = withContext(Dispatchers.IO) {
        Log.i("ImageDownloader", "total tasks: ${tasks.size}")
        tasks.forEach { task ->
            val result = downloadWithRetry(task, maxRetry = 3)
            result
                .onOk { bitmap ->
                    runSuspendCatching {
                        task.file.parentFile?.mkdirs()
                        val encoded = task.file.outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)
                        }
                        if (encoded) Ok(Unit) else Err(IOException("Could not encode the downloaded image as JPEG"))
                    }.flatten().onErr { error ->
                        Log.e(
                            "ImageDownloader",
                            "task $count: file write failed, file=${task.file}",
                            error
                        )
                        return@withContext Err(error)
                    }
                }
                .onErr { error ->
                    if (error is CancellationException) {
                        cancel(error)
                    } else {
                        Log.e("ImageDownloader", "task $count failed, uri=${task.uri}", error)
                    }
                    return@withContext Err(error)
                }
            count++
            onProgress(count, tasks.size)
            Log.i("ImageDownloader", "tasks: $count/${tasks.size}")
        }
        Ok(Unit)
    }

    private suspend fun downloadWithRetry(
        task: Task,
        maxRetry: Int
    ): Result<Bitmap, Throwable> {

        var lastError: Throwable? = null

        repeat(maxRetry) { attempt ->
            val result = ImageUtils.uriToBitmap(task.uri, context)
            var shouldRetry = false

            result
                .onOk {
                    return result
                }
                .onErr { error ->
                    lastError = error
                    if (error is SocketTimeoutException || error is ConnectException) {
                        shouldRetry = true
                        Log.w(
                            "ImageDownloader",
                            "retry ${attempt + 1}/$maxRetry for ${task.uri} (cause: ${error.cause}"
                        )
                    } else {
                        return result
                    }
                }
            if (shouldRetry) {
                delay((500L * (attempt + 1)).milliseconds)
            }
        }
        return Err(lastError ?: RuntimeException("unknown error"))
    }
}
