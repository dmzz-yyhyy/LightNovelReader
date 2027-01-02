package indi.dmzz_yyhyy.lightnovelreader.ui.book.reader.imageview

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable2D
import androidx.compose.foundation.gestures.rememberDraggable2DState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.times
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat
import coil3.compose.asPainter
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Size as CoilSize
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.ui.LocalImageHeaderGetter
import indi.dmzz_yyhyy.lightnovelreader.ui.components.rememberCoverRequest
import indi.dmzz_yyhyy.lightnovelreader.utils.DefaultBookCoverRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private val LocalImageHost = staticCompositionLocalOf<ImageHost?> { null }

internal class ImageHost(val scope: CoroutineScope) {
    lateinit var layout: LayoutCoordinates
    var preview by mutableStateOf<Preview?>(null)
    var sheetTarget by mutableStateOf<Preview?>(null)
}

@Composable
internal fun ImagePreviewHost(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val host = remember { ImageHost(scope) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { host.layout = it }) {
        CompositionLocalProvider(LocalImageHost provides host, content = content)
        host.preview?.let { preview ->
            BackHandler { preview.dismiss() }
            PreviewCanvas(preview)
        }
        host.sheetTarget?.let { target ->
            ImageActionsBottomSheet(
                imageUri = target.uri,
                header = target.header,
                scope = scope,
                onDismissRequest = { host.sheetTarget = null },
                onView = if (host.preview == null) target::open else null
            )
        }
    }
}

@Composable
internal fun Modifier.coverPreview(uri: Uri, title: String): Modifier {
    val host = LocalImageHost.current ?: return this
    val context = LocalContext.current
    val headers = LocalImageHeaderGetter.current()
    val request = if (uri != Uri.EMPTY) rememberCoverRequest(uri, headers) else null
    val scope = rememberCoroutineScope()
    var layout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var loading by remember { mutableStateOf(false) }

    return onGloballyPositioned { layout = it }
        .drawWithContent { if (host.preview?.visible != true) drawContent() }
        .clickable(enabled = !loading) {
            loading = true
            scope.launch {
                try {
                    val imageUri = if (uri != Uri.EMPTY) uri else withContext(Dispatchers.IO) {
                        DefaultBookCoverRenderer.cacheUri(context, title)
                    }
                    val builder = request?.newBuilder() ?: ImageRequest.Builder(context).data(imageUri)
                    val result = context.imageLoader.execute(builder.size(CoilSize.ORIGINAL).build())
                    if (result !is SuccessResult) {
                        Toast.makeText(context, R.string.load_failed, Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val coordinates = layout?.takeIf { it.isAttached } ?: return@launch
                    val painter = result.image.asPainter(context)
                    val box = coordinates.size.toSize()
                    val offset = host.layout.localPositionOf(coordinates, Offset.Zero)
                    val bounds = imageBounds(painter, ContentScale.Crop, box) ?: return@launch
                    Preview(
                        host, painter, imageUri, headers,
                        origin = bounds.translate(offset),
                        sourceClip = Rect(offset, box)
                    ).open()
                } catch (_: IOException) {
                    Toast.makeText(context, R.string.load_failed, Toast.LENGTH_SHORT).show()
                } finally {
                    loading = false
                }
            }
        }
}

private fun imageBounds(painter: Painter, scale: ContentScale, box: Size): Rect? {
    val intrinsic = painter.intrinsicSize
    if (!intrinsic.isSpecified || intrinsic.isEmpty() || box.isEmpty()) return null
    val drawn = intrinsic * scale.computeScaleFactor(intrinsic, box)
    return Rect(box.center - drawn.center, drawn)
}

@Composable
internal fun Modifier.readerImageGestures(
    painter: Painter,
    contentScale: ContentScale,
    uri: Uri,
    header: Map<String, String>
): Modifier {
    val host = LocalImageHost.current ?: return this
    var layout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { layout = it }
        .drawWithContent {
            val preview = host.preview
            if (preview?.painter !== painter || !preview.visible) drawContent()
        }
        .pointerInput(host, painter, uri, header, contentScale) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val coordinates = layout ?: return@awaitEachGesture
                val bounds = imageBounds(painter, contentScale, size.toSize()) ?: return@awaitEachGesture
                if (down.position !in bounds || host.preview != null) return@awaitEachGesture

                // Leave one-finger taps and scrolling to the reader.
                val pinch = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    var event: PointerEvent
                    do {
                        event = awaitPointerEvent()
                        if (event.changes.any { !it.pressed || it.position !in bounds }) {
                            return@withTimeoutOrNull false
                        }
                        if (event.changes.size == 1 &&
                            (event.changes.first().position - down.position).getDistance() > viewConfiguration.touchSlop
                        ) return@withTimeoutOrNull false
                    } while (event.changes.size == 1)
                    true
                }
                if (pinch == false) return@awaitEachGesture
                val offset = host.layout.localPositionOf(coordinates, Offset.Zero)
                val preview = Preview(host, painter, uri, header, bounds.translate(offset))
                if (pinch == null) {
                    host.sheetTarget = preview
                    consumeGesture()
                    return@awaitEachGesture
                }

                // Follow the original pair, ignoring any extra fingers.
                val (first, second) = currentEvent.changes
                val span = (first.position - second.position).getDistance()
                if (span <= 0f) return@awaitEachGesture
                host.preview = preview
                try {
                    consumeGesture { event ->
                        val a = event.changes.firstOrNull { it.id == first.id && it.pressed } ?: return@consumeGesture
                        val b = event.changes.firstOrNull { it.id == second.id && it.pressed } ?: return@consumeGesture
                        val focus = (a.position + b.position) / 2f + offset
                        preview.scaleFromSource(focus, (a.position - b.position).getDistance() / span)
                    }
                } finally {
                    preview.release()
                }
            }
        }
}

