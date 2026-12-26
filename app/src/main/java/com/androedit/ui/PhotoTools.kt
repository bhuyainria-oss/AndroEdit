package com.androedit.ui

import android.graphics.Bitmap
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.androedit.media.FaceMap
import com.androedit.media.LayerPainter
import com.androedit.media.Pen
import com.androedit.media.PhotoEdit
import com.androedit.media.PhotoEngine
import com.androedit.media.Portrait
import com.androedit.media.Push
import com.androedit.media.RegionRemover
import com.androedit.media.Retouch
import com.androedit.media.Scribble
import com.androedit.media.Touch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

// Tools that work on the photo itself, each on its own screen.

@Composable
private fun BoxScope.Working(on: Boolean) {
    if (on) Box(Modifier.matchParentSize().background(Tone.ink.copy(alpha = 0.6f)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

private fun smaller(b: Bitmap, side: Int): Bitmap {
    val k = side.toFloat() / max(b.width, b.height)
    return if (k >= 1) b else Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true)
}

/** Runs one slow change at a time and shows what went wrong in plain words. */
private class Bench(private val app: AppModel, private val scope: kotlinx.coroutines.CoroutineScope) {
    var working by mutableStateOf(false)
        private set

    fun run(block: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try { block() } catch (x: CancellationException) { throw x } catch (x: OutOfMemoryError) { app.message = "The phone ran out of memory for this photo." } catch (x: Exception) {
                android.util.Log.e("AndroEdit", "Retouching failed", x)
                app.message = "That didn't work on this photo."
            } finally { working = false }
        }
    }
}

@Composable
private fun rememberBench(app: AppModel): Bench { val scope = rememberCoroutineScope(); return remember { Bench(app, scope) } }

@Composable
fun ColumnScope.CleanPhoto(app: AppModel, base: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val bench = rememberBench(app)
    val strokes = remember { MaskStrokes() }
    var tool by remember { mutableStateOf(MaskTool.BRUSH) }
    var brush by remember { mutableFloatStateOf(0.06f) }
    var before by remember { mutableStateOf<Bitmap?>(null) }
    var peek by remember { mutableStateOf(false) }
    StudioBar("Clean up", onClose) { UndoRedo(strokes) }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        MaskPad(before?.takeIf { peek } ?: base, strokes.list, tool, brush, Modifier.fillMaxSize(), if (strokes.canUndo) null else if (before == null) "Paint over what you want gone. Two fingers zoom." else "Anything else? Paint over it.", { brush = it }) { strokes.add(it) }
        if (before != null) CompareButton(Modifier.align(Alignment.TopEnd).padding(12.dp)) { peek = it }
        Working(bench.working)
    }
    Desk {
        MaskDock(tool) { tool = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton("Done", Modifier.weight(1f), quiet = true, onClick = onClose)
            MainButton("Remove it", Modifier.weight(1.3f), enabled = strokes.hasArea && !bench.working) {
                bench.run {
                    val mask = withContext(Dispatchers.Default) { drawMask(strokes.list.toList(), base.width, base.height) }
                    onDone(RegionRemover.photo(context, base, mask))
                    if (before == null) before = base
                    strokes.clear()
                }
            }
        }
    }
}

/** One tap on a spot, and it's gone. */
@Composable
fun ColumnScope.HealPhoto(app: AppModel, base: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val bench = rememberBench(app)
    var brush by remember { mutableFloatStateOf(0.03f) }
    val start = remember { base }
    var peek by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf<List<MaskStroke>>(emptyList()) }
    val now by rememberUpdatedState(base)
    StudioBar("Heal", onClose)
    Box(Modifier.weight(1f).fillMaxWidth()) {
        MaskPad(if (peek) start else base, live, MaskTool.BRUSH, brush, Modifier.fillMaxSize(), if (base === start) "Tap a spot or a scratch. Two fingers zoom." else null, { brush = it }, "Tap what you want healed") { s ->
            live = listOf(s)
            bench.run {
                try {
                    val was = now
                    val mask = withContext(Dispatchers.Default) { drawMask(listOf(s), was.width, was.height) }
                    onDone(RegionRemover.photo(context, was, mask))
                } finally { live = emptyList() }
            }
        }
        if (base !== start) CompareButton(Modifier.align(Alignment.TopEnd).padding(12.dp)) { peek = it }
        if (bench.working) CircularProgressIndicator(Modifier.align(Alignment.TopStart).padding(16.dp).size(26.dp), strokeWidth = 3.dp)
    }
    Desk {
        Note("For small things: spots, dust, a stray hair. Use Clean up for anything bigger.")
        MainButton("Done", Modifier.fillMaxWidth(), onClick = onClose)
    }
}

