package indi.dmzz_yyhyy.lightnovelreader.benchmark

import android.content.Context
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import indi.dmzz_yyhyy.lightnovelreader.data.local.LocalBookDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.local.room.LightNovelReaderDatabase
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.HostPluginScope
import indi.dmzz_yyhyy.lightnovelreader.data.web.EmptyWebDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceManager
import indi.dmzz_yyhyy.lightnovelreader.data.work.BookDownloadRequest
import indi.dmzz_yyhyy.lightnovelreader.data.work.BookDownloadScheduler
import indi.dmzz_yyhyy.lightnovelreader.data.work.BookDownloadState
import indi.dmzz_yyhyy.lightnovelreader.data.work.CacheBook
import io.nightfish.lightnovelreader.api.book.BookInformation
import io.nightfish.lightnovelreader.api.book.BookVolumes
import io.nightfish.lightnovelreader.api.book.ChapterContent
import io.nightfish.lightnovelreader.api.book.ChapterInformation
import io.nightfish.lightnovelreader.api.book.Volume
import io.nightfish.lightnovelreader.api.book.WordCount
import io.nightfish.lightnovelreader.api.error.WebRequestError
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.web.BatchCacheDataSource
import io.nightfish.lightnovelreader.api.web.WebBookDataSource
import io.nightfish.lightnovelreader.api.web.WebDataSourceItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import java.io.IOException
import java.time.LocalDateTime

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BatchCacheAccess {
    fun cacheBook(): CacheBook
    fun localBooks(): LocalBookDataSource
    fun sources(): WebBookDataSourceManager
    fun downloads(): BookDownloadScheduler
}

private open class CacheSource : WebBookDataSource by EmptyWebDataSource {
    override val id = Identifier.DataSource("fixture", "batch")
    override val permits = 1
    val book = id.child(Identifier::Book, "book")
    val chapters = (1..2).map {
        ChapterContent(id.child(Identifier::Chapter, "$it"), "Chapter $it", buildJsonObject {})
    }
    val volumes = BookVolumes(book, chapters.map {
        Volume(id.child(Identifier::Volume, it.id.id), it.title, listOf(ChapterInformation(it.id, it.title)))
    })
    val singles = mutableListOf<Identifier.Chapter>()
    var details = 0

    override suspend fun getBookVolumes(id: Identifier.Book): Result<BookVolumes, WebRequestError> {
        check(id == book)
        return Ok(volumes)
    }

    override suspend fun getChapterContent(
        chapterId: Identifier.Chapter,
        bookId: Identifier.Book
    ): Result<ChapterContent, WebRequestError> {
        check(bookId == book)
        singles.add(chapterId)
        return Ok(chapters.single { it.id == chapterId })
    }

    override suspend fun getBookInformation(id: Identifier.Book): Result<BookInformation, WebRequestError> {
        check(id == book)
        details++
        return Ok(BookInformation(
            id, "Book", author = "", description = "", publishingHouse = "",
            wordCount = WordCount(2), lastUpdated = LocalDateTime.MIN, isComplete = true
        ))
    }
}

private class BatchSource : CacheSource(), BatchCacheDataSource {
    lateinit var batch: Flow<Result<ChapterContent, WebRequestError>>
    var requests = 0

    override fun getChapterContentsForCache(
        bookVolumes: BookVolumes
    ): Flow<Result<ChapterContent, WebRequestError>> {
        check(bookVolumes == volumes)
        requests++
        return batch
    }
}