@Composable
private fun PreviewCanvas(preview: Preview) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val lightStatus = controller.isAppearanceLightStatusBars
        val lightNavigation = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {
            controller.isAppearanceLightStatusBars = lightStatus
            controller.isAppearanceLightNavigationBars = lightNavigation
        }
    }
    val haptic = LocalHapticFeedback.current
    val decay = rememberSplineBasedDecay<Offset>()
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    val drag = rememberDraggable2DState { preview.dragBy(it, threshold) }
    Canvas(
        Modifier.fillMaxSize()
            .semantics { testTagsAsResourceId = true }
            .then(if (preview.interactive) Modifier.testTag("image-preview") else Modifier)
            .pointerInput(preview) {
                detectTapGestures(
                    onTap = { if (!preview.zoomedIn) preview.dismiss() },
                    onDoubleTap = preview::doubleTap,
                    onLongPress = { if (preview.interactive) preview.host.sheetTarget = preview }
                )
            }
            .draggable2D(
                state = drag,
                enabled = preview.interactive,
                onDragStarted = { preview.startDrag() },
                onDragStopped = { preview.endDrag(it, decay) }
            )
            .pointerInput(preview, haptic) {
                detectPreviewPinches(preview) {
                    haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                }
            }
    ) {
        if (!preview.visible) return@Canvas
        drawRect(Color.Black, alpha = preview.scrimAlpha)
        val rect = preview.displayedRect
        // Reveal the cropped portion of a cover as it expands out of its thumbnail.
        val clip = preview.clip ?: Rect(Offset.Zero, size)
        clipRect(clip.left, clip.top, clip.right, clip.bottom) {
            translate(rect.left, rect.top) {
                with(preview.painter) { draw(rect.size) }
            }
        }
    }
}

// Retain ownership until the last finger lifts, even when a pinch ends with one finger.
private suspend inline fun AwaitPointerEventScope.consumeGesture(
    onEvent: (PointerEvent) -> Unit = {}
) {
    var event = currentEvent
    while (true) {
        onEvent(event)
        event.changes.forEach { it.consume() }
        if (event.changes.none { it.pressed }) return
        event = awaitPointerEvent()
    }
}

private suspend fun PointerInputScope.detectPreviewPinches(
    preview: Preview,
    onReachOriginalSize: () -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!preview.interactive) {
            consumeGesture()
            return@awaitEachGesture
        }
        if (preview.stopMomentum()) down.consume()

        while (currentEvent.changes.size == 1) {
            if (!currentEvent.changes.first().pressed) return@awaitEachGesture
            awaitPointerEvent()
        }
        preview.startPinch()
        consumeGesture { event ->
            if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                preview.transform(event, onReachOriginalSize)
            }
        }
        preview.release()
    }
}
