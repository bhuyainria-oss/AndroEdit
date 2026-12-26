package com.androedit.ui

import androidx.compose.ui.graphics.StrokeCap
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.androedit.model.Box
import com.androedit.model.within
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Where a picture of [aspect] lands when centred inside [area]. */
fun fitRect(area: Size, aspect: Float): Rect {
    val w = min(area.width, area.height * aspect)
    val h = w / aspect
    return Rect(Offset((area.width - w) / 2, (area.height - h) / 2), Size(w, h))
}

/** The largest centred box of [ratio] (width over height) inside a picture of [aspect]. */
fun centredBox(aspect: Float, ratio: Float): Box {
    val w = min(1f, ratio / aspect)
    val h = min(1f, aspect / ratio)
    return Box((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
}

private enum class Grab { NONE, MOVE, LT, RT, LB, RB, L, T, R, B }

/** Resizes [b] by a corner. [k] is height over width in fractions when the shape is locked. */
private fun drag(b: Box, grab: Grab, dx: Float, dy: Float, k: Float?): Box {
    val least = 0.06f
    if (grab == Grab.MOVE) {
        val x = dx.within(-b.left, 1 - b.right)
        val y = dy.within(-b.top, 1 - b.bottom)
        return Box(b.left + x, b.top + y, b.right + x, b.bottom + y)
    }
    // One side at a time. With a locked shape, the box grows evenly around its middle.
    if (grab == Grab.L || grab == Grab.R || grab == Grab.T || grab == Grab.B) {
        val flat = grab == Grab.L || grab == Grab.R
        if (k == null) return when (grab) {
            Grab.L -> b.copy(left = (b.left + dx).within(0f, b.right - least))
            Grab.R -> b.copy(right = (b.right + dx).within(b.left + least, 1f))
            Grab.T -> b.copy(top = (b.top + dy).within(0f, b.bottom - least))
            else -> b.copy(bottom = (b.bottom + dy).within(b.top + least, 1f))
        }
        val cx = (b.left + b.right) / 2
        val cy = (b.top + b.bottom) / 2
        val room = min(2 * min(cx, 1 - cx), 2 * min(cy, 1 - cy) / k)
        val d = if (flat) (if (grab == Grab.L) -dx else dx) * 2 else (if (grab == Grab.T) -dy else dy) * 2 / k
        val w = (b.width + d).coerceIn(min(least, room), room)
        return Box(cx - w / 2, cy - w * k / 2, cx + w / 2, cy + w * k / 2)
    }
    val west = grab == Grab.LT || grab == Grab.LB
    val north = grab == Grab.LT || grab == Grab.RT
    val roomW = if (west) b.right else 1 - b.left
    val roomH = if (north) b.bottom else 1 - b.top
    var w = (b.width + if (west) -dx else dx).coerceIn(least, max(least, roomW))
    var h = (b.height + if (north) -dy else dy).coerceIn(least, max(least, roomH))
    if (k != null) {
        if (abs(dx) * k < abs(dy)) w = h / k
        w = min(w, min(roomW, roomH / k))
        h = w * k
    }
    return Box(
        if (west) b.right - w else b.left, if (north) b.bottom - h else b.top,
        if (west) b.right else b.left + w, if (north) b.bottom else b.top + h,
    )
}

@Composable
fun CropBox(picture: Bitmap, box: Box, ratio: Float?, modifier: Modifier = Modifier, onChange: (Box) -> Unit) {
    val current by rememberUpdatedState(box)
    val change by rememberUpdatedState(onChange)
    val lock by rememberUpdatedState(ratio)
    var grab by remember { mutableStateOf(Grab.NONE) }
    val aspect = picture.width.toFloat() / picture.height
    val image = remember(picture) { picture.asImageBitmap() }
    BoxWithConstraints(modifier) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(picture) {
                val inset = 20.dp.toPx()
                val reach = 36.dp.toPx()
                fun frame(): Rect = fitRect(Size(size.width - 2 * inset, size.height - 2 * inset), aspect).translate(inset, inset)
                detectDragGestures(
                    onDragStart = { p ->
                        val r = frame()
                        val b = current
                        fun near(x: Float, y: Float) = hypot(p.x - (r.left + x * r.width), p.y - (r.top + y * r.height)) < reach
                        grab = when {
                            near(b.left, b.top) -> Grab.LT
                            near(b.right, b.top) -> Grab.RT
                            near(b.left, b.bottom) -> Grab.LB
                            near(b.right, b.bottom) -> Grab.RB
                            abs(p.x - r.left - b.left * r.width) < reach * 0.7f && p.y in r.top + b.top * r.height..r.top + b.bottom * r.height -> Grab.L
                            abs(p.x - r.left - b.right * r.width) < reach * 0.7f && p.y in r.top + b.top * r.height..r.top + b.bottom * r.height -> Grab.R
                            abs(p.y - r.top - b.top * r.height) < reach * 0.7f && p.x in r.left + b.left * r.width..r.left + b.right * r.width -> Grab.T
                            abs(p.y - r.top - b.bottom * r.height) < reach * 0.7f && p.x in r.left + b.left * r.width..r.left + b.right * r.width -> Grab.B
                            else -> Grab.MOVE
                        }
                    },
                    onDragEnd = { grab = Grab.NONE },
                ) { c, d ->
                    c.consume()
                    val r = frame()
                    change(drag(current, grab, d.x / r.width, d.y / r.height, lock?.let { aspect / it }))
                }
            },
        ) {
            val inset = 20.dp.toPx()
            val r = fitRect(Size(size.width - 2 * inset, size.height - 2 * inset), aspect).translate(inset, inset)
            drawImage(image, dstOffset = IntOffset(r.left.toInt(), r.top.toInt()), dstSize = IntSize(r.width.toInt(), r.height.toInt()))
            val l = r.left + box.left * r.width
            val t = r.top + box.top * r.height
            val w = box.width * r.width
            val h = box.height * r.height
            val dim = Tone.ink.copy(alpha = 0.72f)
            drawRect(dim, Offset(r.left, r.top), Size(r.width, t - r.top))
            drawRect(dim, Offset(r.left, t + h), Size(r.width, max(0f, r.bottom - t - h)))
            drawRect(dim, Offset(r.left, t), Size(l - r.left, h))
            drawRect(dim, Offset(l + w, t), Size(max(0f, r.right - l - w), h))
            drawRect(Tone.paper, Offset(l, t), Size(w, h), style = Stroke(1.5.dp.toPx()))
            for (i in 1..2) {
                drawLine(Tone.paper.copy(alpha = 0.35f), Offset(l + w * i / 3, t), Offset(l + w * i / 3, t + h), 1.dp.toPx())
                drawLine(Tone.paper.copy(alpha = 0.35f), Offset(l, t + h * i / 3), Offset(l + w, t + h * i / 3), 1.dp.toPx())
            }
            val grip = 11.dp.toPx()
            for (y in listOf(t, t + h)) drawLine(Tone.paper, Offset(l + w / 2 - grip, y), Offset(l + w / 2 + grip, y), 4.dp.toPx(), StrokeCap.Round)
            for (x in listOf(l, l + w)) drawLine(Tone.paper, Offset(x, t + h / 2 - grip), Offset(x, t + h / 2 + grip), 4.dp.toPx(), StrokeCap.Round)
            val arm = 18.dp.toPx()
            val thick = 4.dp.toPx()
            for ((x, sx) in listOf(l to 1f, l + w to -1f)) for ((y, sy) in listOf(t to 1f, t + h to -1f)) {
                drawLine(Tone.pencil, Offset(x - sx * thick / 2, y), Offset(x + sx * arm, y), thick)
                drawLine(Tone.pencil, Offset(x, y - sy * thick / 2), Offset(x, y + sy * arm), thick)
            }
        }
    }
}
