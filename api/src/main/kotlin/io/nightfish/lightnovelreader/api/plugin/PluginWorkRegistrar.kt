package io.nightfish.lightnovelreader.api.plugin

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.michaelbull.result.Result
import kotlinx.coroutines.flow.Flow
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

/**
 * 已注册的用户手动下载
 *
 * @param Input 下载输入类型
 *
 * @since Api 4
 */
interface RegisteredPluginTransfer<Input> {
    /**
     * 显示由宿主处理点击的下载按钮
     *
     * @param input 下载输入，应只包含可持久化的小型参数
     * @param title 已本地化的按钮和下载通知标题
     * @param modifier 按钮修饰符
     * @param enabled 按钮是否可点击
     * @param onSubmitted 接收任务句柄或调度失败原因
     *
     * @since Api 4
     */
    @Composable
    fun DownloadButton(
        input: Input,
        title: String,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        onSubmitted: (Result<PluginWorkHandle, Throwable>) -> Unit
    )
}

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
