package indi.dmzz_yyhyy.lightnovelreader.ui.book.detail

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.github.michaelbull.result.getOr
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import com.valentinilk.shimmer.shimmer
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.book.get
import indi.dmzz_yyhyy.lightnovelreader.data.download.DownloadItem
import indi.dmzz_yyhyy.lightnovelreader.ui.LocalNavigator
import indi.dmzz_yyhyy.lightnovelreader.ui.components.Cover
import indi.dmzz_yyhyy.lightnovelreader.ui.components.ErrorPage
import indi.dmzz_yyhyy.lightnovelreader.ui.components.LnrSnackbar
import indi.dmzz_yyhyy.lightnovelreader.ui.components.Loading
import indi.dmzz_yyhyy.lightnovelreader.ui.components.SwitchChip
import indi.dmzz_yyhyy.lightnovelreader.ui.components.rememberLoadingSkeletonShimmer
import indi.dmzz_yyhyy.lightnovelreader.ui.home.bookshelf.home.BookStatusIcon
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.textformatting.rules.navigateToSettingsTextFormattingRulesDestination
import indi.dmzz_yyhyy.lightnovelreader.utils.DefaultBookCoverRenderer
import indi.dmzz_yyhyy.lightnovelreader.utils.LocalClaimSnackbarHost
import indi.dmzz_yyhyy.lightnovelreader.utils.LocalSnackbarHost
import indi.dmzz_yyhyy.lightnovelreader.utils.fadeInOnce
import indi.dmzz_yyhyy.lightnovelreader.utils.fadingEdge
import indi.dmzz_yyhyy.lightnovelreader.utils.formatDate
import io.nightfish.lightnovelreader.api.book.BookInformation
import io.nightfish.lightnovelreader.api.book.ChapterInformation
import io.nightfish.lightnovelreader.api.book.Volume
import io.nightfish.lightnovelreader.api.error.WebRequestError
import io.nightfish.lightnovelreader.api.identifier.Identifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    uiState: DetailUiState,
    onClickExportToEpub: (ExportSettings) -> Unit,
    onClickBackButton: () -> Unit,
    onClickChapter: (Identifier.Chapter) -> Unit,
    onClickReadFromStart: () -> Unit,
    onClickContinueReading: () -> Unit,
    cacheBook: (Identifier.Book) -> Unit,
    requestAddBookToBookshelf: (Identifier.Book) -> Unit,
    onClickTag: (Identifier.Tag) -> Unit,
    getTagName: @Composable (Identifier.Tag) -> String,
    onClickCover: (Uri) -> Unit,
    onClickMarkAsRead: () -> Unit,
    onRetryBookInformation: () -> Unit,
    onRetryBookVolumes: () -> Unit
) {
    val navigator = LocalNavigator.current
    val snackbarHostState = LocalSnackbarHost.current
    val context = LocalContext.current

    val exportBottomSheetState =
        rememberBottomSheetState(initialValue = SheetValue.PartiallyExpanded)
    val infoBottomSheetState = rememberBottomSheetState(initialValue = SheetValue.Expanded)

    var showExportBottomSheet by remember { mutableStateOf(false) }
    var showInfoBottomSheet by remember { mutableStateOf(false) }
    var exportSettings by remember { mutableStateOf(ExportSettings()) }
    var isBookInformationRetryEnabled by remember { mutableStateOf(true) }
    var isBookVolumesRetryEnabled by remember { mutableStateOf(true) }

    val lazyListState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(lazyListState)
    val volumesEmpty = uiState.bookVolumes == null || uiState.bookVolumes?.isErr == true

    val isCollapsed by remember {
        derivedStateOf { lazyListState.firstVisibleItemIndex > 0 }
    }

    val claim = LocalClaimSnackbarHost.current

    DisposableEffect(Unit) {
        claim(true)
        onDispose { claim(false) }
    }

    val lastReadId = uiState.userReadingData?.lastReadChapterId
    val isStartReading = lastReadId == null
    val fabTextRes = if (isStartReading) R.string.start_reading else R.string.continue_reading
    val volumes = uiState.bookVolumes?.getOr(null)?.volumes.orEmpty()
    val lastVolume = remember(volumes, lastReadId) {
        lastReadId?.let { id -> volumes.firstOrNull { volume -> volume.chapters.any { it.id == id } } }
    }
    var locateRequested by remember { mutableStateOf(false) }
    val fabVisible by remember(volumesEmpty, lastVolume, lazyListState) {
        derivedStateOf {
            !volumesEmpty && (lastVolume != null || lazyListState.canScrollForward) &&
                (!lazyListState.isScrollInProgress || lazyListState.lastScrolledBackward)
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                val targetBottomPad = if (fabVisible) 90.dp else 32.dp
                val snackbarBottomPad by animateDpAsState(
                    targetValue = targetBottomPad,
                    animationSpec = tween(250, easing = FastOutSlowInEasing),
                    label = "snackbarBottomPad"
                )

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = snackbarBottomPad)
                ) { data ->
                    LnrSnackbar(data)
                }

                AnimatedVisibility(
                    modifier = Modifier.align(Alignment.BottomEnd),
                    visible = fabVisible,
                    enter = slideInVertically(tween(250)) { it / 4 } + fadeIn(tween(200)),
                    exit = slideOutVertically(tween(200)) { it / 4 } + fadeOut(tween(150))
                ) {
                    Row(
                        modifier = Modifier.padding(end = 28.dp, bottom = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (lastVolume != null) {
                            SmallFloatingActionButton(
                                onClick = { locateRequested = true },
                                shape = CircleShape,
                                elevation = FloatingActionButtonDefaults.elevation()
                            ) {
                                Icon(painterResource(R.drawable.my_location), stringResource(R.string.last_read))
                            }
                        }
                        ExtendedFloatingActionButton(
                            onClick = {
                                if (isStartReading) onClickReadFromStart() else onClickContinueReading()
                            },
                            icon = { Icon(painterResource(R.drawable.filled_menu_book_24px), null) },
                            text = { Text(stringResource(fabTextRes)) }
                        )
                    }
                }
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TopBar(
                title = uiState.bookInformation?.map { it.title }?.getOrElse { "" } ?: "",
                readingProgress = uiState.userReadingData?.readingProgress ?: 0f,
                volumesEmpty = volumesEmpty,
                onClickBackButton = onClickBackButton,
                onClickExport = { showExportBottomSheet = true },
                onClickTextFormatting = {
                    uiState.bookInformation?.onOk {
                        navigator.navigateToSettingsTextFormattingRulesDestination(
                            it.id
                        )
                    }?.onErr {
                        Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
                    }
                },
                onClickMarkAsRead = onClickMarkAsRead,
                scrollBehavior = scrollBehavior,
                isCollapsed = isCollapsed
            )

            Crossfade(
                targetState = uiState.bookInformation,
                animationSpec = tween(300),
                label = "DetailScreenCrossfade"
            ) { result ->
                result?.onOk {
                    DetailContent(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colorScheme.surface),
                        uiState = uiState,
                        bookInformation = it,
                        onClickChapter = onClickChapter,
                        lazyListState = lazyListState,
                        lastVolume = lastVolume,
                        locateRequested = locateRequested,
                        onLocated = { locateRequested = false },
                        cacheBook = cacheBook,
                        requestAddBookToBookshelf = requestAddBookToBookshelf,
                        onClickTag = onClickTag,
                        getTagName = getTagName,
                        onClickCover = onClickCover,
                        onClickShowInfo = { showInfoBottomSheet = true },
                        onRetryBookVolumes = onRetryBookVolumes,
                        isBookVolumesRetryEnabled = isBookVolumesRetryEnabled
                    )
                }?.onErr {
                    DetailContentSkeleton(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colorScheme.surface),
                        webRequestError = it,
                        onRetry = onRetryBookInformation,
                        isRetryEnabled = isBookInformationRetryEnabled
                    )
                } ?: DetailContentSkeleton(
                    Modifier
                        .fillMaxSize()
                        .background(colorScheme.surface)
                )
            }
        }


        if (showExportBottomSheet) {
            uiState.bookVolumes?.onOk { bookVolumes ->
                ExportBottomSheet(
                    sheetState = exportBottomSheetState,
                    bookVolumes = bookVolumes,
                    settings = exportSettings,
                    onSettingsChange = { exportSettings = it },
                    onDismissRequest = { showExportBottomSheet = false },
                    onClickExport = onClickExportToEpub
                )
            }
        }
        AnimatedVisibility(visible = showInfoBottomSheet) {
            uiState.bookInformation?.onOk { bookInformation ->
                BookInfoBottomSheet(
                    bookInformation = bookInformation,
                    getTagName = getTagName,
                    bookVolumes = uiState.bookVolumes?.getOr(null),
                    sheetState = infoBottomSheetState,
                    onDismissRequest = { showInfoBottomSheet = false }
                )
            }
        }
    }
}


