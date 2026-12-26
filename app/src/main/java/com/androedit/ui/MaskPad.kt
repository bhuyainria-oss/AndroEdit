package com.androedit.ui

import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.HighlightAlt
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max

enum class MaskTool(val label: String, val icon: ImageVector) {
    BRUSH("Brush", Icons.Rounded.Brush), LASSO("Lasso", Icons.Rounded.Gesture), BOX("Box", Icons.Rounded.HighlightAlt), ERASE("Eraser", Icons.Rounded.AutoFixNormal)
}

/** One gesture. Points are fractions of the picture, and [size] is a fraction of its width. */
class MaskStroke(val tool: MaskTool, val size: Float, val points: List<Offset>)

fun drawMask(strokes: List<MaskStroke>, w: Int, h: Int): Bitmap {
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = BitmapCanvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    for (s in strokes) {
        if (s.points.isEmpty()) continue
        p.xfermode = if (s.tool == MaskTool.ERASE) PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
        if (s.tool == MaskTool.BOX) {
            val a = s.points.first()
            val z = s.points.last()
            c.drawRect(minOf(a.x, z.x) * w, minOf(a.y, z.y) * h, maxOf(a.x, z.x) * w, maxOf(a.y, z.y) * h, p)
        } else if (s.tool == MaskTool.LASSO) {
            val path = android.graphics.Path().apply { s.points.forEachIndexed { i, o -> if (i == 0) moveTo(o.x * w, o.y * h) else lineTo(o.x * w, o.y * h) }; close() }
            c.drawPath(path, p)
        } else {
            p.strokeWidth = s.size * w
            if (s.points.size == 1) c.drawPoint(s.points[0].x * w, s.points[0].y * h, p)
            else for (i in 1 until s.points.size) c.drawLine(s.points[i - 1].x * w, s.points[i - 1].y * h, s.points[i].x * w, s.points[i].y * h, p)
        }
    }
    return b
}

/** The strokes so far, and those taken back. */
class MaskStrokes {
    val list = mutableStateListOf<MaskStroke>()
    private val undone = mutableStateListOf<MaskStroke>()
    val canUndo get() = list.isNotEmpty()
    val canRedo get() = undone.isNotEmpty()
    val hasArea get() = list.any { it.tool != MaskTool.ERASE }
    fun add(s: MaskStroke) { list += s; undone.clear() }
    fun undo() { if (list.isNotEmpty()) undone += list.removeAt(list.lastIndex) }
    fun redo() { if (undone.isNotEmpty()) list += undone.removeAt(undone.lastIndex) }
    fun clear() { list.clear(); undone.clear() }
}

val BRUSH_SIZES = 0.012f..0.2f

/**
 * The picture, ready to be painted on. One finger paints, with a round magnifier so the finger never hides the spot; two fingers
 * zoom and move. The brush rail on the edge sets the size.
 */
