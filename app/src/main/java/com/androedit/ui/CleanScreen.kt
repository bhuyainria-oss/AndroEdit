package com.androedit.ui

import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import com.androedit.media.RegionRemover
import com.androedit.media.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max

enum class MaskTool(val label: String) { BRUSH("Brush"), LASSO("Lasso"), BOX("Box"), ERASE("Erase") }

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

/** Paint with one finger; pinch and drag with two to look closer. */
@Composable
fun MaskPad(picture: Bitmap, strokes: List<MaskStroke>, tool: MaskTool, brush: Float, modifier: Modifier = Modifier, onStroke: (MaskStroke) -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var live by remember { mutableStateOf<MaskStroke?>(null) }
    val image = remember(picture) { picture.asImageBitmap() }
    val aspect = picture.width.toFloat() / picture.height
    val all = strokes + listOfNotNull(live)
    val mask = remember(all.size, live, strokes) { drawMask(all, 640, max(1, (640 / aspect).toInt())).asImageBitmap() }

    fun frame(area: Size): Rect {
        val r = fitRect(area, aspect)
        val c = Offset(area.width / 2, area.height / 2)
        return Rect(c + (r.topLeft - c) * zoom + pan, r.size * zoom)
    }
    Canvas(
        modifier.clipToBounds().semantics { contentDescription = "Paint over what you want removed" }.pointerInput(picture, tool, brush) {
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
                        val z = (zoom * e.calculateZoom()).coerceIn(1f, 8f)
                        val centre = e.calculateCentroid() - Offset(area.width / 2, area.height / 2)
                        pan = if (z == 1f) Offset.Zero else (pan - centre) * (z / zoom) + centre + e.calculatePan()
                        zoom = z
                    } else if (!moving) {
                        points = points + local(held[0].position)
                        live = MaskStroke(tool, width, points)
                    }
                    e.changes.forEach { it.consume() }
                }
                live = null
                if (!moving && !(tool in setOf(MaskTool.BOX, MaskTool.LASSO) && points.size < 3)) onStroke(MaskStroke(tool, width, points))
            }
        },
    ) {
        val r = frame(size)
        val at = IntOffset(r.left.toInt(), r.top.toInt())
        val to = IntSize(r.width.toInt(), r.height.toInt())
        drawImage(image, dstOffset = at, dstSize = to)
        drawImage(mask, dstOffset = at, dstSize = to, alpha = 0.62f, colorFilter = ColorFilter.tint(Tone.pencil))
    }
}

@Composable
fun MaskTools(tool: MaskTool, brush: Float, strokes: MutableList<MaskStroke>, onTool: (MaskTool) -> Unit, onBrush: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MaskTool.entries.forEach { t -> Choice(t.label, tool == t) { onTool(t) } }
        }
        IconButton({ strokes.removeAt(strokes.lastIndex) }, enabled = strokes.isNotEmpty()) { Icon(Icons.Rounded.Undo, "Undo last stroke") }
        TextButton({ strokes.clear() }, enabled = strokes.isNotEmpty()) { Text("Clear") }
    }
    if (tool == MaskTool.BRUSH || tool == MaskTool.ERASE) LabeledSlider("Brush size", brush, 0.012f..0.2f, "${(brush * 100).toInt()}", onChange = onBrush)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanScreen(app: AppModel, screen: Screen.Clean) {
    val context = LocalContext.current.applicationContext
    val strokes = remember { mutableStateListOf<MaskStroke>() }
    var tool by remember { mutableStateOf(MaskTool.BRUSH) }
    var brush by remember { mutableFloatStateOf(0.04f) }
    var at by remember { mutableLongStateOf(0L) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var part by remember { mutableStateOf(false) }
    var range by remember { mutableStateOf(0f..1f) }

    LaunchedEffect(screen.uri) {
        MediaProbe.keepAccess(context, screen.uri)
        try {
            info = withContext(Dispatchers.IO) { MediaProbe.video(context, screen.uri) }.also { range = 0f..it.durationMs.toFloat() }
        } catch (e: Exception) { app.message = e.message; app.back() }
    }
    LaunchedEffect(at) {
        if (picture != null) delay(120)
        withContext(Dispatchers.IO) { MediaProbe.frame(context, screen.uri, at, maxSide = 1600) }?.let { picture = it }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar("Clean up", { app.back() })
        val p = picture
        if (p == null) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else MaskPad(p, strokes, tool, brush, Modifier.weight(1f).fillMaxWidth().background(androidx.compose.ui.graphics.Color.Black)) { strokes += it }

        Column(Modifier.fillMaxWidth().background(Tone.bench).padding(horizontal = 16.dp, vertical = 10.dp)) {
            val length = max(1L, info?.durationMs ?: 1L)
            LabeledSlider("Frame", at.toFloat(), 0f..length.toFloat(), clock(at, true)) { at = it.toLong() }
            MaskTools(tool, brush, strokes, { tool = it }, { brush = it })
            Text(
                "Paint closely around the logo, date stamp or object. The tighter the mask, the cleaner the result.",
                Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Tone.muted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Whole video", !part) { part = false }
                Choice("Only part of it", part) { part = true }
            }
            if (part) {
                RangeSlider(range, { range = it }, valueRange = 0f..length.toFloat(), colors = SliderDefaults.colors(inactiveTrackColor = Tone.line))
                Text("Clean from ${clock(range.start.toLong(), true)} to ${clock(range.endInclusive.toLong(), true)}", style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
            }
            Button(
                {
                    val shape = info ?: return@Button
                    val mask = drawMask(strokes.toList(), shape.width, shape.height)
                    val from = if (part) range.start.toLong() else 0
                    val to = if (part) range.endInclusive.toLong() else Long.MAX_VALUE / 2000
                    app.start("Cleaning the video") { progress ->
                        val r = RegionRemover.video(context, screen.uri, mask, from, to, progress)
                        val note = if (r.lostSound) "The original sound couldn't be copied across." else null
                        if (screen.clipId != null) {
                            app.replacement = screen.clipId to Uri.fromFile(keep(context.filesDir, r.file))
                            app.message = note ?: "The clip in your project is now the cleaned one."
                            app.back()
                            null
                        } else Finished(Gallery.save(context, r.file, Gallery.Kind.VIDEO, "Clean"), Gallery.Kind.VIDEO, note)
                    }
                },
                Modifier.fillMaxWidth().padding(top = 10.dp).height(52.dp), enabled = strokes.any { it.tool != MaskTool.ERASE } && info != null,
            ) { Text("Remove it") }
            Text("Only use this on videos you made or have permission to edit.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        }
    }
}