@Composable
private fun DetailContentSkeleton(
    modifier: Modifier = Modifier,
    webRequestError: WebRequestError? = null,
    onRetry: () -> Unit = {},
    isRetryEnabled: Boolean = true
) {
    val cornerShape = RoundedCornerShape(6.dp)
    val cornerShapeLarge = RoundedCornerShape(8.dp)
    val baseColor = colorScheme.surfaceContainerLow
    val shimmer = rememberLoadingSkeletonShimmer()

    Box(modifier = modifier) {
        Column(
            modifier = if (webRequestError == null) Modifier.shimmer(shimmer) else Modifier,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Top),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(188.dp)
                    .padding(horizontal = itemHorizontalPadding, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 122.dp, height = 178.dp)
                        .clip(cornerShapeLarge)
                        .background(baseColor)
                )
                Column(
                    modifier = Modifier.padding(start = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.8f)
                                .height(20.dp)
                                .clip(cornerShape)
                                .background(baseColor)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                repeat(3) {
                    Box(
                        modifier = Modifier
                            .width(64.dp)
                            .height(32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(baseColor)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                repeat(3) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(90.dp)
                            .padding(vertical = itemVerticalPadding)
                            .clip(cornerShapeLarge)
                            .background(baseColor)
                    )
                }
            }

            if (webRequestError == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.4f)
                            .height(24.dp)
                            .clip(cornerShape)
                            .background(baseColor)
                    )
                    Spacer(Modifier.height(10.dp))
                    repeat(4) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(18.dp)
                                .clip(cornerShape)
                                .background(baseColor)
                        )
                    }
                }
            }
        }

        webRequestError?.let { error ->
            DetailBookInformationErrorOverlay(
                modifier = Modifier.fillMaxSize(),
                title = error.title.ifEmpty { stringResource(R.string.error_book_title) },
                message = error.message.ifEmpty { stringResource(R.string.error_book_info) },
                onRetry = onRetry,
                isRetryEnabled = isRetryEnabled
            )
        }
    }
}

