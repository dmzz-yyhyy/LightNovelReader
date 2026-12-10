package indi.dmzz_yyhyy.lightnovelreader.ui.book.detail

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onOk
import dagger.hilt.android.lifecycle.HiltViewModel
import indi.dmzz_yyhyy.lightnovelreader.data.book.BookRepository
import indi.dmzz_yyhyy.lightnovelreader.data.bookshelf.BookshelfRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadProgressRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadType
import indi.dmzz_yyhyy.lightnovelreader.data.tag.HostTagManager
import indi.dmzz_yyhyy.lightnovelreader.data.work.BookDownloadRequest
import indi.dmzz_yyhyy.lightnovelreader.data.work.BookDownloadScheduler
import indi.dmzz_yyhyy.lightnovelreader.data.work.BookDownloadState
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.web.WebDataSourcePriority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val bookRepository: BookRepository,
    private val bookshelfRepository: BookshelfRepository,
    private val downloadProgressRepository: DownloadProgressRepository,
    private val bookDownloads: BookDownloadScheduler,
    val tagManager: HostTagManager
) : ViewModel() {
    private val _uiState = MutableDetailUiState()
    var exportSettings = ExportSettings()
    val uiState: DetailUiState = _uiState

    var isInitialized by mutableStateOf(false)
        private set
    private var bookId: Identifier.Book? = null
    private var bookInformationJob: Job? = null
    private var bookVolumesJob: Job? = null

    fun init(bookId: Identifier.Book) {
        Log.d("DetailViewModel", "Init bookId = $bookId")
        if (isInitialized) return
        isInitialized = true
        this.bookId = bookId
        requestBookInformation(bookId)
        requestBookVolumes(bookId)
        viewModelScope.launch(Dispatchers.IO) {
            bookRepository.getUserReadingDataFlow(bookId).collect {
                _uiState.userReadingData = it
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.isCached = bookRepository.getIsBookCached(bookId)
        }
        viewModelScope.launch(Dispatchers.IO) {
            bookshelfRepository.getBookshelfBookMetadataFlow(bookId).collect {
                _uiState.isInBookshelf = it != null
            }
        }
        viewModelScope.launch {
            snapshotFlow { downloadProgressRepository.downloadItemIdList }.collect {
                _uiState.downloadItem =
                    downloadProgressRepository.downloadItemIdList.findLast { it.bookId == bookId && it.type == DownloadType.CACHE }
            }
        }
    }

    fun retryBookInformation() {
        bookId?.let(::requestBookInformation)
    }

    fun retryBookVolumes() {
        bookId?.let(::requestBookVolumes)
    }

    private fun requestBookInformation(bookId: Identifier.Book) {
        bookInformationJob?.cancel()
        _uiState.bookInformation = null
        bookInformationJob = viewModelScope.launch(Dispatchers.IO) {
            bookRepository.getBookInformationFlow(bookId, WebDataSourcePriority.High)
                .collect { result ->
                    result.onOk {
                        val bookshelfBookMetadata =
                            bookshelfRepository.getBookshelfBookMetadata(bookId) ?: return@onOk
                        bookshelfBookMetadata.bookShelfIds.forEach { bookshelfId ->
                            bookshelfRepository.deleteBookFromBookshelfUpdatedBookIds(
                                bookshelfId,
                                bookId
                            )
                        }
                        bookshelfRepository.updateBookshelfBookMetadataLastUpdateTime(
                            bookId,
                            it.lastUpdated
                        )
                    }
                    _uiState.bookInformation = result
                }
        }
    }

    private fun requestBookVolumes(bookId: Identifier.Book) {
        bookVolumesJob?.cancel()
        _uiState.bookVolumes = null
        bookVolumesJob = viewModelScope.launch(Dispatchers.IO) {
            bookRepository.getBookVolumesFlow(bookId, WebDataSourcePriority.High).collect {
                _uiState.bookVolumes = it
            }
        }
    }

    suspend fun cacheBook(bookId: Identifier.Book): Result<Flow<BookDownloadState>, Throwable> =
        bookDownloads.enqueue(BookDownloadRequest.Cache(bookId)).map { states ->
            states.onEach { state ->
                if (state == BookDownloadState.SUCCEEDED) {
                    _uiState.isCached = bookRepository.getIsBookCached(bookId)
                }
            }
        }

    fun onClickTag(tag: Identifier.Tag) = bookRepository.progressBookTagClick(tag)

    suspend fun exportToEpub(
        uri: Uri,
        bookId: Identifier.Book,
        title: String
    ): Result<Flow<BookDownloadState>, Throwable> = bookDownloads.enqueue(
        BookDownloadRequest.Export(
            bookId = bookId,
            uri = uri,
            title = title,
            includeImages = exportSettings.includeImages,
            exportType = exportSettings.exportType,
            selectedVolumes = exportSettings.selectedVolumeIds.toList()
        )
    )
}
