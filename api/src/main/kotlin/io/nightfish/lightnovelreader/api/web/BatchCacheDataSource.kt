package io.nightfish.lightnovelreader.api.web

import com.github.michaelbull.result.Result
import io.nightfish.lightnovelreader.api.book.BookVolumes
import io.nightfish.lightnovelreader.api.book.ChapterContent
import io.nightfish.lightnovelreader.api.error.WebRequestError
import kotlinx.coroutines.flow.Flow

/**
 * 支持自定义整本缓存的网络数据源。
 * 手动缓存和书架自动缓存时，宿主调用 [getChapterContentsForCache] 获取章节。
 * 仅实现 [WebBookDataSource] 的数据源仍由宿主逐章调用 [WebBookDataSource.getChapterContent]。
 *
 * @since Api 4
 */
interface BatchCacheDataSource : WebBookDataSource {
    /**
     * 获取整本缓存所需的章节内容。宿主负责获取目录和详情、保存章节并更新进度。
     * 数据源可在冷流中自行分批请求，按任意顺序逐章返回完整目录中每一章的内容。
     * 同一章节只能返回一次，章节及其前后章标识符必须属于当前数据源。
     *
     * 首个失败、重复章节、目录外章节、跨域标识符或流结束时缺章都会使任务失败。
     * 宿主保留已保存的章节，不再逐章补取。任务取消或数据源停用时应响应协程取消。
     *
     * @param bookVolumes 本次缓存的书本及完整卷目录，包含已缓存的章节
     * @return 每次缓存由宿主收集一次的章节结果流
     *
     * @since Api 4
     */
    fun getChapterContentsForCache(
        bookVolumes: BookVolumes
    ): Flow<Result<ChapterContent, WebRequestError>>
}