@Composable
private fun DetailBookInformationErrorOverlay(
    modifier: Modifier = Modifier,
    title: String,
    message: String,
    onRetry: () -> Unit,
    isRetryEnabled: Boolean
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, colorScheme.background)
                        )
                    )
            )
            ErrorPage(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colorScheme.background)
                    .padding(vertical = 20.dp),
                title = title,
                message = message,
                onRetry = onRetry,
                isRetryEnabled = isRetryEnabled
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(colorScheme.background, Color.Transparent)
                        )
                    )
            )
        }
    }
}

private val itemHorizontalPadding = 18.dp
private val itemVerticalPadding = 8.dp

@Composable
private fun DetailContent(
    modifier: Modifier = Modifier,
    uiState: DetailUiState,
    bookInformation: BookInformation,
    lazyListState: LazyListState,
    lastVolume: Volume?,
    locateRequested: Boolean,
    onLocated: () -> Unit,
    onClickChapter: (Identifier.Chapter) -> Unit,
    cacheBook: (Identifier.Book) -> Unit,
    requestAddBookToBookshelf: (Identifier.Book) -> Unit,
    onClickTag: (Identifier.Tag) -> Unit,
    getTagName: @Composable (Identifier.Tag) -> String,
    onClickCover: (Uri) -> Unit,
    onClickShowInfo: () -> Unit,
    onRetryBookVolumes: () -> Unit,
    isBookVolumesRetryEnabled: Boolean
) {
    var hideReadChapters by rememberSaveable { mutableStateOf(false) }
    val volumes = uiState.bookVolumes?.getOr(null)?.volumes.orEmpty()
    val progress = uiState.userReadingData?.maxChapterReadingProgressMap
    val readIds = remember(progress) { progress?.filterValues { it >= 1f }?.keys.orEmpty() }
    val readCounts = remember(volumes, readIds) {
        volumes.associate { volume -> volume.volumeId to volume.chapters.count { it.id in readIds } }
    }
    var expandedIds by rememberSaveable(
        volumes,
        stateSaver = Saver(
            save = { ArrayList(it) },
            restore = { it.toSet() }
        )
    ) {
        mutableStateOf(
            volumes.filter { volume ->
                volume.chapters.isNotEmpty() &&
                    (volumes.size > 8 || readCounts.getValue(volume.volumeId) < volume.chapters.size)
            }.map { it.volumeId }.toSet()
        )
    }
    val lastReadId = uiState.userReadingData?.lastReadChapterId
    val displayedVolumes = remember(volumes, readIds, hideReadChapters) {
        if (!hideReadChapters) volumes else volumes.map { volume ->
            volume.copy(chapters = volume.chapters.filterNot { it.id in readIds })
        }
    }
    val deferred = 6
    val framesPerStep = 2
    var visible by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (visible < deferred) {
            repeat(framesPerStep) { withFrameNanos { } }
            visible += 1
        }
    }

    if (locateRequested && visible >= deferred && lastVolume != null && lastReadId != null) {
        LaunchedEffect(lastVolume, lastReadId) {
            if (lastReadId in readIds) hideReadChapters = false
            expandedIds = expandedIds + lastVolume.volumeId
            val contents = if (hideReadChapters) displayedVolumes else volumes
            var index = 5
            for ((volumeId, _, chapters) in contents) {
                index++
                if (volumeId == lastVolume.volumeId) {
                    index += chapters.indexOfFirst { it.id == lastReadId }
                    lazyListState.requestScrollToItem(index, -lazyListState.layoutInfo.viewportSize.height / 3)
                    break
                }
                if (volumeId in expandedIds) index += chapters.size
            }
            onLocated()
        }
    }

    LazyColumn(
        state = lazyListState,
        modifier = modifier
    ) {
        if (visible >= 1) item {
            BookCardBlock(
                bookInformation = bookInformation,
                modifier = Modifier
                    .clipToBounds()
                    .fadeInOnce("book")
                    .graphicsLayer {
                        val first = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull()
                        translationY = if (first?.index == 0) -first.offset * 0.5f else 0f
                    }
                    .fillMaxWidth(),
                onClickCover = onClickCover
            )
        }

        if (visible >= 2) item {
            TagsBlock(
                modifier = Modifier.fadeInOnce("tags"),
                bookInformation = bookInformation,
                onClickTag = onClickTag,
                getTagName = getTagName
            )
        }

        if (visible >= 3) item {
            QuickOperationsBlock(
                modifier = Modifier.fadeInOnce("op"),
                isInBookshelf = uiState.isInBookshelf,
                isCached = uiState.isCached,
                downloadItem = uiState.downloadItem,
                onClickAddToBookShelf = { requestAddBookToBookshelf(bookInformation.id) },
                onClickCache = { cacheBook(bookInformation.id) },
                onClickShowInfo = onClickShowInfo
            )
        }

        if (visible >= 4) item {
            IntroBlock(
                modifier = Modifier.fadeInOnce("intro"),
                description = bookInformation.description
            )
        }

        if (visible >= 5) stickyHeader { headerIndex ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colorScheme.surface)
                    .padding(vertical = 4.dp)
                    .padding(start = 18.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.detail_contents),
                    style = typography.displayMedium,
                    fontWeight = FontWeight.W600
                )
                Spacer(Modifier.width(12.dp))
                SwitchChip(
                    label = stringResource(R.string.hide_read),
                    selected = hideReadChapters,
                    onClick = { hideReadChapters = !hideReadChapters }
                )
                Spacer(Modifier.weight(1f))
                IconButton(
                    enabled = displayedVolumes.any {
                        it.volumeId in expandedIds && it.chapters.isNotEmpty()
                    },
                    onClick = {
                        expandedIds = emptySet()
                        if (lazyListState.firstVisibleItemIndex >= headerIndex) {
                            lazyListState.requestScrollToItem(headerIndex)
                        }
                    }
                ) {
                    Icon(
                        painter = painterResource(R.drawable.collapse_all),
                        contentDescription = "collapse"
                    )
                }
            }
        }

        if (visible >= deferred) {
            uiState.bookVolumes?.onOk {
                displayedVolumes.forEachIndexed { index, volume ->
                    val id = volume.volumeId
                    val expanded = id in expandedIds
                    item(key = id, contentType = "volume") {
                        VolumeItem(
                            modifier = Modifier.fadeInOnce(id),
                            volume = volumes[index],
                            readCount = readCounts.getValue(id),
                            expanded = expanded,
                            canExpand = volume.chapters.isNotEmpty(),
                            onToggle = {
                                expandedIds = if (expanded) expandedIds - id else expandedIds + id
                            }
                        )
                    }
                    if (expanded) {
                        items(volume.chapters, key = { it.id }, contentType = { "chapter" }) { chapter ->
                            ChapterItem(
                                chapter = chapter,
                                isRead = chapter.id in readIds,
                                isLastRead = chapter.id == lastReadId,
                                onClick = { onClickChapter(chapter.id) }
                            )
                        }
                    }
                }
            }?.onErr { error ->
                item {
                    ErrorPage(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        title = error.title.ifEmpty { stringResource(R.string.error_book_volumes_unavailable_generic) },
                        message = error.message.ifEmpty { stringResource(R.string.error_book_info) },
                        onRetry = onRetryBookVolumes,
                        isRetryEnabled = isBookVolumesRetryEnabled
                    )
                }
            } ?: item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Loading()
                }
            }
        }

        item {
            if (lastVolume != null) {
                Spacer(Modifier.navigationBarsPadding().height(124.dp))
            } else {
                Spacer(Modifier.height(48.dp))
            }
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    readingProgress: Float,
    volumesEmpty: Boolean,
    onClickBackButton: () -> Unit,
    onClickExport: () -> Unit,
    onClickTextFormatting: () -> Unit,
    onClickMarkAsRead: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
    isCollapsed: Boolean
) {
    val titleProgress by animateFloatAsState(
        targetValue = if (isCollapsed) 1f else 0f,
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label = "titleProgress"
    )

    val barAlpha by animateFloatAsState(
        targetValue = if (isCollapsed) 1f else 0f,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "barAlpha"
    )

    val barProgress by animateFloatAsState(
        targetValue = readingProgress.coerceIn(0f, 1f),
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label = "barProgress"
    )

    Box {
        TopAppBar(
            title = {
                val offset = 16.dp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = stringResource(R.string.detail_title),
                        maxLines = 1,
                        style = typography.displayLarge,
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = 0,
                                    y = (-offset * titleProgress).toPx().toInt()
                                )
                            }
                            .graphicsLayer { alpha = 1f - titleProgress }
                    )
                    Text(
                        text = title,
                        maxLines = 1,
                        style = typography.displayLarge,
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .offset {
                                IntOffset(
                                    x = 0,
                                    y = (offset * (1f - titleProgress)).toPx().toInt()
                                )
                            }
                            .graphicsLayer { alpha = titleProgress }
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onClickBackButton) {
                    Icon(
                        painterResource(id = R.drawable.arrow_back_24px),
                        contentDescription = "back"
                    )
                }
            },
            actions = {
                TopBarActions(
                    volumesEmpty = volumesEmpty,
                    onClickExport = onClickExport,
                    onClickTextFormatting = onClickTextFormatting,
                    onClickMarkAsRead = onClickMarkAsRead
                )
            },
            scrollBehavior = scrollBehavior
        )

        Box(
            Modifier
                .matchParentSize()
        ) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .alpha(barAlpha)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(colorScheme.surfaceVariant)
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(barProgress)
                        .background(colorScheme.primary)
                )
            }
        }
    }
}

