package indi.dmzz_yyhyy.lightnovelreader.data.work

import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.coroutineBinding
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.mapError
import com.github.michaelbull.result.onErr
import indi.dmzz_yyhyy.lightnovelreader.data.local.LocalBookDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceProvider
import io.nightfish.lightnovelreader.api.error.WebRequestError
import io.nightfish.lightnovelreader.api.identifier.Identifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

class CacheBook @Inject constructor(
    private val localBookDataSource: LocalBookDataSource,
    private val webBookDataSourceProvider: WebBookDataSourceProvider
) {
    suspend fun run(
        bookId: Identifier.Book,
        onProgress: (Float) -> Unit
    ): Result<Unit, Throwable> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            download(bookId, onProgress).mapError {
                it.throwable as? CancellationException ?: IOException(it.message, it.throwable)
            }
        }.flatten().onErr { error ->
            if (error is CancellationException) cancel(error)
        }
    }

    private suspend fun download(
        bookId: Identifier.Book,
        onProgress: (Float) -> Unit
    ): Result<Unit, WebRequestError> = coroutineBinding {
        val source = webBookDataSourceProvider.value
        val bookVolumes = source.getBookVolumes(bookId).bind()
        localBookDataSource.updateBookVolumes(bookVolumes)

        var count = 0
        val total = bookVolumes.volumes.sumOf { it.chapters.size } + 1
        for (volume in bookVolumes.volumes) {
            for (chapter in volume.chapters) {
                val content = source.getChapterContent(chapterId = chapter.id, bookId = bookId).bind()
                localBookDataSource.updateChapterContent(content)
                count++
                onProgress(count.toFloat() / total)
            }
        }

        val information = source.getBookInformation(bookId).bind()
        localBookDataSource.updateBookInformation(information)
    }
}
