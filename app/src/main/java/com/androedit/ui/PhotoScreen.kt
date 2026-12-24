package com.androedit.ui

import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.androedit.media.Gallery
import com.androedit.media.LayerPainter
import com.androedit.media.MediaProbe
import com.androedit.media.QuickTools
import com.androedit.media.RegionRemover
import com.androedit.model.Adjust
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Looks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

private data class PhotoEdit(
    val base: Bitmap, val crop: com.androedit.model.Box = com.androedit.model.Box(), val turns: Int = 0, val flip: Boolean = false,
    val look: String = Looks.ORIGINAL, val strength: Float = 1f, val adjust: Adjust = Adjust(), val layers: List<Layer> = emptyList(),
) {
    /** The photo with everything except text and stickers applied. */
    fun flat(): Bitmap {
        val x = (crop.left * base.width).toInt().coerceIn(0, base.width - 1)
        val y = (crop.top * base.height).toInt().coerceIn(0, base.height - 1)
        val w = (crop.width * base.width).toInt().coerceIn(1, base.width - x)
        val h = (crop.height * base.height).toInt().coerceIn(1, base.height - y)
        val m = Matrix().apply { if (flip) postScale(-1f, 1f); postRotate(turns * 90f) }
        val shaped = Bitmap.createBitmap(base, x, y, w, h, m, true)
        val out = Bitmap.createBitmap(shaped.width, shaped.height, Bitmap.Config.ARGB_8888)
        BitmapCanvas(out).drawBitmap(shaped, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(Looks.matrixFor(look, strength, adjust).toAndroid()) })
        return out
    }
}

private enum class PhotoTool { CROP, LOOKS, ADJUST, TEXT, STICKER, CLEAN }

