package indi.dmzz_yyhyy.lightnovelreader.ui.book.reader.imageview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs

fun Size.placeImage(center: Offset, image: Size): Rect {
    fun start(position: Float, viewport: Float, length: Float): Float {
        val space = viewport - length
        return if (space >= 0f) space / 2f else (position - length / 2f).coerceIn(space, 0f)
    }
    val topLeft = Offset(start(center.x, width, image.width), start(center.y, height, image.height))
    return Rect(topLeft, image)
}

fun Size.pullProgress(delta: Offset, excess: Offset, threshold: Float): Float {
    val vertical = abs(delta.y) - abs(delta.x)
    val distance = minOf(abs(excess.y), vertical)
    return ((distance - threshold) / (height * 0.45f)).coerceIn(0f, 1f)
}

fun Rect.scaleAround(focus: Offset, width: Float): Rect {
    val scale = width / this.width
    return Rect(
        focus + (topLeft - focus) * scale,
        size * scale
    )
}