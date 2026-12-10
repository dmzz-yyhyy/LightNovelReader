package indi.dmzz_yyhyy.lightnovelreader.data.work

import android.net.Uri
import android.os.PersistableBundle
import androidx.core.net.toUri
import androidx.work.Data
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.binding
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.map
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadType
import indi.dmzz_yyhyy.lightnovelreader.ui.book.detail.ExportType
import io.nightfish.lightnovelreader.api.identifier.Identifier
import kotlinx.serialization.json.Json

sealed interface BookDownloadRequest {
    val bookId: Identifier.Book
    val type: DownloadType
    val stringInput: Map<String, String>

    val uniqueName: String
        get() = when (type) {
            DownloadType.CACHE -> CacheBookWork.ofId(bookId)
            DownloadType.EPUB_EXPORT -> ExportBookToEPUBWork.ofId(bookId)
        }

    fun workRequest(): OneTimeWorkRequest {
        val builder = when (this) {
            is Cache -> OneTimeWorkRequestBuilder<CacheBookWork>()
            is Export -> OneTimeWorkRequestBuilder<ExportBookToEPUBWork>()
        }
        val data = Data.Builder()
        stringInput.forEach { (key, value) -> data.putString(key, value) }
        if (this is Export) data.putBoolean(INCLUDE_IMAGES, includeImages)
        return builder.setInputData(data.build()).build()
    }

    fun jobExtras(): PersistableBundle = PersistableBundle().apply {
        stringInput.forEach { (key, value) -> putString(key, value) }
        if (this@BookDownloadRequest is Export) putBoolean(INCLUDE_IMAGES, includeImages)
    }

    data class Cache(override val bookId: Identifier.Book) : BookDownloadRequest {
        override val type get() = DownloadType.CACHE
        override val stringInput get() = mapOf(BOOK_ID to bookId.toString())
    }

    data class Export(
        override val bookId: Identifier.Book,
        val uri: Uri,
        val title: String,
        val includeImages: Boolean,
        val exportType: ExportType,
        val selectedVolumes: List<Identifier.Volume>
    ) : BookDownloadRequest {
        override val type get() = DownloadType.EPUB_EXPORT
        override val stringInput
            get() = mapOf(
                BOOK_ID to bookId.toString(),
                URI to uri.toString(),
                TITLE to title,
                EXPORT_TYPE to exportType.name,
                SELECTED_VOLUME to Json.encodeToString(selectedVolumes)
            )
    }

    companion object {
        private const val BOOK_ID = "bookId"
        private const val URI = "uri"
        private const val TITLE = "title"
        private const val INCLUDE_IMAGES = "includeImages"
        private const val EXPORT_TYPE = "exportType"
        private const val SELECTED_VOLUME = "selectedVolume"

        fun readCache(data: Data): Result<Cache, Throwable> = readBookId(data::getString).map(::Cache)

        fun readExport(data: Data): Result<Export, Throwable> =
            readExport(data::getString, data.getBoolean(INCLUDE_IMAGES, true))

        fun read(
            type: DownloadType,
            string: (String) -> String?,
            boolean: (String, Boolean) -> Boolean
        ): Result<BookDownloadRequest, Throwable> = when (type) {
            DownloadType.CACHE -> readBookId(string).map(::Cache)
            DownloadType.EPUB_EXPORT -> readExport(string, boolean(INCLUDE_IMAGES, true))
        }

        private fun readBookId(string: (String) -> String?): Result<Identifier.Book, Throwable> = runSuspendCatching {
            val id = string(BOOK_ID)
                ?: return Err(IllegalArgumentException("Missing book ID in download request"))
            Identifier.parseAs<Identifier.Book>(id)
        }

        private fun readExport(
            string: (String) -> String?,
            includeImages: Boolean
        ): Result<Export, Throwable> = runSuspendCatching {
            binding {
                val id = readBookId(string).bind()
                val uri = string(URI)?.toUri()
                    ?: Err(IllegalArgumentException("Missing EPUB destination URI")).bind()
                val type = ExportType.entries.find { it.name == string(EXPORT_TYPE) }
                    ?: Err(IllegalArgumentException("Missing or invalid EPUB export type")).bind()
                Export(
                    bookId = id,
                    uri = uri,
                    title = string(TITLE).orEmpty(),
                    includeImages = includeImages,
                    exportType = type,
                    selectedVolumes = string(SELECTED_VOLUME)?.let { Json.decodeFromString(it) }
                        ?: emptyList()
                )
            }
        }.flatten()
    }
}
