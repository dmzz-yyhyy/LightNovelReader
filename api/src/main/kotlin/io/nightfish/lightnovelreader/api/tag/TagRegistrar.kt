package io.nightfish.lightnovelreader.api.tag

import androidx.compose.runtime.Composable
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginScope

/**
 * 由宿主分配给插件或数据源的标签注册接口
 * 由宿主创建的插件和数据源通过构造函数注入获取
 * 注册项绑定当前[PluginScope]，作用域关闭时自动撤销
 * 来源卸载或注销后，宿主撤销该来源的注册项
 *
 * @since Api 4
 */
interface TagRegistrar {
    /**
     * 注册标签及其父标签关系
     * 重复的标签定义和会形成循环的父标签关系将被拒绝
     *
     * @param tag 要注册的标签标识符
     * @param parents 当前标签所属的父标签
     *
     * @since Api 4
     */
    fun registerTag(tag: Identifier.Tag, parents: Set<Identifier.Tag> = emptySet())

    /**
     * 为一种标识符类型注册标签查询函数
     * 查询函数接收一组标签，并从所属管理器返回直接匹配任一标签的标识符
     * 已接入的类型不允许重复注册，返回的标识符必须与注册的类型一致
     *
     * @param type 查询结果的[Identifier.type]
     * @param query 返回指定类型成员的查询函数
     *
     * @since Api 4
     */
    fun registerQuery(type: String, query: suspend (Set<Identifier.Tag>) -> List<Identifier>)

    /**
     * 注册标签名称解析函数
     * 同一个标签优先使用最后注册且返回非 null 的函数
     *
     * @param resolver 返回本地化显示名称的函数，无法解析时返回 null
     *
     * @since Api 4
     */
    fun registerNameResolver(resolver: (Identifier.Tag) -> (@Composable () -> String)?)
}