@Composable
fun MaskPad(
    picture: Bitmap, strokes: List<MaskStroke>, tool: MaskTool, brush: Float, modifier: Modifier = Modifier,
    hint: String? = null, onBrush: (Float) -> Unit = {}, name: String = "Paint over what you want removed", onStroke: (MaskStroke) -> Unit,
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var live by remember { mutableStateOf<MaskStroke?>(null) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var sizing by remember { mutableStateOf(false) }
    val send by rememberUpdatedState(onStroke)
    val image = remember(picture) { picture.asImageBitmap() }
    val aspect = picture.width.toFloat() / picture.height
    val all = strokes + listOfNotNull(live)
    val mask = remember(all.size, live, strokes) { drawMask(all, 640, max(1, (640 / aspect).toInt())).asImageBitmap() }

    fun frame(area: Size): Rect {
        val r = fitRect(area, aspect)
        val c = Offset(area.width / 2, area.height / 2)
        return Rect(c + (r.topLeft - c) * zoom + pan, r.size * zoom)
    }
    fun DrawScope.layers(r: Rect) {
        val at = IntOffset(r.left.toInt(), r.top.toInt())
        val to = IntSize(r.width.toInt(), r.height.toInt())
        drawImage(image, dstOffset = at, dstSize = to)
        drawImage(mask, dstOffset = at, dstSize = to, alpha = 0.58f, colorFilter = ColorFilter.tint(Tone.pencil))
    }
    Box(modifier.clipToBounds()) {
        Canvas(
            Modifier.fillMaxSize().semantics { contentDescription = name }.pointerInput(aspect, tool, brush) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val area = Size(size.width.toFloat(), size.height.toFloat())
                    fun local(o: Offset): Offset {
                        val r = frame(area)
                        return Offset(((o.x - r.left) / r.width).coerceIn(0f, 1f), ((o.y - r.top) / r.height).coerceIn(0f, 1f))
                    }
                    var points = listOf(local(down.position))
                    // The brush keeps its size on screen, so zooming in gives finer control.
                    val width = brush / zoom
                    var moving = false
                    live = MaskStroke(tool, width, points)
                    while (true) {
                        val e = awaitPointerEvent()
                        val held = e.changes.filter { it.pressed }
                        if (held.isEmpty()) break
                        if (held.size > 1) {
                            moving = true
                            live = null
                            finger = null
                            val z = (zoom * e.calculateZoom()).coerceIn(1f, 8f)
                            val centre = e.calculateCentroid() - Offset(area.width / 2, area.height / 2)
                            pan = if (z == 1f) Offset.Zero else (pan - centre) * (z / zoom) + centre + e.calculatePan()
                            zoom = z
                        } else if (!moving) {
                            points = points + local(held[0].position)
                            live = MaskStroke(tool, width, points)
                            finger = held[0].position
                        }
                        e.changes.forEach { it.consume() }
                    }
                    live = null
                    finger = null
                    if (!moving && !(tool in setOf(MaskTool.BOX, MaskTool.LASSO) && points.size < 3)) send(MaskStroke(tool, width, points))
                }
            },
        ) {
            val r = frame(size)
            layers(r)
            finger?.let { f ->
                // In the corner away from the finger.
                val round = 54.dp.toPx()
                val gap = 14.dp.toPx()
                val c = Offset(if (f.x < size.width / 2) size.width - round - gap else round + gap, round + gap)
                val k = 2.2f
                clipPath(Path().apply { addOval(Rect(c, round)) }) {
                    drawRect(Tone.ink)
                    layers(Rect(c + (r.topLeft - f) * k, r.size * k))
                }
                drawCircle(Tone.paper, round, c, style = Stroke(2.dp.toPx()))
                if (tool == MaskTool.BRUSH || tool == MaskTool.ERASE) drawCircle(Tone.paper, brush / zoom * r.width * k / 2, c, style = Stroke(1.5.dp.toPx()))
                else drawCircle(Tone.paper, 2.5.dp.toPx(), c)
            }
            if (sizing) {
                drawCircle(Tone.pencil.copy(alpha = 0.5f), brush / zoom * r.width / 2, center)
                drawCircle(Tone.paper, brush / zoom * r.width / 2, center, style = Stroke(2.dp.toPx()))
            }
        }
        if (tool == MaskTool.BRUSH || tool == MaskTool.ERASE) BrushRail(brush, Modifier.align(Alignment.CenterStart).padding(start = 6.dp), { sizing = it }, onBrush)
        if (zoom > 1.02f) FloatButton(Icons.Rounded.FitScreen, "Show the whole picture", Modifier.align(Alignment.BottomEnd).padding(12.dp)) { zoom = 1f; pan = Offset.Zero }
        AnimatedVisibility(hint != null && finger == null && !sizing, Modifier.align(Alignment.BottomCenter).padding(14.dp), enter = fadeIn(), exit = fadeOut()) { Hint(hint.orEmpty()) }
    }
}

