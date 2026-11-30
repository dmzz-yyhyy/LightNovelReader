package io.nightfish.lightnovelreader.api.tag

import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.tag.CommonTags.novel

/**
 * 宿主提供的通用标签
 * 使用 c 命名空间，可由不同插件和数据源共用
 *
 * @since Api 4
 */
object CommonTags {
    /**
     * 小说标签
     *
     * @since Api 4
     */
    val novel = Identifier.Tag("c", "novel")

    /**
     * 轻小说标签，属于[novel]的子标签
     *
     * @since Api 4
     */
    val lightNovel = Identifier.Tag("c", "light_novel")

    /**
     * 漫画标签
     *
     * @since Api 4
     */
    val comic = Identifier.Tag("c", "comic")
}
