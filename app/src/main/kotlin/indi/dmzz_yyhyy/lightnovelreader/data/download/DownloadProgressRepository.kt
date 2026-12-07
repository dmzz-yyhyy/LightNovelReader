package indi.dmzz_yyhyy.lightnovelreader.data.download

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import indi.dmzz_yyhyy.lightnovelreader.data.book.BookRepository
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.userdata.CompletedDownload
import io.nightfish.lightnovelreader.api.userdata.UserDataPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadProgressRepository @Inject constructor(
    userDataRepository: UserDataRepository,
    val bookRepository: BookRepository
) {
    private val coroutineScope = CoroutineScope(Dispatchers.IO)
    private val completedBookListUserData =
        userDataRepository.userData(UserDataPath.CompletedDownloadBookList)
    private val _downloadItemList = mutableStateListOf<DownloadItem>()
    val downloadItemIdList: List<DownloadItem> get() = _downloadItemList.toList()

    init {
        coroutineScope.launch {
            val completedBookList = completedBookListUserData.getOrDefault(emptyList())
            synchronized(this@DownloadProgressRepository) {
                for (record in completedBookList) {
                    val type = DownloadType.valueOf(record.type)
                    if (_downloadItemList.none { it.type == type && it.bookId == record.bookId }) {
                        _downloadItemList.add(
                            MutableDownloadItem(type, record.bookId, bookRepository.getBookInformationFlow(record.bookId))
                                .apply { progress = 1f }
                        )
                    }
                }
            }
        }
    }

    @Synchronized
    fun trackDownload(type: DownloadType, bookId: Identifier.Book): MutableDownloadItem {
        val existing = _downloadItemList.firstOrNull { it.type == type && it.bookId == bookId }
        if (existing is MutableDownloadItem && existing.progress in 0f..<1f) return existing

        val item = MutableDownloadItem(type, bookId, bookRepository.getBookInformationFlow(bookId))
        _downloadItemList.removeAll { it.type == type && it.bookId == bookId }
        _downloadItemList.add(item)
        coroutineScope.launch {
            val terminalProgress = snapshotFlow { item.progress }.first { it >= 1f || it < 0f }
            if (terminalProgress >= 1f) {
                completedBookListUserData.update(
                    updater = { downloads ->
                        val record = CompletedDownload(item.type.name, item.bookId)
                        downloads.filterNot { it == record } + record
                    },
                    default = emptyList()
                )
            }
        }
        return item
    }

    @Synchronized
    fun removeExportItem(downloadItem: DownloadItem) {
        if (downloadItem is MutableDownloadItem && downloadItem.progress < 1f) {
            downloadItem.progress = -1f
        }
        _downloadItemList.removeAll { it === downloadItem }
    }

    @Synchronized
    fun clearCompleted() {
        _downloadItemList.removeIf { it.progress >= 1 }
        coroutineScope.launch {
            completedBookListUserData.set(emptyList())
        }
    }
}
