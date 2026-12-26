package com.androedit.ui

import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Deblur
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.FilterFrames
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.androedit.media.Behind
import com.androedit.media.Detail
import com.androedit.media.Edge
import com.androedit.media.Film
import com.androedit.media.Focus
import com.androedit.media.FocusMode
import com.androedit.media.FxThumbs
import com.androedit.media.Gallery
import com.androedit.media.Grades
import com.androedit.media.LayerPainter
import com.androedit.media.MediaProbe
import com.androedit.media.PhotoEdit
import com.androedit.media.PhotoEngine
import com.androedit.media.PhotoFile
import com.androedit.media.QuickTools
import com.androedit.media.Recipe
import com.androedit.media.Surround
import com.androedit.model.Adjust
import com.androedit.model.Blend
import com.androedit.model.Curves
import com.androedit.model.KeyMode
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Looks
import com.androedit.model.VideoFx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class PhotoTool { CROP, STRAIGHTEN, LOOKS, ADJUST, EFFECTS, BLUR, BACK, PORTRAIT, BRUSH, HEAL, CLEAN, RESHAPE, DRAW, FRAME, TEXT, STICKER, LAYER, MORE }

/** Longest side of a photo while it's being edited, and of what is saved. */
const val PHOTO_SIDE = 3200

@Composable
fun PhotoScreen(app: AppModel, screen: Screen.Photo) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val painter = remember { LayerPainter(context).apply { blends = true; side = 2400 } }
    val engine = remember { PhotoEngine(context) }
    var edit by remember { mutableStateOf<PhotoEdit?>(null) }
    var first by remember { mutableStateOf<Bitmap?>(null) }
    var saved by remember { mutableStateOf<PhotoEdit?>(null) }
    var leaving by remember { mutableStateOf(false) }
    val undo = remember { mutableStateListOf<PhotoEdit>() }
    val redo = remember { mutableStateListOf<PhotoEdit>() }
    var tool by remember { mutableStateOf<PhotoTool?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var lastKey by remember { mutableStateOf<String?>(null) }
    var textTab by remember { mutableIntStateOf(0) }
    var file by rememberSaveable { mutableStateOf(PhotoFile.JPEG) }

    fun change(key: String? = null, f: (PhotoEdit) -> PhotoEdit) {
        val e = edit ?: return
        // A slider moved for one sticker and then for another is two steps.
        val step = key?.let { "$it $tool $picked" }
        if (step == null || step != lastKey) {
            undo += e
            redo.clear()
            // Every retouched version is a whole photo in memory, so only the latest few are kept.
            while (undo.size > 40 || undo.map { System.identityHashCode(it.base) }.distinct().size > 4) undo.removeAt(0)
        }
        lastKey = step
        edit = f(e)
    }
    fun recipe(key: String? = null, f: (Recipe) -> Recipe) = change(key) { it.copy(recipe = f(it.recipe)) }
    fun layer(key: String? = null, f: (Layer) -> Layer) = change(key) { e -> e.copy(layers = e.layers.map { if (it.id == picked) f(it) else it }) }
    fun retouched(b: Bitmap) = change { it.copy(base = b) }

    LaunchedEffect(screen.uri) {
        val b = withContext(Dispatchers.IO) { runCatching { MediaProbe.loadBitmap(context, screen.uri, PHOTO_SIDE) }.getOrNull() }
        if (b == null) { app.message = "Android couldn't open that photo."; app.back() } else {
            first = if (b.config == Bitmap.Config.ARGB_8888 && b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true)
            edit = PhotoEdit(first!!)
            saved = edit
        }
    }
    fun leave() { if (edit == null || edit == saved) app.back() else leaving = true }
    BackHandler { when { tool != null -> tool = null; picked != null -> picked = null; else -> leave() } }
    if (leaving) ConfirmDialog("Leave without saving?", "Your changes to this photo would be lost.", "Leave", { leaving = false }) { app.back() }

    val e = edit
    // While a blur is being placed, the picture is shown without its border, so that places match.
    val wanted = e?.copy(layers = emptyList(), scribbles = emptyList())?.let { if (tool == PhotoTool.BLUR) it.copy(recipe = it.recipe.copy(surround = Surround())) else it }
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    Follow(wanted) { w ->
        try { if (w != null) shown = engine.preview(w) } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) {
            android.util.Log.e("AndroEdit", "Photo preview failed", x)
            app.message = "That couldn't be applied to this photo."
        }
    }

    val addPhoto = rememberPicker(1, PickVisualMedia.ImageOnly) { l ->
        val n = Layer(kind = LayerKind.IMAGE, startMs = 0, endMs = 1, uri = l.first().toString(), size = 0.6f)
        scope.launch {
            // Loaded before it's shown, so that drawing never has to wait for it.
            if (withContext(Dispatchers.IO) { painter.image(n.uri) } == null) { app.message = "Android couldn't open that photo."; return@launch }
            change { it.copy(layers = it.layers + n) }
            picked = n.id
            tool = PhotoTool.LAYER
        }
    }
    val backPicture = rememberPicker(1, PickVisualMedia.ImageOnly) { l -> change { it.copy(background = it.background.copy(kind = Behind.PICTURE, uri = l.first().toString())) } }
    val many = rememberPicker(30, PickVisualMedia.ImageOnly) { uris -> edit?.recipe?.let { r -> app.start("Editing ${uris.size} photos") { p -> editMany(context, uris, r, file, p) } } }

    // Cutting somebody out of an added photo takes a moment, and can't be done while drawing.
    var ready by remember { mutableIntStateOf(0) }
    LaunchedEffect(e?.layers?.filter { it.kind == LayerKind.IMAGE }?.map { Triple(it.uri, it.cutout, it.mask) }) {
        withContext(Dispatchers.Default) { edit?.layers?.forEach { l -> runCatching { painter.prepare(l) } } }
        ready++
    }

    var original by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        if (e == null) { StudioBar("Edit photo", { app.back() }); Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        when (tool) {
            PhotoTool.CROP -> {
                var ratio by remember { mutableStateOf<Float?>(null) }
                var box by remember { mutableStateOf(e.crop) }
                StudioBar("Crop", { tool = null })
                CropBox(e.base, box, ratio, Modifier.weight(1f).fillMaxWidth()) { box = it }
                CropDesk(e.base, ratio, box, { r, b -> ratio = r; box = b }, { tool = null }) { change { it.copy(crop = box) }; tool = null }
                return@Column
            }
            PhotoTool.CLEAN -> { CleanPhoto(app, e.base, { tool = null }, ::retouched); return@Column }
            PhotoTool.HEAL -> { HealPhoto(app, e.base, { tool = null }, ::retouched); return@Column }
            PhotoTool.PORTRAIT -> { PortraitPhoto(app, e.base, { tool = null }) { b -> retouched(b); tool = null }; return@Column }
            PhotoTool.BRUSH -> { BrushPhoto(app, e.base, { tool = null }, ::retouched); return@Column }
            PhotoTool.RESHAPE -> { ReshapePhoto(app, e.base, { tool = null }) { b -> retouched(b); tool = null }; return@Column }
            PhotoTool.DRAW -> { DrawPhoto(shown, e, painter, engine, { tool = null }) { s -> change { it.copy(scribbles = s) }; tool = null }; return@Column }
            else -> Unit
        }
        StudioBar("Edit photo", ::leave) {
            IconButton({ edit?.let { redo += it }; edit = undo.removeAt(undo.lastIndex); lastKey = null }, enabled = undo.isNotEmpty()) { Icon(Icons.Rounded.Undo, "Undo") }
            IconButton({ edit?.let { undo += it }; edit = redo.removeAt(redo.lastIndex); lastKey = null }, enabled = redo.isNotEmpty()) { Icon(Icons.Rounded.Redo, "Redo") }
            MainButton("Save", Modifier.padding(end = 8.dp).height(40.dp)) {
                val now = edit ?: return@MainButton
                val kind = if (now.background.kind == Behind.NOTHING && file == PhotoFile.JPEG) PhotoFile.PNG else file
                app.start("Saving the photo") { val done = Finished(QuickTools.saveBitmap(context, engine.full(now, painter), "Photo", kind), Gallery.Kind.IMAGE); saved = now; done }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val start = first ?: e.base
            PhotoStage(
                if (original) start else shown, if (original) PhotoEdit(start) else if (tool == PhotoTool.BLUR) e.copy(layers = emptyList(), scribbles = emptyList()) else e, painter, engine, ready, if (original) null else picked, tool == PhotoTool.BLUR, Modifier.fillMaxSize(),
                { picked = it; if (it == null) { if (tool == PhotoTool.TEXT || tool == PhotoTool.LAYER) tool = null } }, { f -> layer("place", f) }, { f -> change("focus") { it.copy(focus = f(it.focus)) } },
            )
            if (undo.isNotEmpty()) CompareButton(Modifier.align(Alignment.BottomEnd).padding(12.dp)) { original = it }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Tone.bench).navigationBarsPadding()) {
            val current = e.layers.find { it.id == picked }
            if (tool == null) { ToolStrip(current, { tool = it }, addPhoto, {
                val l = Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 1, text = "Your text")
                change { it.copy(layers = it.layers + l) }
                picked = l.id
                tool = PhotoTool.TEXT
            }) { change { x -> x.copy(layers = x.layers.filter { it.id != picked }) }; picked = null }; return@Column }
            val ownScroll = tool == PhotoTool.STICKER || tool == PhotoTool.EFFECTS || (tool == PhotoTool.TEXT && textTab == 1)
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState(), enabled = !ownScroll).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Box(Modifier.align(Alignment.End)) { DoneButton { tool = null } }
                val r = e.recipe
                when (tool) {
                    PhotoTool.LOOKS -> {
                        LookStrip(remember(e.base) { Bitmap.createScaledBitmap(e.base, 160, max(1, 160 * e.base.height / e.base.width), true) }, r.look) { id -> recipe { it.copy(look = id) } }
                        if (r.look != Looks.ORIGINAL) LabeledSlider("Strength", r.strength, 0f..1f, percent(r.strength)) { v -> recipe("look") { it.copy(strength = v) } }
                    }
                    PhotoTool.STRAIGHTEN -> {
                        LabeledSlider("Straighten", e.straighten, -45f..45f, "%.1f°".format(e.straighten)) { v -> change("straighten") { it.copy(straighten = if (v in -0.4f..0.4f) 0f else v) } }
                        LabeledSlider("Tilt up or down", e.tiltV, -1f..1f, signed(e.tiltV)) { v -> change("tiltV") { it.copy(tiltV = near0(v)) } }
                        LabeledSlider("Tilt left or right", e.tiltH, -1f..1f, signed(e.tiltH)) { v -> change("tiltH") { it.copy(tiltH = near0(v)) } }
                        TurnDock(e.flip, e.flipV, { by -> change { it.copy(turns = (it.turns + by / 90 + 4) % 4) } }, { change { it.copy(flip = !it.flip) } }, { change { it.copy(flipV = !it.flipV) } })
                    }
                    PhotoTool.ADJUST -> AdjustPhoto(r, { recipe { it.copy(adjust = Grades.auto(e.base)) } }, ::recipe)
                    PhotoTool.EFFECTS -> EffectsPhoto(e.base, r) { key, f -> recipe(key, f) }
                    PhotoTool.BLUR -> {
                        val f = e.focus
                        fun set(key: String?, n: Focus) = change(key) { it.copy(focus = n) }
                        Segments(FocusMode.entries.map { it.label }, f.mode.ordinal, Modifier.fillMaxWidth()) { i -> set(null, f.copy(mode = FocusMode.entries[i])) }
                        if (f.mode == FocusMode.NONE) Note("Keeps people or one spot sharp and blurs the rest, like a portrait lens.") else {
                            LabeledSlider("Blur", f.blur, 0.05f..1f, percent(f.blur)) { set("blur", f.copy(blur = it)) }
                            LabeledSlider("Glowing lights", f.lights, 0f..1f, percent(f.lights)) { set("lights", f.copy(lights = it)) }
                            if (f.mode != FocusMode.PERSON) {
                                LabeledSlider("Sharp area", f.size, 0.1f..1.4f, percent(f.size)) { set("focusSize", f.copy(size = it)) }
                                if (f.mode == FocusMode.BAND) LabeledSlider("Angle", f.turn, -90f..90f, "${f.turn.roundToInt()}°") { set("focusTurn", f.copy(turn = it)) }
                                Note("Drag on the picture to move the sharp area. Pinch to resize it.")
                            }
                        }
                    }
                    PhotoTool.BACK -> {
                        val b = e.background
                        Segments(Behind.entries.map { it.label }, b.kind.ordinal, Modifier.fillMaxWidth()) { i ->
                            if (Behind.entries[i] == Behind.PICTURE && b.uri.isEmpty()) backPicture() else change { it.copy(background = b.copy(kind = Behind.entries[i])) }
                        }
                        when (b.kind) {
                            Behind.COLOUR -> ColourRow("Colour", b.colour, false) { v -> change { it.copy(background = b.copy(colour = v)) } }
                            Behind.PICTURE -> Chips { Choice("Another picture", false) { backPicture() } }
                            Behind.NOTHING -> Note("Saved as a PNG, so the background stays see-through.")
                            else -> Note("Finds the people in the photo and replaces what is behind them.")
                        }
                    }
                    PhotoTool.FRAME -> FramePhoto(r.surround) { key, s -> recipe(key) { it.copy(surround = s) } }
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
                    PhotoTool.STICKER -> StickerGrid { s, c ->
                        val l = Layer(kind = LayerKind.STICKER, startMs = 0, endMs = 1, text = s, size = 0.2f, color = c, shadow = false)
                        change { it.copy(layers = it.layers + l) }
                        picked = l.id
                        tool = null
                    }
                    PhotoTool.LAYER -> if (current != null) LayerPhoto(painter, e, current, ::layer, { f -> change { it.copy(layers = f(it.layers)) } }) { picked = it }
                    PhotoTool.MORE -> {
                        Chips {
                            Choice("Copy this look", false) { PhotoEngine.copied = r; app.message = "Copied. Open another photo and paste it." }
                            if (PhotoEngine.copied != null) Choice("Paste the look", false) { PhotoEngine.copied?.let { c -> recipe { c } } }
                            Choice("Use on more photos", false) { many() }
                            Choice("Start again", false) { change { PhotoEdit(first ?: it.base) }; picked = null }
                        }
                        Label("Save as")
                        Segments(PhotoFile.entries.map { it.label }, file.ordinal, Modifier.fillMaxWidth()) { file = PhotoFile.entries[it] }
                        Note(file.about + ".")
                    }
                    else -> Unit
                }
            }
        }
    }
}

