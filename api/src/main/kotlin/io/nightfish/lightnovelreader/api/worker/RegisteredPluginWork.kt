package io.nightfish.lightnovelreader.api.worker

import com.github.michaelbull.result.Result

/**
 * 已注册的普通后台任务
 *
 * @param Input 任务输入类型
 *
 * @since Api 4
 */
interface RegisteredPluginWork<Input> {
    /**
     * 提交一个新的任务实例
     *
     * @param input 任务输入，应只包含可持久化的小型参数
     * @return 调度成功后的任务句柄，或失败原因
     *
     * @since Api 4
     */
    suspend fun enqueue(input: Input): Result<PluginWorkHandle, Throwable>
}