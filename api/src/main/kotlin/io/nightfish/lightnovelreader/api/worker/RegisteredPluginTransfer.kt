package io.nightfish.lightnovelreader.api.worker

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.michaelbull.result.Result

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