private fun near0(v: Float) = if (v in -0.03f..0.03f) 0f else v
internal fun signed(v: Float) = (v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" }

private suspend fun editMany(context: android.content.Context, uris: List<Uri>, r: Recipe, file: PhotoFile, onProgress: (Float) -> Unit): Finished {
    val engine = PhotoEngine(context)
    val painter = LayerPainter(context)
    var last: Uri? = null
    var bad = 0
    uris.forEachIndexed { i, u ->
        try {
            val b = withContext(Dispatchers.IO) { MediaProbe.loadBitmap(context, u, PHOTO_SIDE) }
            last = QuickTools.saveBitmap(context, engine.full(PhotoEdit(b, recipe = r), painter), "Photo", file)
        } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { bad++ }
        onProgress((i + 1f) / uris.size)
    }
    return Finished(last ?: throw java.io.IOException("None of these photos could be opened."), Gallery.Kind.IMAGE, "${uris.size - bad} photos saved" + if (bad > 0) ". $bad couldn't be opened." else ". This is the last one.")
}

@Composable
private fun ToolStrip(current: Layer?, open: (PhotoTool) -> Unit, addPhoto: () -> Unit, addText: () -> Unit, delete: () -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()).padding(6.dp)) {
    if (current != null) {
        if (current.kind == LayerKind.TEXT) ToolButton(Icons.Rounded.TextFields, "Edit") { open(PhotoTool.TEXT) }
        ToolButton(Icons.Rounded.Layers, "Options") { open(PhotoTool.LAYER) }
        ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert, onClick = delete)
    } else {
        ToolButton(Icons.Rounded.Crop, "Crop") { open(PhotoTool.CROP) }
        ToolButton(Icons.AutoMirrored.Rounded.RotateRight, "Straighten") { open(PhotoTool.STRAIGHTEN) }
        ToolButton(Icons.Rounded.Palette, "Filters") { open(PhotoTool.LOOKS) }
        ToolButton(Icons.Rounded.Tune, "Adjust") { open(PhotoTool.ADJUST) }
        ToolButton(Icons.Rounded.CleaningServices, "Clean up", tint = Tone.pencil) { open(PhotoTool.CLEAN) }
        ToolButton(Icons.Rounded.Healing, "Heal", tint = Tone.pencil) { open(PhotoTool.HEAL) }
        ToolButton(Icons.Rounded.Face, "Portrait") { open(PhotoTool.PORTRAIT) }
        ToolButton(Icons.Rounded.Deblur, "Blur") { open(PhotoTool.BLUR) }
        ToolButton(Icons.Rounded.Wallpaper, "Background") { open(PhotoTool.BACK) }
        ToolButton(Icons.Rounded.AutoAwesome, "Effects") { open(PhotoTool.EFFECTS) }
        ToolButton(Icons.Rounded.Brush, "Brush") { open(PhotoTool.BRUSH) }
        ToolButton(Icons.Rounded.OpenWith, "Reshape") { open(PhotoTool.RESHAPE) }
        ToolButton(Icons.Rounded.Gesture, "Draw") { open(PhotoTool.DRAW) }
        ToolButton(Icons.Rounded.TextFields, "Text", onClick = addText)
        ToolButton(Icons.Rounded.EmojiEmotions, "Sticker") { open(PhotoTool.STICKER) }
        ToolButton(Icons.Rounded.AddPhotoAlternate, "Add photo", onClick = addPhoto)
        ToolButton(Icons.Rounded.FilterFrames, "Frame") { open(PhotoTool.FRAME) }
        ToolButton(Icons.Rounded.MoreHoriz, "More") { open(PhotoTool.MORE) }
    }
}

