package indi.dmzz_yyhyy.lightnovelreader.ui.book.detail

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.github.michaelbull.result.onOk
import dagger.hilt.android.lifecycle.HiltViewModel
import indi.dmzz_yyhyy.lightnovelreader.data.book.BookRepository
import indi.dmzz_yyhyy.lightnovelreader.data.bookshelf.BookshelfRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadProgressRepository
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadType
import indi.dmzz_yyhyy.lightnovelreader.data.tag.HostTagManager
import indi.dmzz_yyhyy.lightnovelreader.data.work.ExportBookToEPUBWork
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.web.WebDataSourcePriority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val bookRepository: BookRepository,
    private val bookshelfRepository: BookshelfRepository,
    private val downloadProgressRepository: DownloadProgressRepository,
    private val workManager: WorkManager,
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

    fun cacheBook(bookId: Identifier.Book): Flow<WorkInfo?> {
        val work = bookRepository.cacheBook(bookId)
        val isCachedFlow = bookRepository.isCacheBookWorkFlow(work.id)
        viewModelScope.launch(Dispatchers.IO) {
            isCachedFlow.collect { workInfo ->
                if (workInfo?.state == WorkInfo.State.SUCCEEDED) {
                    _uiState.isCached = bookRepository.getIsBookCached(bookId)
                }
            }
        }
        return isCachedFlow
    }

    fun onClickTag(tag: Identifier.Tag) = bookRepository.progressBookTagClick(tag)


    fun exportToEpub(uri: Uri, bookId: Identifier.Book, title: String): Flow<WorkInfo?> {
        val workRequest = OneTimeWorkRequestBuilder<ExportBookToEPUBWork>()
            .setInputData(
                workDataOf(
                    "bookId" to bookId.toString(),
                    "uri" to uri.toString(),
                    "title" to title,
                    "includeImages" to exportSettings.includeImages,
                    "exportType" to exportSettings.exportType.name,
                    "selectedVolume" to Json.encodeToString(
                        ListSerializer(Identifier.Volume.Serializer),
                        exportSettings.selectedVolumeIds.toList()
                    )
                )
            )
            .build()
        workManager.enqueueUniqueWork(
            ExportBookToEPUBWork.ofId(bookId),
            ExistingWorkPolicy.KEEP,
            workRequest
        )
        return workManager.getWorkInfoByIdFlow(workRequest.id)
    }
}