@Composable
private fun TopBarActions(
    volumesEmpty: Boolean,
    onClickExport: () -> Unit,
    onClickTextFormatting: () -> Unit,
    onClickMarkAsRead: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    IconButton(enabled = !volumesEmpty, onClick = onClickExport) {
        Icon(painterResource(id = R.drawable.file_export_24px), contentDescription = "export")
    }
    IconButton(enabled = !volumesEmpty, onClick = onClickTextFormatting) {
        Icon(painterResource(id = R.drawable.find_replace_24px), contentDescription = "formatting")
    }
    Box {
        IconButton(onClick = { menuExpanded = true }) {
            Icon(painterResource(id = R.drawable.more_vert_24px), contentDescription = "more")
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            DropdownMenuItem(
                enabled = !volumesEmpty,
                text = {
                    Text(
                        stringResource(R.string.mark_as_read),
                        style = typography.bodyLarge
                    )
                },
                onClick = {
                    menuExpanded = false
                    onClickMarkAsRead()
                }
            )
        }
    }
}


@Composable
private fun BookCardBlock(
    bookInformation: BookInformation,
    modifier: Modifier,
    onClickCover: (Uri) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val updateText = if (bookInformation.isComplete) {
        stringResource(R.string.book_completed)
    } else {
        stringResource(
            R.string.book_info_update_date,
            formatDate(bookInformation.lastUpdated.toLocalDate())
        )
    }
    val wordCountText = bookInformation.wordCount.get()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(188.dp)
            .padding(horizontal = itemHorizontalPadding, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .wrapContentSize()
                .clickable(
                    onClick = {
                        if (bookInformation.coverUri == Uri.EMPTY) {
                            coroutineScope.launch {
                                val uri = withContext(Dispatchers.IO) {
                                    DefaultBookCoverRenderer.cacheUri(
                                        context,
                                        bookInformation.title
                                    )
                                }
                                onClickCover(uri)
                            }
                        } else {
                            onClickCover(bookInformation.coverUri)
                        }
                    }
                )
        ) {
            Cover(
                height = 178.dp,
                width = 122.dp,
                uri = bookInformation.coverUri,
                title = bookInformation.title,
                rounded = 8.dp
            )
        }
        Column(
            modifier = Modifier
                .padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = bookInformation.title,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.W600,
                style = typography.displayMedium,
                modifier = Modifier.padding(vertical = 4.dp)
            )
            if (bookInformation.subtitle.isNotEmpty()) {
                Text(
                    text = bookInformation.subtitle,
                    maxLines = 2,
                    color = colorScheme.secondary,
                    style = typography.bodyMedium
                )
            }
            Text(
                text = bookInformation.author,
                maxLines = 1,
                fontWeight = FontWeight.W600,
                color = colorScheme.primary,
                style = typography.bodyLarge
            )
            Column {
                InfoRow(
                    icon = { BookStatusIcon(bookInformation.isComplete) },
                    text = updateText
                )
                Spacer(Modifier.height(2.dp))
                InfoRow(
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.text_snippet_24px),
                            contentDescription = null,
                            tint = colorScheme.outline,
                            modifier = Modifier
                                .size(16.dp)
                                .padding(top = 2.dp)
                        )
                    },
                    text = wordCountText
                )
            }
        }
    }
}