@Composable
private fun AdjustPhoto(r: Recipe, onAuto: () -> Unit, recipe: (String?, (Recipe) -> Recipe) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Tabs(listOf("Basic", "Detail", "Film", "Curves", "Colours", "Tints"), tab, Modifier.weight(1f)) { tab = it }
        androidx.compose.material3.TextButton({ recipe(null) { it.copy(adjust = Adjust(), curves = Curves(), bands = emptyList(), detail = Detail(), film = Film()) } }) { androidx.compose.material3.Text("Reset") }
    }
    val d = r.detail
    val f = r.film
    when (tab) {
        0 -> AdjustDials(r.adjust, onAuto) { a -> recipe("adjust") { it.copy(adjust = a) } }
        1 -> {
            fun set(n: Detail) = recipe("detail") { it.copy(detail = n) }
            LabeledSlider("Clarity", d.clarity, -1f..1f, signed(d.clarity)) { set(d.copy(clarity = near0(it))) }
            LabeledSlider("Texture", d.texture, -1f..1f, signed(d.texture)) { set(d.copy(texture = near0(it))) }
            LabeledSlider("Dehaze", d.dehaze, -1f..1f, signed(d.dehaze)) { set(d.copy(dehaze = near0(it))) }
            LabeledSlider("HDR look", d.hdr, 0f..1f, percent(d.hdr)) { set(d.copy(hdr = it)) }
            LabeledSlider("Less noise", d.smooth, 0f..1f, percent(d.smooth)) { set(d.copy(smooth = it)) }
        }
        2 -> {
            fun set(n: Film) = recipe("film") { it.copy(film = n) }
            LabeledSlider("Grain", f.grain, 0f..1f, percent(f.grain)) { set(f.copy(grain = it)) }
            LabeledSlider("Grain size", f.size, 0f..1f, percent(f.size)) { set(f.copy(size = it)) }
            LabeledSlider("Glow", f.glow, 0f..1f, percent(f.glow)) { set(f.copy(glow = it)) }
            LabeledSlider("Red halo", f.halation, 0f..1f, percent(f.halation)) { set(f.copy(halation = it)) }
        }
        3 -> CurveEditor(r.curves) { v -> recipe("curves") { it.copy(curves = v) } }
        4 -> BandEditor(r.bands) { v -> recipe("bands") { it.copy(bands = v) } }
        else -> ToneTints(r.adjust) { a -> recipe("adjust") { it.copy(adjust = a) } }
    }
}

