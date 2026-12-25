package com.androedit.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import com.androedit.media.Grades
import com.androedit.media.LayerPainter
import com.androedit.media.MediaProbe
import com.androedit.media.QuickTools
import com.androedit.media.RegionRemover
import com.androedit.model.Adjust
import com.androedit.model.Band
import com.androedit.model.Curves
import com.androedit.model.Grade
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
    val look: String = Looks.ORIGINAL, val strength: Float = 1f, val adjust: Adjust = Adjust(), val curves: Curves = Curves(), val bands: List<Band> = emptyList(), val straighten: Float = 0f, val flipV: Boolean = false, val layers: List<Layer> = emptyList(),
) {
    /** The photo with everything except text and stickers applied. */
    fun flat(): Bitmap {
        val x = (crop.left * base.width).toInt().coerceIn(0, base.width - 1)
        val y = (crop.top * base.height).toInt().coerceIn(0, base.height - 1)
        val w = (crop.width * base.width).toInt().coerceIn(1, base.width - x)
        val h = (crop.height * base.height).toInt().coerceIn(1, base.height - y)
        val m = Matrix().apply { postScale(if (flip) -1f else 1f, if (flipV) -1f else 1f); postRotate(turns * 90f) }
        var shaped = Bitmap.createBitmap(base, x, y, w, h, m, true)
        if (straighten != 0f) {
            // Turned and enlarged just enough that no empty corners show.
            val a = Math.toRadians(abs(straighten).toDouble())
            val sw = shaped.width.toDouble()
            val sh = shaped.height.toDouble()
            val k = max((sw * kotlin.math.cos(a) + sh * kotlin.math.sin(a)) / sw, (sw * kotlin.math.sin(a) + sh * kotlin.math.cos(a)) / sh).toFloat()
            val turned = Bitmap.createBitmap(shaped.width, shaped.height, Bitmap.Config.ARGB_8888)
            BitmapCanvas(turned).apply { translate(shaped.width / 2f, shaped.height / 2f); rotate(straighten); scale(k, k); translate(-shaped.width / 2f, -shaped.height / 2f); drawBitmap(shaped, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) }
            shaped = turned
        }
        val out = Grades.apply(shaped, Grade(Looks.matrixFor(look, strength, adjust), adjust, curves, bands), adjust)
        // Never the original itself, because text is drawn on top of the result.
        return if (out !== base && out.isMutable) out else out.copy(Bitmap.Config.ARGB_8888, true)
    }
}

private enum class PhotoTool { CROP, STRAIGHTEN, LOOKS, ADJUST, TEXT, STICKER, CLEAN }