@Composable
fun ColumnScope.PortraitPhoto(app: AppModel, base: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val bench = rememberBench(app)
    var p by remember { mutableStateOf(Portrait(smooth = 0.45f, light = 0.15f, eyes = 0.3f)) }
    var faces by remember { mutableStateOf<List<FaceMap>?>(null) }
    var small by remember { mutableStateOf<Bitmap?>(null) }
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    var peek by remember { mutableStateOf(false) }
    LaunchedEffect(base) {
        val s = withContext(Dispatchers.Default) { smaller(base, 1200) }
        small = s
        faces = withContext(Dispatchers.Default) { runCatching { Retouch.faces(base) }.getOrElse { android.util.Log.e("AndroEdit", "Faces", it); emptyList() } }
    }
    LaunchedEffect(faces, p) {
        val f = faces ?: return@LaunchedEffect
        val s = small ?: return@LaunchedEffect
        if (f.isNotEmpty()) shown = withContext(Dispatchers.Default) { Retouch.portrait(s, f, p) }
    }
    StudioBar("Portrait", onClose)
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        (if (peek) small else shown ?: small)?.let { Still(it) }
        if (faces == null) CircularProgressIndicator()
        if (faces?.isEmpty() == true) Hint("No face was found in this photo.", Modifier.align(Alignment.BottomCenter).padding(14.dp))
        if (shown != null) CompareButton(Modifier.align(Alignment.BottomEnd).padding(12.dp)) { peek = it }
        Working(bench.working)
    }
    Desk {
        Column(Modifier.heightIn(max = 236.dp).verticalScroll(rememberScrollState())) {
            LabeledSlider("Smooth skin", p.smooth, 0f..1f, percent(p.smooth)) { p = p.copy(smooth = it) }
            LabeledSlider("Light on the face", p.light, 0f..1f, percent(p.light)) { p = p.copy(light = it) }
            LabeledSlider("Clear eyes", p.eyes, 0f..1f, percent(p.eyes)) { p = p.copy(eyes = it) }
            LabeledSlider("White teeth", p.teeth, 0f..1f, percent(p.teeth)) { p = p.copy(teeth = it) }
            LabeledSlider("Lip colour", p.lips, 0f..1f, percent(p.lips)) { p = p.copy(lips = it) }
            LabeledSlider("Slimmer jaw", p.slim, 0f..1f, percent(p.slim)) { p = p.copy(slim = it) }
            LabeledSlider("Bigger eyes", p.big, 0f..1f, percent(p.big)) { p = p.copy(big = it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton("Cancel", Modifier.weight(1f), quiet = true, onClick = onClose)
            MainButton("Apply", Modifier.weight(1.3f), enabled = !faces.isNullOrEmpty() && !bench.working) { bench.run { onDone(withContext(Dispatchers.Default) { Retouch.portrait(base, faces.orEmpty(), p) }) } }
        }
    }
}

@Composable
private fun Still(b: Bitmap) = Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Photo" }) {
    val r = fitRect(size, b.width.toFloat() / b.height)
    drawImage(b.asImageBitmap(), dstOffset = androidx.compose.ui.unit.IntOffset(r.left.toInt(), r.top.toInt()), dstSize = IntSize(r.width.toInt(), r.height.toInt()))
}