@Composable
private fun EffectsPhoto(base: Bitmap, r: Recipe, recipe: (String?, (Recipe) -> Recipe) -> Unit) {
    val tiles = remember(base) { mutableStateMapOf<VideoFx, Bitmap>() }
    LaunchedEffect(base) { runCatching { val s = withContext(Dispatchers.Default) { Bitmap.createScaledBitmap(base, max(1, 320 * base.width / max(base.width, base.height)), max(1, 320 * base.height / max(base.width, base.height)), true) }; FxThumbs.effects(s) { f, b -> tiles[f] = b } } }
    if (r.fx != VideoFx.NONE && r.fx != VideoFx.MIRROR) LabeledSlider("Strength", r.fxStrength, 0f..1f, percent(r.fxStrength)) { v -> recipe("fx") { it.copy(fxStrength = v) } }
    TileGrid(206) {
        items(VideoFx.entries) { f -> Tile(f.label, r.fx == f, onClick = { recipe(null) { it.copy(fx = f) } }) { if (f == VideoFx.NONE) NoneMark() else TilePicture(tiles[f]) } }
    }
}

@Composable
private fun FramePhoto(s: Surround, change: (String?, Surround) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Tabs(listOf("Border", "Shape"), tab) { tab = it }
    if (tab == 0) {
        Chips { Edge.entries.forEach { k -> Choice(k.label, s.edge == k) { change(null, s.copy(edge = k)) } } }
        if (s.edge != Edge.NONE) LabeledSlider("Width", s.width, 0f..1f, percent(s.width)) { change("frame", s.copy(width = it)) }
    } else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        RatioTile("Photo", null, s.ratio == null) { change(null, s.copy(ratio = null)) }
        CROP_RATIOS.drop(1).forEach { (label, k) -> RatioTile(label, k, s.ratio == k) { change(null, s.copy(ratio = k)) } }
    }
    if (s.edge != Edge.NONE || s.ratio != null) {
        Toggle("Blurred photo behind", s.blurred) { change(null, s.copy(blurred = it)) }
        if (!s.blurred && s.edge != Edge.FILM) ColourRow("Colour", s.colour, false) { change(null, s.copy(colour = it)) }
    } else Note("The whole photo fits inside, with nothing cut off.")
}