@Composable
private fun InfoRow(
    icon: @Composable () -> Unit,
    text: String
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Text(
            text = text,
            maxLines = 1,
            style = typography.labelMedium,
            color = colorScheme.secondary
        )
    }
}


@Composable
private fun TagsBlock(
    modifier: Modifier,
    bookInformation: BookInformation,
    onClickTag: (Identifier.Tag) -> Unit,
    getTagName: @Composable (Identifier.Tag) -> String
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colorScheme.surface)
            .horizontalScroll(rememberScrollState())
            .padding(vertical = itemVerticalPadding, horizontal = itemHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (bookInformation.publishingHouse.isNotEmpty()) {
            SuggestionChip(
                label = { Text(bookInformation.publishingHouse) },
                onClick = {}
            )
        }

        bookInformation.tags.forEach { tag ->
            SuggestionChip(
                label = { Text(getTagName(tag)) },
                onClick = { onClickTag(tag) }
            )
        }
    }
}


@Composable
fun QuickOperationButton(
    icon: Painter,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        contentPadding = PaddingValues(12.dp),
        modifier = modifier
            .height(72.dp)
            .fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(0.dp),
        onClick = onClick
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                modifier = Modifier.size(18.dp),
                painter = icon,
                contentDescription = null,
                tint = colorScheme.primary
            )
            Text(
                text = title,
                color = colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun QuickOperationsBlock(
    modifier: Modifier,
    isInBookshelf: Boolean,
    isCached: Boolean,
    downloadItem: DownloadItem?,
    onClickAddToBookShelf: () -> Unit,
    onClickCache: () -> Unit,
    onClickShowInfo: () -> Unit
) {
    val bookmark = painterResource(R.drawable.bookmark_add_24px)
    val filledBookmark = painterResource(R.drawable.filled_bookmark_add_24px)
    val cloud = painterResource(R.drawable.cloud_download_24px)
    val filledCloud = painterResource(R.drawable.filled_cloud_download_24px)
    val info = painterResource(R.drawable.info_24px)
    val cacheProgress = downloadItem?.progress?.takeIf { it in 0f..<1f }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colorScheme.surface)
            .padding(horizontal = itemHorizontalPadding, vertical = itemVerticalPadding)
            .clip(RoundedCornerShape(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isInBookshelf) {
            QuickOperationButton(
                icon = filledBookmark,
                title = stringResource(R.string.activity_collections),
                onClick = onClickAddToBookShelf,
                modifier = Modifier.weight(1f)
            )
        } else {
            QuickOperationButton(
                icon = bookmark,
                title = stringResource(R.string.add_to_bookshelf),
                onClick = onClickAddToBookShelf,
                modifier = Modifier.weight(1f)
            )
        }

        if (isCached) {
            QuickOperationButton(
                icon = filledCloud,
                title = if (cacheProgress == null)
                    stringResource(R.string.cached)
                else
                    "${(cacheProgress * 100).toInt()}%",
                onClick = { },
                modifier = Modifier.weight(1f)
            )
        } else {
            QuickOperationButton(
                icon = cloud,
                title = if (cacheProgress == null)
                    stringResource(R.string.cached_false)
                else
                    "${(cacheProgress * 100).toInt()}%",
                onClick = if (cacheProgress == null) onClickCache else {
                    {}
                },
                modifier = Modifier.weight(1f)
            )
        }

        QuickOperationButton(
            icon = info,
            title = stringResource(R.string.action_show_info),
            onClick = onClickShowInfo,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun IntroBlock(
    modifier: Modifier,
    description: String
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val overflowed = remember(description) { description.length > 220 }

    val fadingBrush = remember {
        Brush.verticalGradient(
            0.7f to Color.White,
            1f to Color.Transparent
        )
    }
    val whiteBrush = remember {
        Brush.verticalGradient(listOf(Color.White, Color.White))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = itemHorizontalPadding, vertical = itemVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            modifier = Modifier.padding(vertical = 16.dp),
            text = stringResource(R.string.detail_introduction),
            style = typography.displayMedium,
            fontWeight = FontWeight.W600
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .fadingEdge(
                    if (!expanded && overflowed) fadingBrush else whiteBrush
                )
        ) {
            Text(
                text = description,
                style = typography.bodyLarge,
                maxLines = if (!expanded && overflowed) 4 else Int.MAX_VALUE,
                color = colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (overflowed) {
            val rotation by animateFloatAsState(if (expanded) 0f else 180f)
            TextButton(
                modifier = Modifier.align(Alignment.End),
                onClick = { expanded = !expanded },
                colors = ButtonDefaults.textButtonColors(containerColor = Color.Transparent)
            ) {
                Icon(
                    painter = painterResource(R.drawable.keyboard_arrow_up_24px),
                    contentDescription = null,
                    modifier = Modifier.rotate(rotation),
                    tint = colorScheme.primary
                )
                Text(
                    text = if (expanded)
                        stringResource(R.string.collapse)
                    else
                        stringResource(R.string.expand),
                    color = colorScheme.primary
                )
            }
        } else {
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun VolumeItem(
    modifier: Modifier,
    volume: Volume,
    readCount: Int,
    expanded: Boolean,
    canExpand: Boolean,
    onToggle: () -> Unit
) {
    val totalCount = volume.chapters.size
    val isFullyRead = readCount >= totalCount
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(200)
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = canExpand, onClick = onToggle)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(5f)
                .padding(vertical = 12.dp)
        ) {
            Text(
                text = volume.volumeTitle,
                style = typography.titleMedium,
                color = if (isFullyRead) colorScheme.secondary
                else colorScheme.onSurface
            )
            Text(
                text = if (isFullyRead) stringResource(R.string.info_reading_finished)
                else stringResource(R.string.info_reading_progress, readCount, totalCount),
                style = typography.titleSmall,
                fontWeight = FontWeight.Normal,
                color = colorScheme.secondary
            )
        }
        Spacer(Modifier.weight(1f))
        if (canExpand) {
            Icon(
                modifier = Modifier.size(16.dp).rotate(rotation),
                painter = painterResource(id = R.drawable.arrow_forward_ios_24px),
                contentDescription = null
            )
        }
        Spacer(Modifier.width(12.dp))
    }
}

@Composable
private fun ChapterItem(
    chapter: ChapterInformation,
    isRead: Boolean,
    isLastRead: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp)
            .padding(start = 32.dp, end = 27.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = chapter.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = typography.titleMedium,
                    fontWeight = if (isRead) FontWeight.Normal else FontWeight.W600,
                    color = if (isRead) colorScheme.secondary
                    else colorScheme.onSurface
                )
                if (isLastRead) {
                    Text(
                        text = stringResource(R.string.last_read),
                        maxLines = 1,
                        style = typography.titleSmall,
                        fontWeight = FontWeight.Normal,
                        color = colorScheme.primary
                    )
                }
            }
            if (isLastRead)
                Icon(
                    modifier = Modifier
                        .padding(start = 22.dp)
                        .size(24.dp),
                    painter = painterResource(R.drawable.target_24px),
                    tint = colorScheme.primary,
                    contentDescription = "last_read"
                )

        }
    }
}
