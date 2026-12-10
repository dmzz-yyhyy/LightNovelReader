package io.nightfish.lightnovelreader.api.worker

/** 当前任务实例的状态 @since Api 4 */
sealed interface PluginWorkState {
    /** 等待调度器开始执行 @since Api 4 */
    data object Queued : PluginWorkState

    /** 正在执行 @since Api 4 */
    data object Running : PluginWorkState

    /** 已完成 @since Api 4 */
    data object Succeeded : PluginWorkState

    /** 已取消且插件执行函数已退出 @since Api 4 */
    data object Cancelled : PluginWorkState

    /**
     * 执行或调度失败
     *
     * @property cause 失败原因
     *
     * @since Api 4
     */
    data class Failed(val cause: Throwable) : PluginWorkState
}