@Composable
private fun LayerPhoto(painter: LayerPainter, e: PhotoEdit, l: Layer, layer: (String?, (Layer) -> Layer) -> Unit, layers: ((List<Layer>) -> List<Layer>) -> Unit, pick: (String) -> Unit) {
    LabeledSlider("Opacity", l.opacity, 0.05f..1f, percent(l.opacity)) { v -> layer("opacity") { it.copy(opacity = v) } }
    LabeledSlider("Size", l.size, 0.03f..2f, percent(l.size)) { v -> layer("size") { it.copy(size = v) } }
    LabeledSlider("Rotation", ((l.rotation + 180) % 360 + 360) % 360 - 180, -180f..180f, "${l.rotation.roundToInt()}°") { v -> layer("turn") { it.copy(rotation = v) } }
    if (l.kind == LayerKind.STICKER && l.text.startsWith(com.androedit.media.Art.MARK))
        ColourRow("Colour", com.androedit.media.Art.shown(l.color), true) { v -> layer(null) { it.copy(color = com.androedit.media.Art.tint(v)) } }
    if (l.kind == LayerKind.IMAGE) {
        Label("Mix with the photo")
        Chips { Blend.entries.forEach { b -> Choice(b.label, l.blend == b) { layer(null) { it.copy(blend = b) } } } }
        Toggle("Only the people in it", l.cutout.mode == KeyMode.PERSON) { on -> layer(null) { it.copy(cutout = it.cutout.copy(mode = if (on) KeyMode.PERSON else KeyMode.NONE)) } }
    }
    Chips {
        if (l.kind == LayerKind.IMAGE) Choice("Fill the photo", false) { layer(null) { val (hw, hh) = painter.halfExtent(it); val tall = e.base.height.toFloat() / e.base.width; it.copy(x = 0.5f, y = 0.5f, rotation = 0f, size = it.size * max(0.5f / hw, 0.5f * tall / hh)) } }
        Choice("Middle", false) { layer(null) { it.copy(x = 0.5f, y = 0.5f) } }
        Choice("To the front", false) { layers { a -> a.filter { it.id != l.id } + l } }
        Choice("To the back", false) { layers { a -> listOf(l) + a.filter { it.id != l.id } } }
        Choice("Duplicate", false) { val n = l.copy(id = com.androedit.model.newId(), x = min(0.95f, l.x + 0.05f), y = min(0.95f, l.y + 0.05f)); layers { a -> a + n }; pick(n.id) }
    }
}