/** A short line that floats on the picture. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.clip(CircleShape).background(Tone.ink.copy(alpha = 0.72f)).padding(horizontal = 16.dp, vertical = 9.dp), style = MaterialTheme.typography.labelMedium, color = Tone.paper,
)

/** Slide up for a bigger brush. */
@Composable
private fun BrushRail(value: Float, modifier: Modifier, onHold: (Boolean) -> Unit, onChange: (Float) -> Unit) {
    val send by rememberUpdatedState(onChange)
    val hold by rememberUpdatedState(onHold)
    val span = BRUSH_SIZES.endInclusive - BRUSH_SIZES.start
    val k = ((value - BRUSH_SIZES.start) / span).coerceIn(0f, 1f)
    Canvas(
        modifier.width(38.dp).height(170.dp).semantics {
            contentDescription = "Brush size"
            progressBarRangeInfo = ProgressBarRangeInfo(value, BRUSH_SIZES)
            setProgress { v -> send(v.coerceIn(BRUSH_SIZES.start, BRUSH_SIZES.endInclusive)); true }
        }.pointerInput(Unit) {
            val inset = 16.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                fun set(y: Float) = send(BRUSH_SIZES.start + (1 - (y - inset) / (size.height - 2 * inset)).coerceIn(0f, 1f) * span)
                down.consume()
                hold(true)
                set(down.position.y)
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!e.pressed) break
                    e.consume()
                    set(e.position.y)
                }
                hold(false)
            }
        },
    ) {
        val inset = 16.dp.toPx()
        val top = 9.dp.toPx()
        val foot = 2.dp.toPx()
        val x = size.width / 2
        val wedge = Path().apply { moveTo(x - top, inset); lineTo(x + top, inset); lineTo(x + foot, size.height - inset); lineTo(x - foot, size.height - inset); close() }
        drawPath(wedge, Tone.ink.copy(alpha = 0.55f))
        drawPath(wedge, Tone.paper.copy(alpha = 0.55f), style = Stroke(1.dp.toPx()))
        val y = size.height - inset - k * (size.height - 2 * inset)
        drawCircle(Tone.ink.copy(alpha = 0.4f), 12.dp.toPx(), Offset(x, y))
        drawCircle(Tone.paper, 10.dp.toPx(), Offset(x, y))
    }
}

/** The four ways to mark something. */
@Composable
fun MaskDock(tool: MaskTool, enabled: Boolean = true, onTool: (MaskTool) -> Unit) = Row(Modifier.fillMaxWidth()) {
    MaskTool.entries.forEach { t -> DockTool(t.icon, t.label, tool == t, enabled) { onTool(t) } }
}

@Composable
fun UndoRedo(strokes: MaskStrokes, enabled: Boolean = true) {
    IconButton({ strokes.undo() }, enabled = enabled && strokes.canUndo) { Icon(Icons.Rounded.Undo, "Undo last stroke") }
    IconButton({ strokes.redo() }, enabled = enabled && strokes.canRedo) { Icon(Icons.Rounded.Redo, "Redo stroke") }
}

/** A finished picture. Hold it to see how it was. */
@Composable
fun CompareStage(before: Bitmap, after: Bitmap, modifier: Modifier = Modifier) {
    var held by remember { mutableStateOf(false) }
    val a = remember(before) { before.asImageBitmap() }
    val b = remember(after) { after.asImageBitmap() }
    Box(
        modifier.clipToBounds().semantics { contentDescription = "Result. Hold to see the original." }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                held = true
                while (awaitPointerEvent().changes.any { it.pressed }) Unit
                held = false
            }
        },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = fitRect(size, b.width.toFloat() / b.height)
            drawImage(if (held) a else b, dstOffset = IntOffset(r.left.toInt(), r.top.toInt()), dstSize = IntSize(r.width.toInt(), r.height.toInt()))
        }
        Hint(if (held) "Before" else "After", Modifier.align(Alignment.TopStart).padding(12.dp))
        if (!held) Hint("Hold the picture to compare", Modifier.align(Alignment.BottomCenter).padding(14.dp))
    }
}
