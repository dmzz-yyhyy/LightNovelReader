package io.nightfish.lightnovelreader.api.worker

import com.github.michaelbull.result.Result
import io.nightfish.lightnovelreader.api.w.PluginTransferProgress
import kotlinx.serialization.KSerializer

/**
 * 随插件作用域管理的任务注册器，由宿主注入插件构造函数
 *
 * @since Api 4
 */
interface PluginWorkRegistrar {
    /**
     * 注册一次性后台任务，宿主使用 WorkManager 调度
     *
     * @param Input 任务输入类型
     * @param name 插件内稳定且唯一的任务名
     * @param serializer 用于在进程重启后恢复任务输入的序列化器
     * @param execute 任务执行函数，普通失败返回错误，协程取消继续传播
     * @return 注册后的任务，或注册失败原因
     *
     * @since Api 4
     */
    fun <Input> registerWork(
        name: String,
        serializer: KSerializer<Input>,
        execute: suspend (Input) -> Result<Unit, Throwable>
    ): Result<RegisteredPluginWork<Input>, Throwable>

    /**
     * 注册用户手动发起的长时间下载
     * Android 14 及以上使用 UIDT，更低版本使用 WorkManager 前台任务
     *
     * @param Input 下载输入类型
     * @param name 插件内稳定且唯一的任务名
     * @param serializer 用于恢复下载输入的序列化器
     * @param execute 下载执行函数，可使用传入的进度报告器
     * @return 注册后的下载，或注册失败原因
     *
     * @since Api 4
     */
    fun <Input> registerTransfer(
        name: String,
        serializer: KSerializer<Input>,
        execute: suspend (Input, PluginTransferProgress) -> Result<Unit, Throwable>
    ): Result<RegisteredPluginTransfer<Input>, Throwable>
}