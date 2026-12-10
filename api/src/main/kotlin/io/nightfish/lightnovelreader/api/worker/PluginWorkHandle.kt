package io.nightfish.lightnovelreader.api.worker

import com.github.michaelbull.result.Result
import kotlinx.coroutines.flow.Flow

/**
 * 单次任务提交返回的句柄，取消权限随提交方的插件作用域管理
 *
 * @since Api 4
 */
interface PluginWorkHandle {
    /** 当前任务实例的稳定 ID @since Api 4 */
    val id: String

    /** 当前任务的状态流 @since Api 4 */
    val state: Flow<PluginWorkState>

    /**
     * 请求取消当前任务
     *
     * @return 调度后端已接受取消，或失败原因；运行任务的清理结果通过状态流观察
     *
     * @since Api 4
     */
    suspend fun cancel(): Result<Unit, Throwable>
}

