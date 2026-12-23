package indi.dmzz_yyhyy.lightnovelreader.data.plugin.store

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response

internal suspend fun <T> Call.Factory.requestPlugin(
    request: Request,
    read: suspend (Response) -> Result<T, Throwable>
): Result<T, Throwable> = runSuspendCatching {
    newCall(request)
}.andThen { call ->
    coroutineScope {
        val transfer = async(Dispatchers.IO) {
            runSuspendCatching {
                call.execute().use { response ->
                    if (!response.isSuccessful) return@use Err(PluginUpdateError.Http(response.code))
                    read(response)
                }
            }.flatten()
        }
        try {
            transfer.await()
        } finally {
            // 阻塞中的 execute 和响应体读取需要主动取消。
            if (!transfer.isCompleted) call.cancel()
        }
    }
}