/** Changes light, colour or sharpness only where it's painted. */
@Composable
fun ColumnScope.BrushPhoto(app: AppModel, base: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val bench = rememberBench(app)
    val strokes = remember { MaskStrokes() }
    var tool by remember { mutableStateOf(MaskTool.BRUSH) }
    var brush by remember { mutableFloatStateOf(0.1f) }
    var touch by remember { mutableStateOf(Touch.LIGHTEN) }
    var amount by remember { mutableFloatStateOf(0.6f) }
    val start = remember { base }
    var peek by remember { mutableStateOf(false) }
    StudioBar("Brush", onClose) { UndoRedo(strokes) }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        MaskPad(if (peek) start else base, strokes.list, tool, brush, Modifier.fillMaxSize(), if (strokes.canUndo || base !== start) null else "Choose a change, then paint where you want it.", { brush = it }, "Paint where you want the change") { strokes.add(it) }
        if (base !== start) CompareButton(Modifier.align(Alignment.TopEnd).padding(12.dp)) { peek = it }
        Working(bench.working)
    }
    Desk {
        Chips { Touch.entries.forEach { t -> Choice(t.label, touch == t) { touch = t } } }
        if (touch != Touch.BLUR && touch != Touch.PIXELS) LabeledSlider("Strength", amount, 0.1f..1f, percent(amount)) { amount = it }
        MaskDock(tool) { tool = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton("Done", Modifier.weight(1f), quiet = true, onClick = onClose)
            MainButton("Apply here", Modifier.weight(1.3f), enabled = strokes.hasArea && !bench.working) {
                bench.run {
                    val list = strokes.list.toList()
                    val width = list.filter { it.tool == MaskTool.BRUSH }.maxOfOrNull { it.size } ?: 0.05f
                    onDone(withContext(Dispatchers.Default) { Retouch.touch(base, drawMask(list, base.width, base.height), touch, amount, width) })
                    strokes.clear()
                }
            }
        }
    }
}

/** Pushes parts of the picture with a finger. */
@Composable
fun ColumnScope.ReshapePhoto(app: AppModel, base: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val bench = rememberBench(app)
    var how by remember { mutableStateOf(Push.MOVE) }
    var width by remember { mutableFloatStateOf(0.16f) }
    val small = remember(base) { smaller(base, 1100) }
    var grid by remember { mutableStateOf(FloatArray(Retouch.GRID * Retouch.GRID * 2)) }
    val undo = remember { mutableStateListOf<FloatArray>() }
    var shown by remember { mutableStateOf(small) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var peek by remember { mutableStateOf(false) }
    // Newer positions replace older ones that haven't been drawn yet.
    LaunchedEffect(grid) { shown = withContext(Dispatchers.Default) { Retouch.reshape(small, grid) } }
    StudioBar("Reshape", onClose) { IconButton({ grid = undo.removeAt(undo.lastIndex) }, enabled = undo.isNotEmpty()) { Icon(Icons.Rounded.Undo, "Undo") } }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxSize().semantics { contentDescription = "Drag to reshape" }.pointerInput(small, how, width) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val r = fitRect(androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()), small.width.toFloat() / small.height)
                    fun local(o: Offset) = PointF((o.x - r.left) / r.width, (o.y - r.top) / r.height)
                    var last = local(down.position)
                    undo += grid
                    if (undo.size > 30) undo.removeAt(0)
                    fun step(to: PointF) {
                        val g = grid.copyOf()
                        val tall = small.height.toFloat() / small.width
                        when (how) {
                            Push.MOVE -> { val by = PointF(to.x - last.x, to.y - last.y); val d = kotlin.math.hypot(by.x, by.y * tall); val most = width * 0.3f; if (d > most) { by.x *= most / d; by.y *= most / d }; Retouch.push(g, last, by, width, small.width, small.height) }
                            Push.GROW -> Retouch.scale(g, to, width, 0.035f, small.width, small.height)
                            Push.SHRINK -> Retouch.scale(g, to, width, -0.035f, small.width, small.height)
                            Push.BACK -> Retouch.restore(g, to, width, small.width, small.height)
                        }
                        last = to
                        grid = g
                    }
                    finger = down.position
                    if (how != Push.MOVE) step(last)
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        finger = c.position
                        step(local(c.position))
                    }
                    finger = null
                }
            },
        ) {
            val b = if (peek) small else shown
            val r = fitRect(size, b.width.toFloat() / b.height)
            drawImage(b.asImageBitmap(), dstOffset = androidx.compose.ui.unit.IntOffset(r.left.toInt(), r.top.toInt()), dstSize = IntSize(r.width.toInt(), r.height.toInt()))
            finger?.let { drawCircle(Tone.paper, width * r.width, it, style = Stroke(1.5.dp.toPx())) }
        }
        if (undo.isEmpty()) Hint("Drag to push the picture into shape.", Modifier.align(Alignment.BottomCenter).padding(14.dp))
        else CompareButton(Modifier.align(Alignment.TopEnd).padding(12.dp)) { peek = it }
        Working(bench.working)
    }
    Desk {
        Segments(Push.entries.map { it.label }, how.ordinal, Modifier.fillMaxWidth()) { how = Push.entries[it] }
        LabeledSlider("Size", width, 0.04f..0.4f, percent(width)) { width = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton("Cancel", Modifier.weight(1f), quiet = true, onClick = onClose)
            MainButton("Apply", Modifier.weight(1.3f), enabled = undo.isNotEmpty() && !bench.working) { bench.run { onDone(withContext(Dispatchers.Default) { Retouch.reshape(base, grid) }) } }
        }
    }
}