@Composable
fun PhotoScreen(app: AppModel, screen: Screen.Photo) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val painter = remember { LayerPainter(context) }
    var edit by remember { mutableStateOf<PhotoEdit?>(null) }
    val undo = remember { mutableStateListOf<PhotoEdit>() }
    var tool by remember { mutableStateOf<PhotoTool?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lastKey by remember { mutableStateOf<String?>(null) }

    fun change(key: String? = null, f: (PhotoEdit) -> PhotoEdit) {
        val e = edit ?: return
        if (key == null || key != lastKey) { undo += e; if (undo.size > 20) undo.removeAt(0) }
        lastKey = key
        edit = f(e)
    }
    fun layer(key: String? = null, f: (Layer) -> Layer) = change(key) { e -> e.copy(layers = e.layers.map { if (it.id == picked) f(it) else it }) }

    LaunchedEffect(screen.uri) {
        val b = withContext(Dispatchers.IO) { runCatching { MediaProbe.loadBitmap(context, screen.uri, 3000) }.getOrNull() }
        if (b == null) { app.message = "Android couldn't open that photo."; app.back() } else edit = PhotoEdit(b.copy(Bitmap.Config.ARGB_8888, true))
    }
    BackHandler { when { tool != null -> tool = null; picked != null -> picked = null; else -> app.back() } }

    val e = edit
    val shown by produceState<Bitmap?>(null, e?.copy(layers = emptyList())) { value = e?.let { withContext(Dispatchers.Default) { it.flat() } } }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        TopBar("Edit photo", { app.back() }) {
            IconButton({ edit = undo.removeAt(undo.lastIndex); lastKey = null }, enabled = undo.isNotEmpty() && !busy) { Icon(Icons.Rounded.Undo, "Undo") }
            Button({
                val now = edit ?: return@Button
                app.start("Saving the photo") {
                    val out = withContext(Dispatchers.Default) {
                        now.flat().also { painter.draw(BitmapCanvas(it), it.width.toFloat(), it.height.toFloat(), now.layers, 0, animate = false) }
                    }
                    Finished(QuickTools.saveBitmap(context, out, "Photo"), Gallery.Kind.IMAGE)
                }
            }, Modifier.padding(horizontal = 8.dp), enabled = e != null && !busy) { Text("Save") }
        }
        if (e == null || busy) { Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }

        when (tool) {
            PhotoTool.CROP -> {
                var ratio by remember { mutableStateOf<Float?>(null) }
                var box by remember { mutableStateOf(e.crop) }
                CropBox(e.base, box, ratio, Modifier.weight(1f).fillMaxWidth()) { box = it }
                Column(Modifier.background(Tone.bench).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CROP_RATIOS.forEach { (n, r) -> Choice(n, ratio == r) { ratio = r; if (r != null) box = centredBox(e.base.width.toFloat() / e.base.height, r) } }
                    }
                    Button({ change { it.copy(crop = box) }; tool = null }, Modifier.fillMaxWidth()) { Text("Apply crop") }
                }
            }
            PhotoTool.CLEAN -> {
                val strokes = remember { mutableStateListOf<MaskStroke>() }
                var brushTool by remember { mutableStateOf(MaskTool.BRUSH) }
                var brush by remember { mutableFloatStateOf(0.05f) }
                MaskPad(e.base, strokes, brushTool, brush, Modifier.weight(1f).fillMaxWidth()) { strokes += it }
                Column(Modifier.background(Tone.bench).padding(16.dp)) {
                    MaskTools(brushTool, brush, strokes, { brushTool = it }, { brush = it })
                    Button({
                        busy = true
                        val mask = drawMask(strokes.toList(), e.base.width, e.base.height)
                        scope.launch {
                            try {
                                val done = RegionRemover.photo(e.base, mask)
                                change { it.copy(base = done) }
                                tool = null
                            } catch (x: IllegalStateException) { app.message = "That area is too large to clean." } finally { busy = false }
                        }
                    }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = strokes.any { it.tool != MaskTool.ERASE }) { Text("Remove it") }
                }
            }
            else -> {
                PhotoStage(shown, e, painter, picked, Modifier.weight(1f).fillMaxWidth(), { picked = it; if (it == null) tool = null }) { f -> layer("place", f) }
                Column(Modifier.fillMaxWidth().background(Tone.bench)) {
                    val current = e.layers.find { it.id == picked }
                    if (tool != null) Column(Modifier.heightIn(max = 290.dp).verticalScroll(rememberScrollState(), enabled = tool != PhotoTool.STICKER).padding(horizontal = 16.dp, vertical = 8.dp)) {
                        TextButton({ tool = null }, Modifier.align(Alignment.End)) { Text("Done") }
                        when (tool) {
                            PhotoTool.LOOKS -> {
                                LookStrip(remember(e.base) { Bitmap.createScaledBitmap(e.base, 160, max(1, 160 * e.base.height / e.base.width), true) }, e.look) { id -> change { it.copy(look = id) } }
                                if (e.look != Looks.ORIGINAL) LabeledSlider("Strength", e.strength, 0f..1f, "${(e.strength * 100).toInt()}%") { v -> change("look") { it.copy(strength = v) } }
                            }
                            PhotoTool.ADJUST -> AdjustSliders(e.adjust) { a -> change("adjust") { it.copy(adjust = a) } }
                            PhotoTool.TEXT -> if (current != null) {
                                OutlinedTextField(current.text, { t -> layer("text") { it.copy(text = t) } }, Modifier.fillMaxWidth(), maxLines = 3)
                                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    com.androedit.model.TypeFace.entries.forEach { f -> Choice(f.label, current.face == f) { layer { it.copy(face = f) } } }
                                }
                                LayerStyle(current) { key, f -> layer(key, f) }
                            }
                            PhotoTool.STICKER -> StickerGrid { s ->
                                val l = Layer(kind = LayerKind.STICKER, startMs = 0, endMs = 1, text = s, size = 0.2f, shadow = false)
                                change { it.copy(layers = it.layers + l) }
                                picked = l.id
                                tool = null
                            }
                            else -> Unit
                        }
                    } else Row(Modifier.horizontalScroll(rememberScrollState()).padding(6.dp)) {
                        if (current != null) {
                            if (current.kind == LayerKind.TEXT) ToolButton(Icons.Rounded.TextFields, "Edit") { tool = PhotoTool.TEXT }
                            ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert) { change { x -> x.copy(layers = x.layers.filter { it.id != picked }) }; picked = null }
                        } else {
                            ToolButton(Icons.Rounded.Crop, "Crop") { tool = PhotoTool.CROP }
                            ToolButton(Icons.AutoMirrored.Rounded.RotateRight, "Turn") { change { it.copy(turns = (it.turns + 1) % 4) } }
                            ToolButton(Icons.Rounded.Flip, "Flip") { change { it.copy(flip = !it.flip) } }
                            ToolButton(Icons.Rounded.Palette, "Looks") { tool = PhotoTool.LOOKS }
                            ToolButton(Icons.Rounded.Tune, "Adjust") { tool = PhotoTool.ADJUST }
                            ToolButton(Icons.Rounded.TextFields, "Text") {
                                val l = Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 1, text = "Your text")
                                change { it.copy(layers = it.layers + l) }
                                picked = l.id
                                tool = PhotoTool.TEXT
                            }
                            ToolButton(Icons.Rounded.EmojiEmotions, "Sticker") { tool = PhotoTool.STICKER }
                            ToolButton(Icons.Rounded.CleaningServices, "Clean up", tint = Tone.pencil) { tool = PhotoTool.CLEAN }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoStage(shown: Bitmap?, e: PhotoEdit, painter: LayerPainter, picked: String?, modifier: Modifier, onPick: (String?) -> Unit, onPlace: ((Layer) -> Layer) -> Unit) {
    val b = shown ?: return Box(modifier)
    val layers by androidx.compose.runtime.rememberUpdatedState(e.layers)
    val chosen by androidx.compose.runtime.rememberUpdatedState(picked)
    val place by androidx.compose.runtime.rememberUpdatedState(onPlace)
    val pick by androidx.compose.runtime.rememberUpdatedState(onPick)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val aspect = b.width.toFloat() / b.height
        val wide = maxWidth / maxHeight > aspect
        val w = if (wide) maxHeight * aspect else maxWidth
        val h = if (wide) maxHeight else maxWidth / aspect
        val image = remember(b) { b.asImageBitmap() }
        Canvas(
            Modifier.size(w, h)
                .pointerInput(aspect) {
                    detectTapGestures { o ->
                        val x = o.x / size.width
                        val y = o.y / size.height
                        pick(layers.lastOrNull { val (hw, hh) = painter.halfExtent(it); abs(x - it.x) < max(0.05f, hw) && abs(y - it.y) / aspect < max(0.05f, hh) }?.id)
                    }
                }
                .pointerInput(aspect) {
                    detectTransformGestures { _, pan, zoom, turn ->
                        if (chosen != null) place {
                            it.copy(x = (it.x + pan.x / size.width).coerceIn(0f, 1f), y = (it.y + pan.y / size.height).coerceIn(0f, 1f), size = (it.size * zoom).coerceIn(0.02f, 2f), rotation = it.rotation + turn)
                        }
                    }
                },
        ) {
            drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, size.height, e.layers, 0, animate = false) }
            e.layers.find { it.id == picked }?.let { l ->
                val (hw, hh) = painter.halfExtent(l)
                val c = Offset(l.x * size.width, l.y * size.height)
                rotate(l.rotation, c) { drawRect(Tone.pencil, Offset(c.x - hw * size.width, c.y - hh * size.width), Size(2 * hw * size.width, 2 * hh * size.width), style = Stroke(1.5.dp.toPx())) }
            }
        }
    }
}