/** Squares that show where a picture is see-through. */
internal fun Modifier.checkered() = drawBehind {
    val s = 9.dp.toPx()
    drawRect(Color(0xFFBDBDC2))
    for (y in 0..(size.height / s).toInt()) for (x in 0..(size.width / s).toInt()) if ((x + y) % 2 == 0) drawRect(Color(0xFFE6E6EA), Offset(x * s, y * s), Size(min(s, size.width - x * s), min(s, size.height - y * s)))
}

@Composable
private fun PhotoStage(
    shown: Bitmap?, e: PhotoEdit, painter: LayerPainter, engine: PhotoEngine, ready: Int, picked: String?, focusing: Boolean, modifier: Modifier,
    onPick: (String?) -> Unit, onPlace: ((Layer) -> Layer) -> Unit, onFocus: ((Focus) -> Focus) -> Unit,
) {
    val b = shown ?: return Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    val layers by rememberUpdatedState(e.layers)
    val chosen by rememberUpdatedState(picked)
    val place by rememberUpdatedState(onPlace)
    val pick by rememberUpdatedState(onPick)
    val focus by rememberUpdatedState(onFocus)
    val aiming by rememberUpdatedState(focusing && (e.focus.mode == FocusMode.CIRCLE || e.focus.mode == FocusMode.BAND))
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val aspect = b.width.toFloat() / b.height
        val wide = maxWidth / maxHeight > aspect
        val w = if (wide) maxHeight * aspect else maxWidth
        val h = if (wide) maxHeight else maxWidth / aspect
        val image = remember(b) { b.asImageBitmap() }
        Canvas(
            Modifier.size(w, h).semantics { contentDescription = "Photo" }
                .then(if (e.background.kind == Behind.NOTHING) Modifier.checkered() else Modifier)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .pointerInput(aspect) {
                    detectTapGestures { o ->
                        val x = o.x / size.width
                        val y = o.y / size.height
                        if (aiming) focus { it.copy(x = x, y = y) }
                        else pick(layers.lastOrNull { val (hw, hh) = painter.halfExtent(it); abs(x - it.x) < max(0.05f, hw) && abs(y - it.y) / aspect < max(0.05f, hh) }?.id)
                    }
                }
                .pointerInput(aspect) {
                    detectTransformGestures { _, pan, zoom, turn ->
                        if (aiming) focus { it.copy(x = (it.x + pan.x / size.width).coerceIn(0f, 1f), y = (it.y + pan.y / size.height).coerceIn(0f, 1f), size = (it.size * zoom).coerceIn(0.1f, 1.4f), turn = (it.turn + turn).coerceIn(-90f, 90f)) }
                        else if (chosen != null) place {
                            it.copy(x = (it.x + pan.x / size.width).coerceIn(0f, 1f), y = (it.y + pan.y / size.height).coerceIn(0f, 1f), size = (it.size * zoom).coerceIn(0.02f, 2f), rotation = it.rotation + turn)
                        }
                    }
                },
        ) {
            ready  // read here, so that finished cut-outs appear
            drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            drawIntoCanvas { engine.drawOver(it.nativeCanvas, size.width, size.height, e, painter) }
            e.layers.find { it.id == picked }?.let { l ->
                val (hw, hh) = painter.halfExtent(l)
                val c = Offset(l.x * size.width, l.y * size.height)
                rotate(l.rotation, c) { drawRect(Tone.pencil, Offset(c.x - hw * size.width, c.y - hh * size.width), Size(2 * hw * size.width, 2 * hh * size.width), style = Stroke(1.5.dp.toPx())) }
            }
            if (aiming) {
                val f = e.focus
                val c = Offset(f.x * size.width, f.y * size.height)
                val r = f.size / 2 * size.minDimension
                val line = Stroke(1.5.dp.toPx())
                if (f.mode == FocusMode.CIRCLE) drawCircle(Tone.paper, r, c, style = line)
                else rotate(f.turn, c) { for (s in listOf(-0.6f, 0.6f)) drawLine(Tone.paper, Offset(c.x - 2 * size.maxDimension, c.y + s * r), Offset(c.x + 2 * size.maxDimension, c.y + s * r), 1.5.dp.toPx()) }
                drawCircle(Tone.paper, 4.dp.toPx(), c)
            }
        }
    }
}
