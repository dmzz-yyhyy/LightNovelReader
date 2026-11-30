package io.nightfish.lightnovelreader.api.plugin

import kotlinx.coroutines.CoroutineScope

/**
 * 插件及数据源的运行时作用域
 * 宿主通过构造函数注入，卸载时取消受管任务并撤销注册项
 *
 * @since Api 4
 */
interface PluginScope {
    /**
     * 随当前作用域关闭而取消的协程作用域
     *
     * @since Api 4
     */
    val coroutineScope: CoroutineScope

    /**
     * 当前作用域及其父作用域是否仍接受注册
     *
     * @since Api 4
     */
    val isActive: Boolean

    /**
     * 在作用域有效时执行注册操作，并保存对应的清理函数
     * 同一个 key 对象只保存首次登记的清理函数，关闭后拒绝执行注册操作
     *
     * @param T 注册操作的返回值类型
     * @param key 注册系统或资源的唯一对象
     * @param cleanup 撤销当前作用域在该系统中的注册项或关闭资源的函数
     * @param block 要执行的注册操作
     * @return 注册操作的返回值
     *
     * @since Api 4
     */
    fun <T> register(key: Any, cleanup: () -> Unit, block: () -> T): T

    /**
     * 登记作用域关闭时执行的资源清理函数
     * 清理函数按登记的相反顺序执行，单项失败后继续执行其余清理
     *
     * @param action 资源清理函数
     *
     * @since Api 4
     */
    fun onClose(action: () -> Unit) {
        register(Any(), action) {}
    }
}