internal suspend fun verifyBatchCache(context: Context, scenario: String) = withTimeout(15_000L) {
    val access = EntryPointAccessors.fromApplication(context, BatchCacheAccess::class.java)
    val sources = access.sources()
    if (scenario == "registration") {
        verifySourceRegistration(context, sources)
        return@withTimeout
    }
    val cache = access.cacheBook()
    val local = access.localBooks()
    val source = BatchSource()
    val book = source.book
    val (first, second) = source.chapters
    val scope = HostPluginScope()
    val item = WebDataSourceItem(source.id, "Batch", "Fixture")
    try {
        check(sources.scoped(scope).registerWebDataSource(source, item).isOk)
        check(sources.getWebDataSource().id != source.id)
        when (scenario) {
            "refresh" -> {
                local.updateChapterContent(first.copy(title = "Old"))
                val progress = mutableListOf<Float>()
                source.batch = flow {
                    emit(Ok(second))
                    check(local.getChapterContent(second.id) == second)
                    emit(Ok(first))
                }
                check(cache.run(book) { progress.add(it) }.isOk)
                check(progress == listOf(1f / 3, 2f / 3))
                check(source.requests == 1 && source.singles.isEmpty() && source.details == 1)
                check(local.getBookVolumes(book) == source.volumes)
                check(local.getBookInformation(book)?.title == "Book")
                check(local.getChapterContent(first.id) == first)

                sources.unregisterWebDataSource(source.id)
                val singleSource = CacheSource()
                check(sources.scoped(scope).registerWebDataSource(singleSource, item).isOk)
                check(cache.run(book) {}.isOk)
                check(singleSource.singles == listOf(first.id, second.id))
                check(singleSource.details == 1)
                check(source.requests == 1 && source.singles.isEmpty())
            }

            "invalid" -> {
                val foreign = Identifier.Chapter("other.source", "1")
                val extra = source.id.child(Identifier::Chapter, "extra")
                val cause = IOException("fixture")
                val invalid = listOf(
                    Err(WebRequestError("Failure", "Failed", cause)),
                    Ok(first.copy(title = "Repeated")),
                    Ok(second.copy(id = extra)),
                    Ok(second.copy(id = foreign)),
                    Ok(second.copy(prevChapter = foreign)),
                    Ok(second.copy(nextChapter = foreign))
                )
                for (bad in invalid) {
                    source.batch = flowOf(Ok(first), bad, Ok(second))
                    val error = cache.run(book) {}.getError()
                    check(error is IOException)
                    if (bad.isErr) check(error.cause === cause)
                    check(local.getChapterContent(first.id) == first)
                    check(listOf(extra, foreign, second.id).none { local.isChapterContentExists(it) })
                }
                source.batch = flowOf(Ok(first))
                check(cache.run(book) {}.isErr)
                check(source.details == 0 && source.singles.isEmpty())
                check(source.requests == invalid.size + 1)
            }

            "cancel" -> coroutineScope {
                for (deactivate in listOf(false, true)) {
                    val started = CompletableDeferred<Unit>()
                    val stopped = CompletableDeferred<Unit>()
                    source.batch = flow {
                        try {
                            emit(Ok(first))
                            started.complete(Unit)
                            awaitCancellation()
                        } finally {
                            stopped.complete(Unit)
                        }
                    }
                    val task = async { cache.run(book) {} }
                    started.await()
                    if (deactivate) scope.deactivate() else task.cancel()
                    task.join()
                    check(task.isCancelled && stopped.isCompleted)
                    check(local.getChapterContent(first.id) == first)
                    check(!local.isChapterContentExists(second.id))
                }
                check(cache.run(book) {}.isErr)
                check(source.requests == 2 && source.details == 0 && source.singles.isEmpty())
            }

            "manual", "automatic" -> {
                source.batch = flowOf(Ok(second), Ok(first))
                val states = access.downloads().enqueue(
                    BookDownloadRequest.Cache(book), userInitiated = scenario == "manual"
                )
                check(states.get()?.last() == BookDownloadState.SUCCEEDED)
                check(source.requests == 1 && source.singles.isEmpty() && source.details == 1)
                check(source.chapters.all { local.getChapterContent(it.id) == it })
            }

            else -> error("Unknown cache scenario: $scenario")
        }
    } finally {
        scope.close()
    }
    check(cache.run(book) {}.isErr)
}

private fun verifySourceRegistration(context: Context, sources: WebBookDataSourceManager) {
    val manager = WebBookDataSourceManager(
        LightNovelReaderDatabase.getInstance(context), sources.userDataRepository
    )
    val scope = HostPluginScope()
    val scoped = manager.scoped(scope)
    val item = WebDataSourceItem(BenchmarkFixtureReceiver.SOURCE, "Batch", "Fixture")
    val source = object : WebBookDataSource by EmptyWebDataSource {
        override val id = item.id
    }
    val invalid = object : WebBookDataSource by source {
        override val permits = 0
    }
    try {
        val mismatch = manager.registerWebDataSource(source, item.copy(id = EmptyWebDataSource.id))
        check(mismatch.getError() is IllegalArgumentException)
        check(manager.webDataSourceItems.isEmpty())

        // 在注册项已写入后触发调度器初始化失败，随后应能重新注册同一 ID。
        check(scoped.registerWebDataSource(invalid, item).getError() is IllegalArgumentException)
        check(manager.webDataSourceItems.isEmpty() && scope.isActive)

        val cancellation = CancellationException("Cancelled during registration")
        val cancelled = object : WebBookDataSource by source {
            private val job = Job().apply { cancel(cancellation) }
            override fun onLoad() = job.ensureActive()
        }
        val failure = runCatching { scoped.registerWebDataSource(cancelled, item) }.exceptionOrNull()
        check(failure === cancellation)
        check(manager.webDataSourceItems.isEmpty() && manager.getWebDataSource() !== cancelled)

        check(scoped.registerWebDataSource(source, item).isOk)
        check(manager.getWebDataSource() === source)
        check(manager.registerWebDataSource(invalid, item).getError() is IllegalStateException)
        check(manager.webDataSourceItems.single() == item && manager.getWebDataSource() === source)
    } finally {
        scope.close()
    }
    check(scoped.registerWebDataSource(source, item).getError() is IllegalStateException)
    check(manager.webDataSourceItems.isEmpty())
}
