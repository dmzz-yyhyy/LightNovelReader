package io.nightfish.lightnovelreader.api.tag

import androidx.compose.runtime.Composable
import io.nightfish.lightnovelreader.api.identifier.Identifier

/**
 * 标签查询接口
 * 标签成员由各标识符类型所属的管理器提供
 *
 * @since Api 4
 */
interface TagManager {
    /**
     * 查询指定标签的成员
     * 展开时以子标签的成员代替子标签本身，不展开时返回直接成员
     * 重复的标识符只返回首次出现的结果
     *
     * @param tag 要查询的标签标识符
     * @param expand 是否递归展开子标签
     * @param type 目标[Identifier.type]，为 null 时查询所有类型
     * @return 符合条件的成员列表
     *
     * @since Api 4
     */
    suspend fun get(
        tag: Identifier.Tag,
        expand: Boolean = true,
        type: String? = null
    ): List<Identifier>

    /**
     * 获取标签的本地化显示名称
     * 优先使用最后注册且能够解析该标签的函数，无结果时使用标签的 id
     *
     * @param tag 要解析的标签标识符
     * @return 当前语言下的标签显示名称
     *
     * @since Api 4
     */
    @Composable
    fun getName(tag: Identifier.Tag): String
}
