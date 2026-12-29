package indi.dmzz_yyhyy.lightnovelreader.ui.book.reader

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import indi.dmzz_yyhyy.lightnovelreader.ui.LocalNavigator
import indi.dmzz_yyhyy.lightnovelreader.ui.book.reader.imageview.ImagePreviewHost
import indi.dmzz_yyhyy.lightnovelreader.ui.components.ColorPickerDialog
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.readerstyle.navigateToSettingsReaderStyleDestination
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.NavEntryScope
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.Navigator
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.overlay.overlayEntry
import io.nightfish.lightnovelreader.api.Route
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.userdata.UserDataPath

fun NavEntryScope.bookReaderDestination() {
    entry<Route.Book.Reader> { route ->
        val navigator = LocalNavigator.current
        val viewModel = hiltViewModel<ReaderViewModel>()
        LaunchedEffect(route) {
            viewModel.changeBookId(route.bookId)
            viewModel.changeChapter(route.chapterId)
        }
        ImagePreviewHost {
            ReaderScreen(
                readingScreenUiState = viewModel.uiState,
                settingState = viewModel.settingState,
                onClickBackButton = { navigator.popBackStack() },
                updateTotalReadingTime = viewModel::updateTotalReadingTime,
                accumulateReadTime = viewModel::accumulateReadingTime,
                onClickPrevChapter = viewModel::prevChapter,
                onClickNextChapter = viewModel::nextChapter,
                onChangeChapter = viewModel::changeChapter,
                onReadingProgress = viewModel::updateReadingProgress,
                flushReadingProgress = viewModel::flushReadingProgress,
                onClickReaderStyleSettings = navigator::navigateToSettingsReaderStyleDestination
            )
        }
    }
    colorPickerDialog()
}

fun Navigator.navigateToBookReaderDestination(
    bookId: Identifier.Book,
    chapterId: Identifier.Chapter,
) {
    navigate(Route.Book.Reader(bookId, chapterId))
}

private fun NavEntryScope.colorPickerDialog() {
    overlayEntry<Route.Book.ColorPickerDialog> { entry ->
        val navigator = LocalNavigator.current
        val viewModel = hiltViewModel<ColorPickerDialogViewModel>()
        val selectedColor by viewModel.init(entry.colorUserDataPath)
            .collectAsStateWithLifecycle(Color.Unspecified)
        ColorPickerDialog(
            onDismissRequest = { navigator.popBackStack() },
            onConfirmation = {
                viewModel.changeBackgroundColor(it)
                navigator.popBackStack()
            },
            selectedColor = selectedColor ?: Color.Unspecified,
            colors = entry.colors.map { Color(if (it < 0) return@map Color.Unspecified else it) },
            description = stringResource(entry.target.toAppTarget().descriptionResId)
        )
    }
}

fun Navigator.navigateToColorPickerDialog(
    colorUserDataPath: UserDataPath<Color>,
    colors: List<Long>,
    target: Route.Book.ColorPickerTargetType = Route.Book.ColorPickerTargetType.BACKGROUND
) {
    navigate(Route.Book.ColorPickerDialog(colorUserDataPath, colors.toLongArray(), target))
}
