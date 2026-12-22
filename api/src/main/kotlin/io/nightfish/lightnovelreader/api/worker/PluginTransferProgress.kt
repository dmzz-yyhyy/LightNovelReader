package io.nightfish.lightnovelreader.api.worker

import com.github.michaelbull.result.Result

/**
 * 用户下载任务的进度报告器
 *
 * @since Api 4
 */
fun interface PluginTransferProgress {
    /**
     * 更新宿主下载通知的进度
     *
     * @param bytesTransferred 已传输的字节数
     * @param totalBytes 总字节数，未知时传入 null
     * @return 更新成功，或进度无效及更新失败的原因
     *
     * @since Api 4
     */
    suspend fun report(bytesTransferred: Long, totalBytes: Long?): Result<Unit, Throwable>
}