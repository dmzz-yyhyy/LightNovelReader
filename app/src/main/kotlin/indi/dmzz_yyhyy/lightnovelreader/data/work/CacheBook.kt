package indi.dmzz_yyhyy.lightnovelreader.data.work

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.coroutineBinding
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.mapError
import com.github.michaelbull.result.onErr
import indi.dmzz_yyhyy.lightnovelreader.data.local.LocalBookDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceManager
import indi.dmzz_yyhyy.lightnovelreader.data.web.proxy.ProxyWebBookDataSource
import io.nightfish.lightnovelreader.api.book.ChapterContent
import io.nightfish.lightnovelreader.api.error.WebRequestError
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.web.BatchCacheDataSource
import io.nightfish.lightnovelreader.api.web.WebDataSourcePriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

class CacheBook @Inject constructor(
    private val localBookDataSource: LocalBookDataSource,
    private val sources: WebBookDataSourceManager
) {
    suspend fun run(
        bookId: Identifier.Book,
        onProgress: (Float) -> Unit
    ): Result<Unit, Throwable> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            sources.withBookSource(bookId) { source ->
                download(source, bookId, onProgress).mapError {
                    it.throwable as? CancellationException ?: IOException(it.message, it.throwable)
                }
            }
        }.flatten().onErr { error ->
            if (error is CancellationException) cancel(error)
        }
    }

    private suspend fun download(
        source: ProxyWebBookDataSource,
        bookId: Identifier.Book,
        onProgress: (Float) -> Unit
    ): Result<Unit, WebRequestError> = coroutineBinding {
        val bookVolumes = source.getBookVolumes(bookId).bind()
        if (bookVolumes.bookId != bookId) {
            Err(WebRequestError("Invalid directory", "Unexpected book for $bookId")).bind()
        }
        localBookDataSource.updateBookVolumes(bookVolumes)

        var count = 0
        val total = bookVolumes.allChapters.size + 1
        suspend fun save(content: ChapterContent) {
            currentCoroutineContext().ensureActive()
            localBookDataSource.updateChapterContent(content)
            count++
            onProgress(count.toFloat() / total)
        }

        val origin = source.origin
        if (origin !is BatchCacheDataSource) {
            for (chapter in bookVolumes.allChapters) {
                save(source.getChapterContent(chapter.id, bookId).bind())
            }
        } else {
            val pending = bookVolumes.allChapters.mapTo(mutableSetOf()) { it.id }
            if (pending.size != bookVolumes.allChapters.size) {
                Err(WebRequestError("Invalid directory", "Duplicate chapter in $bookId")).bind()
            }
            source.withPriority(WebDataSourcePriority.Default) {
                origin.getChapterContentsForCache(bookVolumes).collect { result ->
                    val chapter = result.bind()
                    if (!pending.remove(chapter.id) ||
                        chapter.id.namespace != bookId.namespace ||
                        chapter.prevChapter?.namespace?.let { it != bookId.namespace } == true ||
                        chapter.nextChapter?.namespace?.let { it != bookId.namespace } == true
                    ) {
                        Err(WebRequestError("Invalid chapter", "Unexpected or repeated ${chapter.id} for $bookId")).bind()
                    }
                    save(chapter)
                }
            }
            if (pending.isNotEmpty()) {
                Err(WebRequestError("Incomplete cache", "Missing ${pending.size} chapters for $bookId")).bind()
            }
        }

        val information = source.getBookInformation(bookId).bind()
        localBookDataSource.updateBookInformation(information)
    }
}