@Composable
fun PhotoScreen(app: AppModel, screen: Screen.Photo) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val painter = remember { LayerPainter(context) }
    var edit by remember { mutableStateOf<PhotoEdit?>(null) }
    val undo = remember { mutableStateListOf<PhotoEdit>() }
    var tool by remember { mutableStateOf<PhotoTool?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var lastKey by remember { mutableStateOf<String?>(null) }
    var adjustTab by remember { mutableIntStateOf(0) }
    var textTab by remember { mutableIntStateOf(0) }

    fun change(key: String? = null, f: (PhotoEdit) -> PhotoEdit) {
        val e = edit ?: return
        if (key == null || key != lastKey) { undo += e; if (undo.size > 40) undo.removeAt(0) }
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

    var original by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        if (tool != PhotoTool.CLEAN) StudioBar("Edit photo", { app.back() }) {
            IconButton({ edit = undo.removeAt(undo.lastIndex); lastKey = null }, enabled = undo.isNotEmpty()) { Icon(Icons.Rounded.Undo, "Undo") }
            MainButton("Save", Modifier.padding(end = 8.dp).height(40.dp), enabled = e != null) {
                val now = edit ?: return@MainButton
                app.start("Saving the photo") {
                    val out = withContext(Dispatchers.Default) {
                        now.flat().also { painter.draw(BitmapCanvas(it), it.width.toFloat(), it.height.toFloat(), now.layers, 0, animate = false) }
                    }
                    Finished(QuickTools.saveBitmap(context, out, "Photo"), Gallery.Kind.IMAGE)
                }
            }
        }
        if (e == null) { Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }

        when (tool) {
            PhotoTool.CROP -> {
                var ratio by remember { mutableStateOf<Float?>(null) }
                var box by remember { mutableStateOf(e.crop) }
                CropBox(e.base, box, ratio, Modifier.weight(1f).fillMaxWidth()) { box = it }
                CropDesk(e.base, ratio, box, { r, b -> ratio = r; box = b }, { tool = null }) { change { it.copy(crop = box) }; tool = null }
            }
            PhotoTool.CLEAN -> {
                val strokes = remember { MaskStrokes() }
                var brushTool by remember { mutableStateOf(MaskTool.BRUSH) }
                var brush by remember { mutableFloatStateOf(0.06f) }
                var before by remember { mutableStateOf<Bitmap?>(null) }
                var peek by remember { mutableStateOf(false) }
                StudioBar("Clean up", { tool = null }) { UndoRedo(strokes) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    MaskPad(before?.takeIf { peek } ?: e.base, strokes.list, brushTool, brush, Modifier.fillMaxSize(), if (strokes.canUndo) null else if (before == null) "Paint over what you want gone. Two fingers zoom." else "Anything else? Paint over it.", { brush = it }) { strokes.add(it) }
                    if (before != null) CompareButton(Modifier.align(Alignment.TopEnd).padding(12.dp)) { peek = it }
                    if (working) Box(Modifier.fillMaxSize().background(Tone.ink.copy(alpha = 0.6f)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                Desk {
                    MaskDock(brushTool) { brushTool = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MainButton("Done", Modifier.weight(1f), quiet = true) { tool = null }
                        MainButton("Remove it", Modifier.weight(1.3f), enabled = strokes.hasArea && !working) {
                            working = true
                            val was = e.base
                            scope.launch {
                                try {
                                    val mask = withContext(Dispatchers.Default) { drawMask(strokes.list.toList(), was.width, was.height) }
                                    val done = RegionRemover.photo(context, was, mask)
                                    change { it.copy(base = done) }
                                    if (before == null) before = was
                                    strokes.clear()
                                } catch (x: IllegalStateException) { app.message = "That area is too large to clean." } finally { working = false }
                            }
                        }
                    }
                }
            }
            else -> {
                val start = undo.firstOrNull()?.base ?: e.base
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    PhotoStage(if (original) start else shown, if (original) e.copy(layers = emptyList()) else e, painter, if (original) null else picked, Modifier.fillMaxSize(), { picked = it; if (it == null) tool = null }) { f -> layer("place", f) }
                    if (undo.isNotEmpty()) CompareButton(Modifier.align(Alignment.BottomEnd).padding(12.dp)) { original = it }
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Tone.bench).navigationBarsPadding()) {
                    val current = e.layers.find { it.id == picked }
                    if (tool != null) Column(Modifier.heightIn(max = 290.dp).verticalScroll(rememberScrollState(), enabled = tool != PhotoTool.STICKER && !(tool == PhotoTool.TEXT && textTab == 1)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Box(Modifier.align(Alignment.End)) { DoneButton { tool = null } }
                        when (tool) {
                            PhotoTool.LOOKS -> {
                                LookStrip(remember(e.base) { Bitmap.createScaledBitmap(e.base, 160, max(1, 160 * e.base.height / e.base.width), true) }, e.look) { id -> change { it.copy(look = id) } }
                                if (e.look != Looks.ORIGINAL) LabeledSlider("Strength", e.strength, 0f..1f, "${(e.strength * 100).toInt()}%") { v -> change("look") { it.copy(strength = v) } }
                            }
                            PhotoTool.STRAIGHTEN -> {
                                LabeledSlider("Straighten", e.straighten, -45f..45f, "%.1f°".format(e.straighten)) { v -> change("straighten") { it.copy(straighten = if (v in -0.4f..0.4f) 0f else v) } }
                                TurnDock(e.flip, e.flipV, { by -> change { it.copy(turns = (it.turns + by / 90 + 4) % 4) } }, { change { it.copy(flip = !it.flip) } }, { change { it.copy(flipV = !it.flipV) } })
                            }
                            PhotoTool.ADJUST -> {
                                Tabs(listOf("Basic", "Curves", "Colours"), adjustTab) { adjustTab = it }
                                when (adjustTab) {
                                    0 -> AdjustDials(e.adjust, { change { it.copy(adjust = Grades.auto(it.base)) } }) { a -> change("adjust") { it.copy(adjust = a) } }
                                    1 -> CurveEditor(e.curves) { v -> change("curves") { it.copy(curves = v) } }
                                    else -> BandEditor(e.bands) { v -> change("bands") { it.copy(bands = v) } }
                                }
                            }
                            PhotoTool.TEXT -> if (current != null) {
                                val names = TextTab.entries.dropLast(1)
                                Tabs(names.map { it.label }, textTab) { textTab = it }
                                when (names[textTab]) {
                                    TextTab.WRITE -> OutlinedTextField(current.text, { t -> layer("text") { it.copy(text = t) } }, Modifier.fillMaxWidth(), maxLines = 3)
                                    TextTab.STYLES -> TextStylePicker(painter, current) { key, f -> layer(key, f) }
                                    TextTab.FONT -> FontPicker(current, { key, f -> layer(key, f) }) { app.message = it }
                                    TextTab.COLOUR -> TextColours(current) { key, f -> layer(key, f) }
                                    else -> TextLayout(current) { key, f -> layer(key, f) }
                                }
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
                            ToolButton(Icons.AutoMirrored.Rounded.RotateRight, "Straighten") { tool = PhotoTool.STRAIGHTEN }
                            ToolButton(Icons.Rounded.Palette, "Filters") { tool = PhotoTool.LOOKS }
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
