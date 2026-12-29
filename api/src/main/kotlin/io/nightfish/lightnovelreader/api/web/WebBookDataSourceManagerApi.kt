package io.nightfish.lightnovelreader.api.web

import com.github.michaelbull.result.Result
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginScope

/**
 * 网络书本数据源管理接口
 * 提供注册、注销及获取已激活数据源的能力
 * 通过作用域绑定的实例注册的数据源随[PluginScope]关闭而注销
 *
 * @since Api 2
 */
interface WebBookDataSourceManagerApi {
    /**
     * 注册一个网络数据源。重复注册同一标识符时保留已注册的实例。
     *
     * @param webBookDataSource 要注册的数据源实现
     * @param webDataSourceItem 该数据源的元数据描述
     *
     * @return 注册成功时返回 Unit，标识符不匹配、重复注册、作用域已关闭或注册失败时返回对应错误
     *
     * @since Api 4
     */
    fun registerWebDataSource(
        webBookDataSource: WebBookDataSource,
        webDataSourceItem: WebDataSourceItem
    ): Result<Unit, Throwable>

    /**
     * 注销指定id的网络数据源
     *
     * @param webDataSourceId 要注销的数据源id
     *
     * @since Api 4
     */
    fun unregisterWebDataSource(webDataSourceId: Identifier.DataSource)

    /**
     * 获取当前激活的网络数据源
     *
     * @return 当前已激活的[WebBookDataSource]实例
     *
     * @since Api 2
     */
    fun getWebDataSource(): WebBookDataSource
}