/** Freehand lines on top of the photo. They stay separate, so they can be changed later. */
@Composable
fun ColumnScope.DrawPhoto(picture: Bitmap?, e: PhotoEdit, painter: LayerPainter, engine: PhotoEngine, onClose: () -> Unit, onDone: (List<Scribble>) -> Unit) {
    var lines by remember { mutableStateOf(e.scribbles) }
    val undone = remember { mutableStateListOf<Scribble>() }
    var pen by remember { mutableStateOf(Pen.PEN) }
    var colour by remember { mutableLongStateOf(0xFFFFFFFF) }
    var width by remember { mutableFloatStateOf(0.012f) }
    var live by remember { mutableStateOf<Scribble?>(null) }
    var version by remember { mutableIntStateOf(0) }
    StudioBar("Draw", onClose) {
        IconButton({ undone += lines.last(); lines = lines.dropLast(1) }, enabled = lines.isNotEmpty()) { Icon(Icons.Rounded.Undo, "Undo last stroke") }
        IconButton({ lines = lines + undone.removeAt(undone.lastIndex) }, enabled = undone.isNotEmpty()) { Icon(Icons.Rounded.Redo, "Redo stroke") }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        val b = picture ?: return@BoxWithConstraints
        val aspect = b.width.toFloat() / b.height
        val wide = maxWidth / maxHeight > aspect
        val w = if (wide) maxHeight * aspect else maxWidth
        val h = if (wide) maxHeight else maxWidth / aspect
        val image = remember(b) { b.asImageBitmap() }
        Canvas(
            Modifier.size(w, h).semantics { contentDescription = "Draw on the photo" }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.pointerInput(pen, colour, width) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val points = ArrayList<Float>()
                    fun add(o: Offset) { points += (o.x / size.width).coerceIn(0f, 1f); points += (o.y / size.height).coerceIn(0f, 1f); live = Scribble(pen, colour, width, points.toFloatArray()); version++ }
                    down.consume()
                    add(down.position)
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        c.historical.forEach { add(it.position) }
                        add(c.position)
                    }
                    live?.let { lines = lines + it; undone.clear() }
                    live = null
                }
            },
        ) {
            version  // read here, so that a growing line is drawn again
            drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            drawIntoCanvas { engine.drawOver(it.nativeCanvas, size.width, size.height, e.copy(scribbles = lines + listOfNotNull(live)), painter) }
        }
        if (lines.isEmpty() && live == null) Hint("Draw with one finger.", Modifier.align(Alignment.BottomCenter).padding(14.dp))
    }
    Desk {
        Segments(Pen.entries.map { it.label }, pen.ordinal, Modifier.fillMaxWidth()) { pen = Pen.entries[it] }
        LabeledSlider("Width", width, 0.003f..0.08f, "${(width * 500).toInt() + 1}") { width = it }
        if (pen != Pen.ERASER) ColourRow("Colour", colour, false) { colour = it }
        MainButton("Done", Modifier.fillMaxWidth()) { onDone(lines) }
    }
}
