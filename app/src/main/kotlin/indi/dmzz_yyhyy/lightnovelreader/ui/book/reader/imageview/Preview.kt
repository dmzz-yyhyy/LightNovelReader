package indi.dmzz_yyhyy.lightnovelreader.ui.book.reader.imageview

import android.net.Uri
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val EntryScale = 1.05f
private const val FullBlackScale = 1.15f
private const val DismissScale = 0.7f
private const val MinimumScale = 0.6f
private const val MaxPullShrink = 0.4f

private enum class Phase {
    Source, Idle, Dragging, Pinching, Animating
}

private var pinchReachedZoomed = false
private var pinchReachedFit = false

internal class Preview(
    val host: ImageHost,
    val painter: Painter,
    val uri: Uri,
    val header: Map<String, String>,
    private val origin: Rect,
    private val sourceClip: Rect? = null
) {
    private val screen get() = host.layout.size.toSize()
    private val maxWidth get() = maxOf(origin.width, screen.width * 6f)
    private var phase by mutableStateOf(Phase.Source)
    private var dragStart = origin.center
    private var dragDelta = Offset.Zero
    private var momentum: Job? = null
    private var overscroll by mutableStateOf(Offset.Zero)
    private var pullProgress by mutableFloatStateOf(0f)
    private var alpha by mutableFloatStateOf(0f)

    private var rect by mutableStateOf(origin)
    val interactive get() = phase != Phase.Source && phase != Phase.Animating
    val visible get() = alpha > 0f || phase == Phase.Animating
    val scrimAlpha get() = alpha * (1f - pullProgress)
    val clip: Rect?
        get() = sourceClip?.let { lerp(it, Rect(Offset.Zero, screen), alpha) }
    val displayedRect: Rect
        get() {
            if (overscroll == Offset.Zero) return rect
            val size = rect.size * (1f - MaxPullShrink * pullProgress)
            return Rect(rect.center + overscroll - size.center, size)
        }

    val zoomedIn get() = rect.width > screen.width + 1f

    private fun bounded(center: Offset, width: Float): Rect =
        screen.placeImage(center, Size(width, width * origin.height / origin.width))

    fun scaleFromSource(focus: Offset, zoom: Float) {
        if (zoom <= 1.01f) {
            rect = origin
            alpha = 0f
            return
        }

        val scale = zoom.coerceAtMost(maxWidth / origin.width)
        val size = origin.size * scale

        rect = when {
            size.width > rect.width -> rect.scaleAround(focus, size.width)
            size.width < rect.width -> {
                val remaining = (size.width - origin.width) / (rect.width - origin.width)
                Rect(lerp(origin.topLeft, rect.topLeft, remaining), size)
            }
            else -> return
        }

        alpha = ((scale - 1f) / (FullBlackScale - 1f)).coerceIn(0f, 1f)
    }

    fun stopMomentum(): Boolean {
        if (momentum?.isActive != true) return false
        momentum?.cancel()
        overscroll = Offset.Zero
        return true
    }

    fun startDrag() {
        if (phase != Phase.Idle) return
        phase = Phase.Dragging
        dragStart = rect.center
        dragDelta = Offset.Zero
    }

    fun dragBy(delta: Offset, threshold: Float) {
        if (phase != Phase.Dragging) return
        dragDelta += delta
        val requested = dragStart + dragDelta
        rect = screen.placeImage(requested, rect.size)
        if (zoomedIn) return
        val excess = requested - rect.center
        pullProgress = screen.pullProgress(dragDelta, excess, threshold)
        overscroll = Offset(excess.x * 0.25f, excess.y * 0.6f)
    }

    fun endDrag(velocity: Velocity, decay: DecayAnimationSpec<Offset>) {
        if (phase != Phase.Dragging) return
        phase = Phase.Idle
        if (pullProgress > 0f) {
            dismiss()
            return
        }

        // A blocked axis can spring back while the other continues to scroll.
        val start = rect
        val speed = Offset(
            if (start.width > screen.width) velocity.x else 0f,
            if (start.height > screen.height) velocity.y else 0f
        )
        if (speed == Offset.Zero && overscroll == Offset.Zero) return
        momentum = host.scope.launch {
            if (overscroll != Offset.Zero) launch {
                AnimationState(Offset.VectorConverter, overscroll).animateTo(Offset.Zero) {
                    overscroll = value
                }
                overscroll = Offset.Zero
            }
            if (speed != Offset.Zero) {
                AnimationState(Offset.VectorConverter, start.center, speed).animateDecay(decay) {
                    val next = screen.placeImage(value, start.size)
                    if (next == rect && value != start.center) cancelAnimation()
                    rect = next
                }
            }
        }
    }

    fun startPinch() {
        if (!interactive) return

        phase = Phase.Pinching
        pinchReachedZoomed = zoomedIn
        pinchReachedFit = false
        overscroll = Offset.Zero
        pullProgress = 0f
    }

    fun transform(event: PointerEvent, onReachOriginalSize: () -> Unit) {
        if (phase != Phase.Pinching) return
        val zoom = event.calculateZoom()

        val minimum = if (pinchReachedZoomed) screen.width else screen.width * MinimumScale
        val width = (rect.width * zoom).coerceIn(minimum, maxWidth)
        val center = if (zoom < 1f || width < screen.width) {
            rect.center
        } else {
            val focus = event.calculateCentroid(useCurrent = false)
            rect.scaleAround(focus, width).center + event.calculatePan()
        }
        rect = bounded(center, width)
        // After reaching fit, keep the same floor until both fingers lift.
        if (zoomedIn) pinchReachedZoomed = true
        if (pinchReachedZoomed && !pinchReachedFit && width == screen.width) {
            pinchReachedFit = true
            onReachOriginalSize()
        }
    }

    fun open() {
        host.preview = this
        moveTo(bounded(screen.center, screen.width))
    }

    fun release() {
        val threshold = when (phase) {
            Phase.Source -> origin.width * EntryScale
            Phase.Animating -> return
            else -> screen.width * DismissScale
        }
        if (rect.width < threshold) moveTo(origin, exit = true)
        else moveTo(bounded(rect.center, maxOf(screen.width, rect.width)))
    }

    fun doubleTap(point: Offset) {
        if (phase != Phase.Idle) return
        val target = if (zoomedIn) {
            bounded(screen.center, screen.width)
        } else {
            val scaled = rect.scaleAround(point, screen.width * 2.5f)
            bounded(scaled.center, scaled.width)
        }
        moveTo(target)
    }

    fun dismiss() {
        if (interactive) moveTo(origin, exit = true)
    }

    private fun moveTo(target: Rect, exit: Boolean = false) {
        val constrain = interactive && !exit && overscroll == Offset.Zero
        val start = displayedRect
        val startAlpha = alpha
        val startPull = pullProgress
        val endAlpha = if (exit) 0f else 1f
        stopMomentum()

        overscroll = Offset.Zero
        rect = start
        phase = Phase.Animating

        host.scope.launch {
            animate(0f, 1f, animationSpec = tween(240)) { progress, _ ->
                val frame = lerp(start, target, progress)
                rect = if (constrain) screen.placeImage(frame.center, frame.size)
                else frame

                alpha = startAlpha + (endAlpha - startAlpha) * progress
                pullProgress = if (exit) {
                    startPull
                } else {
                    startPull * (1f - progress)
                }
            }

            rect = target
            alpha = endAlpha
            pullProgress = 0f

            if (exit) {
                host.preview = null
            } else {
                phase = Phase.Idle
            }
        }
    }
}
