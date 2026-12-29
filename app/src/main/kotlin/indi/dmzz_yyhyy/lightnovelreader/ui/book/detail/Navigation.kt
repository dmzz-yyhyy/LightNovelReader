package indi.dmzz_yyhyy.lightnovelreader.ui.book.detail

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.result.ActivityResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.get
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.work.BookDownloadState
import indi.dmzz_yyhyy.lightnovelreader.ui.LocalNavigator
import indi.dmzz_yyhyy.lightnovelreader.ui.book.reader.imageview.ImagePreviewHost
import indi.dmzz_yyhyy.lightnovelreader.ui.book.reader.navigateToBookReaderDestination
import indi.dmzz_yyhyy.lightnovelreader.ui.dialog.navigateToAddBookToBookshelfDialog
import indi.dmzz_yyhyy.lightnovelreader.ui.dialog.navigateToMarkAllChaptersAsReadDialog
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.NavEntryScope
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.Navigator
import indi.dmzz_yyhyy.lightnovelreader.utils.LocalSnackbarHost
import indi.dmzz_yyhyy.lightnovelreader.utils.showSnackbar
import indi.dmzz_yyhyy.lightnovelreader.utils.uriLauncher
import io.nightfish.lightnovelreader.api.Route
import io.nightfish.lightnovelreader.api.identifier.Identifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@SuppressLint("LocalContextGetResourceValueCall")
fun NavEntryScope.bookDetailDestination() {
    entry<Route.Book.Detail> { entry ->
        val navigator = LocalNavigator.current
        val bookId = entry.bookId
        val viewModel = hiltViewModel<DetailViewModel>()
        val context = LocalContext.current
        val coroutineScope = rememberCoroutineScope()
        val activity = LocalActivity.current as? ComponentActivity
        val exportBookToEPUBLauncher = uriLauncher { uri ->
            (activity?.lifecycleScope ?: coroutineScope).launch {
                activity?.lifecycle?.currentStateFlow?.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                viewModel.uiState.bookInformation
                    ?.map { it.title }
                    ?.onOk { title ->
                        viewModel.exportToEpub(uri, bookId, title).andThen { states ->
                            runSuspendCatching {
                                Toast.makeText(
                                    context, context.getString(R.string.export_book_started, title),
                                    Toast.LENGTH_SHORT
                                ).show()
                                navigator.popBackStack()
                                states.collect { state ->
                                    val message = when (state) {
                                        BookDownloadState.SUCCEEDED -> R.string.export_book_success
                                        BookDownloadState.FAILED -> R.string.export_book_failed
                                        else -> return@collect
                                    }
                                    Toast.makeText(context, context.getString(message, title), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }.onErr { error ->
                            Log.e("BookDetail", "Could not export EPUB", error)
                            Toast.makeText(
                                context, context.getString(R.string.export_book_failed, title),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }?.onErr {
                        Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
                    }
            }
        }
        val snackbarHostState = LocalSnackbarHost.current

        LaunchedEffect(bookId) {
            viewModel.init(bookId)
        }
        ImagePreviewHost {
            DetailScreen(
                uiState = viewModel.uiState,
                onClickExportToEpub = { settings ->
                    viewModel.exportSettings = settings

                    viewModel.uiState.bookInformation
                        ?.map { it.title }
                        ?.onOk { title ->
                            when (settings.exportType) {
                                ExportType.BOOK -> createDataFile(
                                    context,
                                    title,
                                    exportBookToEPUBLauncher
                                )

                                ExportType.VOLUMES -> selectDirectory(context, exportBookToEPUBLauncher)
                            }
                        }?.onErr {
                            Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
                        }
                },
                onClickBackButton = { navigator.popBackStack() },
                onClickChapter = {
                    navigator.navigateToBookReaderDestination(bookId, it)
                },
                onClickReadFromStart = {
                    viewModel.uiState.bookVolumes
                        ?.map {
                            it.volumes.firstOrNull()?.chapters?.firstOrNull()?.id
                        }?.onOk { id ->
                            id?.let {
                                navigator.navigateToBookReaderDestination(bookId, it)
                            }
                        }?.onErr {
                            Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
                        }
                },
                onClickContinueReading = {
                    if (viewModel.uiState.userReadingData?.lastReadChapterId == null)
                        viewModel.uiState.bookVolumes
                            ?.map {
                                it.volumes.firstOrNull()?.chapters?.firstOrNull()?.id
                            }?.onOk { id ->
                                id?.let {
                                    navigator.navigateToBookReaderDestination(bookId, it)
                                }
                            }?.onErr {
                                Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
                            }
                    else {
                        navigator.navigateToBookReaderDestination(
                            bookId,
                            viewModel.uiState.userReadingData!!.lastReadChapterId!!,
                        )
                    }
                },
                cacheBook = { bookId ->
                    coroutineScope.launch {
                        viewModel.cacheBook(bookId).andThen { states ->
                            runSuspendCatching {
                                states.collect { state ->
                                    val message = when (state) {
                                        BookDownloadState.QUEUED -> {
                                            val title = viewModel.uiState.bookInformation?.get()?.title
                                                ?: return@collect
                                            context.getString(R.string.cache_book_started, title)
                                        }
                                        BookDownloadState.RUNNING -> context.getString(R.string.cache_book_running)
                                        BookDownloadState.SUCCEEDED -> context.getString(R.string.cache_book_finished)
                                        BookDownloadState.FAILED -> context.getString(R.string.cache_book_error)
                                        BookDownloadState.CANCELLED -> return@collect
                                    }
                                    showSnackbar(coroutineScope, snackbarHostState, message) { }
                                }
                            }
                        }.onErr { error ->
                            Log.e("BookDetail", "Could not cache the book", error)
                            showSnackbar(
                                coroutineScope, snackbarHostState, context.getString(R.string.cache_book_error)
                            ) { }
                        }
                    }
                },
                requestAddBookToBookshelf = navigator::navigateToAddBookToBookshelfDialog,
                onClickTag = { viewModel.onClickTag(it)?.let(navigator::navigate) },
                getTagName = { viewModel.tagManager.getName(it) },
                onClickMarkAsRead = {
                    navigator.navigateToMarkAllChaptersAsReadDialog(bookId)
                },
                onRetryBookInformation = viewModel::retryBookInformation,
                onRetryBookVolumes = viewModel::retryBookVolumes
            )
        }
    }
}

fun Navigator.navigateToBookDetailDestination(bookId: Identifier.Book) {
    navigate(Route.Book.Detail(bookId))
}

@Suppress("DuplicatedCode")
fun createDataFile(
    context: Context,
    fileName: String,
    launcher: ManagedActivityResultLauncher<Intent, ActivityResult>
) {
    val initUri = DocumentsContract.buildDocumentUri(
        "com.android.externalstorage.documents",
        "primary:Documents"
    )
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "application/epub+zip"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            putExtra(DocumentsContract.EXTRA_INITIAL_URI, initUri)
        putExtra(Intent.EXTRA_TITLE, fileName)
    }
    launcher.launch(Intent.createChooser(intent, context.getString(R.string.select_location)))
}

@Suppress("DuplicatedCode")
fun selectDirectory(
    context: Context,
    launcher: ManagedActivityResultLauncher<Intent, ActivityResult>
) {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            putExtra(DocumentsContract.EXTRA_INITIAL_URI, Intent.ACTION_OPEN_DOCUMENT)
    }
    launcher.launch(Intent.createChooser(intent, context.getString(R.string.select_location)))
}
