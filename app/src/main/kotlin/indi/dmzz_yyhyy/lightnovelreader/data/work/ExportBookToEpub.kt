package indi.dmzz_yyhyy.lightnovelreader.data.work

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.coroutineBinding
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.get
import com.github.michaelbull.result.mapError
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import com.github.michaelbull.result.runCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.book.BookRepository
import indi.dmzz_yyhyy.lightnovelreader.data.content.ContentComponentRepository
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceProvider
import indi.dmzz_yyhyy.lightnovelreader.ui.book.detail.ExportType
import indi.dmzz_yyhyy.lightnovelreader.utils.DefaultBookCoverRenderer
import indi.dmzz_yyhyy.lightnovelreader.utils.network.ImageDownloader
import io.nightfish.lightnovelreader.api.book.BookInformation
import io.nightfish.lightnovelreader.api.book.ChapterContent
import io.nightfish.lightnovelreader.api.book.ChapterInformation
import io.nightfish.lightnovelreader.api.book.Volume
import io.nightfish.lightnovelreader.api.error.WebRequestError
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.potatoepub.builder.ChapterBuilder
import io.nightfish.potatoepub.builder.EpubBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.withContext
import org.dom4j.Element
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.util.UUID
import javax.inject.Inject

class ExportBookToEpub @Inject constructor(
    @ApplicationContext private val context: Context,
    private val webBookDataSourceProvider: WebBookDataSourceProvider,
    private val bookRepository: BookRepository,
    private val contentComponentRepository: ContentComponentRepository
) {
    private val writing by lazy { context.getSharedPreferences("epub_jobs_writing", Context.MODE_PRIVATE) }

    fun hasStartedWriting(request: BookDownloadRequest.Export, taskId: String): Boolean =
        writing.getString(request.uniqueName, null) == taskId

    suspend fun run(
        request: BookDownloadRequest.Export,
        taskId: String,
        onProgress: (Float, String) -> Unit
    ): Result<Unit, Throwable> = withContext(Dispatchers.IO) {
        val tempDir = context.cacheDir.resolve("epub").resolve(UUID.randomUUID().toString())
        try {
            runSuspendCatching {
                if (hasStartedWriting(request, taskId)) {
                    return@runSuspendCatching Err(IOException("EPUB export was interrupted while writing its destination"))
                }
                if (!tempDir.mkdirs()) {
                    return@runSuspendCatching Err(IOException("Could not create EPUB staging directory"))
                }
                Export(request, taskId, tempDir, onProgress).run()
            }.flatten().onErr { error ->
                if (error is CancellationException) cancel(error)
            }
        } finally {
            runCatching { tempDir.deleteRecursively() }.onOk { deleted ->
                if (!deleted) Log.w(TAG, "Could not remove EPUB staging directory $tempDir")
            }.onErr { error ->
                Log.w(TAG, "Could not remove EPUB staging directory $tempDir", error)
            }
        }
    }

    private inner class Export(
        private val request: BookDownloadRequest.Export,
        private val taskId: String,
        private val tempDir: File,
        private val onProgress: (Float, String) -> Unit
    ) {
        private val tasks = mutableListOf<ImageDownloader.Task>()

        suspend fun run(): Result<Unit, Throwable> = coroutineBinding {
            val book = bookRepository.getBookInformationFlow(request.bookId)
                .readLast("No book information for ${request.bookId}").bind()
            val allVolumes = bookRepository.getBookVolumesFlow(request.bookId)
                .readLast("No book volumes for ${request.bookId}").bind().volumes
            val volumes = when (request.exportType) {
                ExportType.BOOK -> allVolumes
                ExportType.VOLUMES -> allVolumes.filter { it.volumeId in request.selectedVolumes }
            }
            if (request.exportType == ExportType.VOLUMES && volumes.isEmpty()) {
                Err(IOException("No selected volumes were found")).bind()
            }

            val totalChapters = volumes.sumOf { it.chapters.size }
            var processedChapters = 0
            val bookContent = mutableMapOf<Identifier.Chapter, ChapterContent>()
            for (volume in volumes) {
                for (chapter in volume.chapters) {
                    bookContent[chapter.id] = bookRepository.getChapterContentFlow(
                        chapterId = chapter.id,
                        bookId = request.bookId
                    ).readLast("No content for chapter ${chapter.id}").bind()
                    processedChapters++
                    val stage = context.getString(
                        R.string.epub_export_notification_stage_chapters,
                        processedChapters,
                        totalChapters
                    )
                    onProgress(
                        processedChapters.toFloat() / totalChapters * 0.5f,
                        "$stage ${volume.volumeTitle} / ${chapter.title}"
                    )
                }
            }

            val volumeContents = volumes.map { volume ->
                val chapters = volume.chapters.map { chapter ->
                    val content = bookContent[chapter.id]
                        ?: Err(IOException("No content for chapter ${chapter.id}")).bind()
                    chapter to content
                }
                volume to chapters
            }
            val cover = prepareCover(book).bind()
            val books = when (request.exportType) {
                ExportType.BOOK -> mapOf(book.title to buildEpub(book, book.title).apply {
                    for ((volume, chapters) in volumeContents) {
                        if (chapters.isEmpty()) {
                            Err(IOException("No chapters found for volume ${volume.volumeId}")).bind()
                        }
                        chapter {
                            title(volume.volumeTitle)
                            for ((chapter, content) in chapters) {
                                chapter { packChapter(chapter, content, this@apply) }
                            }
                        }
                    }
                    cover(cover)
                })

                ExportType.VOLUMES -> {
                    val epubs = linkedMapOf<String, EpubBuilder>()
                    for ((volume, chapters) in volumeContents) {
                        val volumeCover = if (volume == allVolumes.firstOrNull()) {
                            cover
                        } else {
                            prepareVolumeCover(volume, bookContent) ?: cover
                        }
                        epubs[volume.volumeTitle] = buildEpub(book, volume.volumeTitle).apply {
                            cover(volumeCover)
                            for ((chapter, content) in chapters) {
                                chapter { packChapter(chapter, content, this@apply) }
                            }
                        }
                    }
                    epubs
                }
            }
            ImageDownloader(context, tasks) { current, total ->
                onProgress(
                    0.5f + current.toFloat() / total * 0.4f,
                    context.getString(R.string.epub_export_notification_stage_images, current, total)
                )
            }.run().bind()

            val folder = if (request.exportType == ExportType.VOLUMES) {
                DocumentFile.fromTreeUri(context, request.uri)
                    ?: Err(IOException("Invalid EPUB destination directory")).bind()
            } else null

            for ((index, entry) in books.entries.withIndex()) {
                currentCoroutineContext().ensureActive()
                val staged = tempDir.resolve("epub")
                entry.value.build().save(staged)
                if (index == 0) {
                    currentCoroutineContext().ensureActive()
                    writing.edit(commit = true) { putString(request.uniqueName, taskId) }
                }
                currentCoroutineContext().ensureActive()
                val target = if (folder == null) request.uri else {
                    folder.createFile("application/epub+zip", "${book.title} ${entry.key}.epub")?.uri
                        ?: Err(IOException("Could not create the EPUB file")).bind()
                }
                saveEpub(staged, target, index, books.size).bind()
            }
        }

        private suspend fun <T> Flow<Result<T, WebRequestError>>.readLast(missing: String): Result<T, Throwable> =
            lastOrNull()?.mapError { error ->
                error.throwable as? CancellationException ?: IOException(error.message, error.throwable)
            } ?: Err(IOException(missing))

        private fun buildEpub(book: BookInformation, epubTitle: String) = EpubBuilder().apply {
            title = epubTitle
            modifier = LocalDateTime.now()
            creator = book.author
            description = book.description
            publisher = book.publishingHouse
        }

        private fun prepareCover(book: BookInformation): Result<File, IOException> {
            val file = tempDir.resolve("cover.jpg")
            if (book.coverUri == Uri.EMPTY) {
                if (!DefaultBookCoverRenderer.writeTo(context, file, book.title)) {
                    return Err(IOException("Could not encode the EPUB cover"))
                }
            } else {
                tasks.add(ImageDownloader.Task(file, book.coverUri))
            }
            return Ok(file)
        }

        private suspend fun prepareVolumeCover(
            volume: Volume,
            bookContent: MutableMap<Identifier.Chapter, ChapterContent>
        ): File? {
            val uri = runSuspendCatching {
                webBookDataSourceProvider.value.getCoverUriInVolume(
                    request.bookId, volume, bookContent, context
                )
            }.onErr { error ->
                Log.w(TAG, "Could not find cover for volume ${volume.volumeId}", error)
            }.get() ?: return null
            val file = tempDir.resolve("${uri.hashCode()}.jpg")
            tasks.add(ImageDownloader.Task(file, uri))
            return file
        }

        private suspend fun saveEpub(staged: File, target: Uri, index: Int, volumeCount: Int): Result<Unit, IOException> {
            val coroutineContext = currentCoroutineContext()
            val fileSize = staged.length()
            val stage = context.getString(R.string.epub_export_notification_stage_save)
            val output = context.contentResolver.openOutputStream(target, "wt")
                ?: return Err(IOException("Could not open the EPUB file for writing"))
            output.use { stream ->
                staged.inputStream().use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    var bytesWritten = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        stream.write(buffer, 0, size)
                        bytesWritten += size
                        val fraction = if (fileSize > 0) bytesWritten.toFloat() / fileSize else 0f
                        val progress = 0.9f + (index + fraction) / volumeCount * 0.1f
                        onProgress(progress.coerceAtMost(0.99f), stage)
                    }
                }
            }
            return Ok(Unit)
        }

        private fun ChapterBuilder.packChapter(
            chapter: ChapterInformation,
            chapterContent: ChapterContent,
            epubBuilder: EpubBuilder
        ) {
            title(chapter.title)
            content {
                contentComponentRepository.forEachComponent(chapterContent.content) {
                    bodyElement.add(
                        it.toHtmlElement(context).also { element ->
                            element.parseSrc(tempDir, tasks, epubBuilder)
                        }
                    )
                }
            }
        }

        private fun Element.parseSrc(
            tempDir: File,
            tasks: MutableList<ImageDownloader.Task>,
            epubBuilder: EpubBuilder
        ) {
            val src = this.attributes().firstOrNull { it.name == "src" }
            val uri = src?.value?.toUri()
            if (src != null && uri != null) {
                val id = src.value.hashCode()
                val image = tempDir.resolve("image_$id.jpg")
                tasks.add(ImageDownloader.Task(image, uri))
                src.value = "image/image_$id.jpg"
                epubBuilder.imgRes(
                    href = src.value,
                    id = id.toString(),
                    file = image
                )
            }
            this.elements().forEach {
                it.parseSrc(tempDir, tasks, epubBuilder)
            }
        }
    }

    private companion object {
        const val TAG = "ExportEPUB"
    }
}
