package com.androedit.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.androedit.media.LayerPainter
import com.androedit.media.Art
import com.androedit.media.Grades
import com.androedit.media.MotionTools
import com.androedit.model.Beats
import com.androedit.model.Stickers
import com.androedit.model.Vocals
import com.androedit.model.VoiceFx
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.androedit.media.MediaProbe
import com.androedit.model.Adjust
import com.androedit.model.Backdrop
import com.androedit.model.Clip
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.LayerMotion
import com.androedit.model.Looks
import com.androedit.model.Ratio
import com.androedit.model.SpeedShape
import com.androedit.model.Transition
import com.androedit.model.VideoFx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

val PALETTE = listOf(
    0xFFFFFFFF to "White", 0xFF17181C to "Black", 0xFF8A8F98 to "Grey", 0xFFF4DCC0 to "Cream", 0xFFFFC940 to "Yellow", 0xFFFF9F1C to "Amber", 0xFFFF6A3D to "Orange", 0xFFD93025 to "Red",
    0xFFB23A48 to "Brick", 0xFFE84D8A to "Pink", 0xFFFFC2D9 to "Blush", 0xFF9A66E0 to "Purple", 0xFF3B4CCA to "Indigo", 0xFF4DB6E8 to "Blue", 0xFF9BE7FF to "Ice", 0xFF3FC1C0 to "Teal",
    0xFF7BD88F to "Green", 0xFF2E7D4F to "Forest", 0xFFC6F432 to "Lime", 0xFF6B4A2B to "Brown",
)

/** Panels whose content scrolls by itself. */
private val OWN_SCROLL = setOf(Panel.STICKER, Panel.EFFECTS, Panel.FX_LAYER, Panel.TRANSITION, Panel.LOOKS, Panel.TITLES, Panel.LIBRARY)

@Composable
fun PanelHost(app: AppModel, model: EditorModel, panel: Panel) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Tone.bench).imePadding().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            when (panel) {
                Panel.TEXT -> Tabs(TextTab.entries.map { it.label }, model.textTab.ordinal, Modifier.weight(1f)) { model.textTab = TextTab.entries[it] }
                Panel.FX_LAYER -> Tabs(listOf("Effects", "Filters"), model.fxTab, Modifier.weight(1f)) { model.fxTab = it }
                else -> Text(title(panel), Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleSmall)
            }
            DoneButton { model.panel = null }
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState(), enabled = panel !in OWN_SCROLL).padding(start = 4.dp, end = 12.dp)) {
            when (panel) {
                Panel.TIME -> DurationPanel(model)
                Panel.SPEED -> SpeedPanel(app, model)
                Panel.VOLUME -> VolumePanel(model)
                Panel.TURN -> TurnPanel(model)
                Panel.LOOKS -> LooksPanel(model)
                Panel.ADJUST -> AdjustPanel(model)
                Panel.EFFECTS -> EffectsPanel(model)
                Panel.FX_LAYER -> FxLayerPanel(model)
                Panel.TRANSITION -> TransitionPanel(model)
                Panel.CANVAS -> CanvasPanel(model)
                Panel.TEXT -> TextPanel(model)
                Panel.TITLES -> TitlesPanel(model)
                Panel.STYLE -> OpacityPanel(model)
                Panel.MOTION -> MotionPanel(model)
                Panel.STICKER -> StickerPanel(model)
                Panel.COVER -> CoverPanel(model)
                Panel.SOUND -> SoundPanel(model)
                Panel.VOICE -> VoicePanel(model)
                Panel.SPEAK -> SpeakPanel(model)
                Panel.ZOOM -> ZoomPanel(model)
                Panel.CUTOUT -> CutoutPanel(model)
                Panel.MASK -> MaskPanel(model)
                Panel.OVERLAY -> OverlayPanel(model)
                Panel.STEADY -> SteadyPanel(app, model)
                Panel.FOLLOW -> FollowPanel(app, model)
                Panel.CAPTIONS -> CaptionsPanel(app, model)
                Panel.LIBRARY -> SoundLibraryPanel(model)
                Panel.TEMPLATE -> SaveTemplatePanel(app, model)
                Panel.CROP, Panel.CUT -> Unit
            }
        }
    }
}

private fun title(p: Panel) = when (p) {
    Panel.CUT -> "Trim"; Panel.TIME -> "Duration"; Panel.SPEED -> "Speed"; Panel.VOLUME -> "Clip sound"; Panel.CROP -> "Crop"
    Panel.TURN -> "Turn and flip"; Panel.LOOKS -> "Filters"; Panel.ADJUST -> "Adjust"; Panel.EFFECTS, Panel.FX_LAYER -> "Effects"
    Panel.TRANSITION -> "Transition to the next clip"; Panel.CANVAS -> "Canvas"; Panel.TEXT -> "Text"; Panel.STYLE -> "Opacity"
    Panel.MOTION -> "Motion"; Panel.STICKER -> "Stickers"; Panel.COVER -> "Cover an area"; Panel.SOUND -> "Sound"; Panel.VOICE -> "Voice-over"
    Panel.ZOOM -> "Zoom and position"; Panel.CUTOUT -> "Background"; Panel.OVERLAY -> "Overlay"; Panel.CAPTIONS -> "Captions"
    Panel.LIBRARY -> "Sounds and music"; Panel.TEMPLATE -> "Save as template"; Panel.STEADY -> "Steady the shake"
    Panel.FOLLOW -> "Follow something"; Panel.MASK -> "Mask"; Panel.SPEAK -> "Text to speech"; Panel.TITLES -> "Title templates"
}

@Composable
fun Chips(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

fun percent(v: Float) = "${(v * 100).roundToInt()}%"

/** The clip's picture at the playhead, small. */
@Composable
private fun framePicture(model: EditorModel, c: Clip?, intoMs: Long? = null): Bitmap? {
    val context = LocalContext.current
    val at = if (c == null || c.isImage) 0L else {
        val into = intoMs ?: remember(c.id) { (model.positionMs - model.project.clipStart(model.project.clips.indexOfFirst { it.id == c.id })).coerceIn(0, c.durationMs - 1) }
        c.sourceAt(into) / 1000 * 1000
    }
    val picture by produceState<Bitmap?>(null, c?.uri, at) { value = c?.let { Thumbs.load(context, it.uri, at, it.isImage) } }
    return picture
}

@Composable
private fun SpeedPanel(app: AppModel, model: EditorModel) {
    val c = model.clip ?: return
    val context = LocalContext.current.applicationContext
    Chips {
        Choice("Steady", c.steady) { model.clipEdit { it.copy(curve = emptyList()) } }
        Choice("Curve", !c.steady) { if (c.steady) model.clipEdit { it.copy(curve = SpeedShape.MOMENT.points) } }
        val slow = !c.isImage && c.time.steps.min() < 0.95f
        if (slow) Choice("Smooth slow motion", false) {
            model.pause()
            app.start("Making new frames for the slow motion") { p -> model.smoothed(c.id, MotionTools.smooth(context, c, p)); null }
        }
        if (c.smooth) Choice("Undo smooth slow motion", true) { model.unrender() }
    }
    if (!c.steady) { SpeedCurve(model, c); return }
    // The slider is logarithmic, so half and double speed sit the same distance from normal.
    val v = (Math.log(c.speed.toDouble()) / Math.log(2.0)).toFloat()
    LabeledSlider("Speed", v, -3.33f..4.33f, "%.2fx".format(c.speed)) { x ->
        val raw = Math.pow(2.0, x.toDouble())
        val s = if (raw < 3) (raw * 20).roundToInt() / 20f else (raw * 4).roundToInt() / 4f
        model.clipEdit("speed") { it.copy(speed = s.coerceIn(0.1f, 20f)) }
    }
    Chips { listOf(0.1f, 0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f, 8f, 12f, 20f).forEach { s -> Choice("${if (s % 1f == 0f) s.toInt() else s}x", c.speed == s) { model.clipEdit { it.copy(speed = s) } } } }
    Text("${clock(c.sourceSpanMs, true)} becomes ${clock(c.durationMs, true)}", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
}

@Composable
private fun VoiceChoices(voice: VoiceFx, vocals: Vocals, onVoice: (VoiceFx) -> Unit, onVocals: (Vocals) -> Unit) {
    Label("Voice changer")
    Chips { VoiceFx.entries.forEach { f -> Choice(f.label, voice == f) { onVoice(f) } } }
    Label("Singing in stereo music")
    Chips { Vocals.entries.forEach { v -> Choice(v.label, vocals == v) { onVocals(v) } } }
    if (vocals != Vocals.ALL) Note("Works on stereo songs with the singer in the middle. Some of the singing or music will leak through.")
}

@Composable
private fun VolumePanel(model: EditorModel) {
    val c = model.clip ?: return
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Segments(listOf("Level", "Voice"), tab, Modifier.fillMaxWidth()) { tab = it }
    if (tab == 0) {
        LabeledSlider("Volume", c.volume, 0f..4f, percent(c.volume), Modifier.padding(top = 8.dp)) { v -> model.clipEdit("volume") { it.copy(volume = v) } }
        LabeledSlider("Less noise", c.denoise, 0f..1f, if (c.denoise == 0f) "Off" else percent(c.denoise)) { v -> model.clipEdit("denoise") { it.copy(denoise = v) } }
        if (c.denoise > 0) Note("Best for speech. It weakens music.")
        Toggle("Mute", c.volume == 0f) { off -> model.clipEdit { it.copy(volume = if (off) 0f else 1f) } }
    } else VoiceChoices(c.voice, c.vocals, { v -> model.clipEdit { it.copy(voice = v) } }, { v -> model.clipEdit { it.copy(vocals = v) } })
    if (model.project.clips.size > 1) Chips { Choice("Use for all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(volume = c.volume, denoise = c.denoise, voice = c.voice, vocals = c.vocals) }) } } }
}

@Composable
private fun TurnPanel(model: EditorModel) {
    val c = model.clip ?: return
    TurnDock(c.flipH, c.flipV, { by -> model.clipEdit { it.copy(rotation = (it.rotation + by + 360) % 360) } }, { model.clipEdit { it.copy(flipH = !it.flipH) } }, { model.clipEdit { it.copy(flipV = !it.flipV) } })
}

@Composable
fun TurnDock(flipH: Boolean, flipV: Boolean, onTurn: (Int) -> Unit, onFlip: () -> Unit, onFlipV: () -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    DockTool(Icons.AutoMirrored.Rounded.RotateLeft, "Left") { onTurn(-90) }
    DockTool(Icons.AutoMirrored.Rounded.RotateRight, "Right") { onTurn(90) }
    DockTool(Icons.Rounded.SwapHoriz, "Mirror", flipH, onClick = onFlip)
    DockTool(Icons.Rounded.SwapVert, "Upside down", flipV, onClick = onFlipV)
}

@Composable
fun LookStrip(picture: Bitmap?, selected: String, onPick: (String) -> Unit) {
    val at = remember { Looks.all.indexOfFirst { it.id == selected }.coerceAtLeast(0) }
    LazyRow(Modifier.fillMaxWidth(), rememberLazyListState(max(0, at - 1)), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Looks.all, key = { it.id }) { look ->
            Column(
                Modifier.clip(MaterialTheme.shapes.small).clickable { onPick(look.id) }.padding(2.dp).width(66.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val on = look.id == selected
                Box(Modifier.size(64.dp).clip(MaterialTheme.shapes.small).background(Tone.raised).border(if (on) 2.dp else 0.dp, if (on) Tone.pencil else Color.Transparent, MaterialTheme.shapes.small)) {
                    picture?.let {
                        Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(if (on) 2.dp else 0.dp), contentScale = ContentScale.Crop, colorFilter = ColorFilter.colorMatrix(ColorMatrix(look.matrix.toAndroid())))
                    }
                }
                Text(look.label, style = MaterialTheme.typography.labelSmall, color = if (on) Tone.paper else Tone.muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LooksPanel(model: EditorModel) {
    val c = model.clip ?: return
    val context = LocalContext.current
    val picture = framePicture(model, c)
    val importLut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) runCatching {
            val file = MediaProbe.copyIn(context, u, "lut", ".cube")
            if (Grades.cube(context, file) == null) { File(Uri.parse(file).path!!).delete(); error("That isn't a .cube colour table this app can read.") }
            model.clipEdit { it.copy(lut = file) }
        }.onFailure { model.message = it.message }
    }
    if (c.look != Looks.ORIGINAL) LabeledSlider("Strength", c.lookStrength, 0f..1f, percent(c.lookStrength)) { v -> model.clipEdit("look") { it.copy(lookStrength = v) } }
    Chips {
        if (c.lut.isEmpty()) Choice("Import a .cube filter", false) { importLut.launch(arrayOf("*/*")) } else Choice("Remove the imported filter", true) { model.clipEdit { it.copy(lut = "") } }
        if (model.project.clips.size > 1) Choice("Use for all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(look = c.look, lookStrength = c.lookStrength, lut = c.lut) }) } }
    }
    LookGrid(picture, c.look, 176) { id -> model.clipEdit { it.copy(look = id) } }
}

@Composable
private fun LookGrid(picture: Bitmap?, selected: String, height: Int, onPick: (String) -> Unit) = TileGrid(height) {
    items(Looks.all) { look ->
        Tile(look.label, look.id == selected, onClick = { onPick(look.id) }) {
            if (look.id == Looks.ORIGINAL && picture == null) NoneMark()
            TilePicture(picture, remember(look.id) { ColorFilter.colorMatrix(ColorMatrix(look.matrix.toAndroid())) })
        }
    }
}

@Composable
private fun AdjustPanel(model: EditorModel) {
    val c = model.clip ?: return
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Tabs(listOf("Basic", "Curves", "Colours", "Tints"), tab, Modifier.weight(1f)) { tab = it }
        TextButton({ model.clipEdit { it.copy(adjust = Adjust(), curves = com.androedit.model.Curves(), bands = emptyList()) } }) { Text("Reset") }
    }
    when (tab) {
        0 -> AdjustDials(c.adjust, { model.autoAdjust() }) { a -> model.clipEdit("adjust") { it.copy(adjust = a) } }
        1 -> CurveEditor(c.curves) { v -> model.clipEdit("curves") { it.copy(curves = v) } }
        2 -> BandEditor(c.bands) { v -> model.clipEdit("bands") { it.copy(bands = v) } }
        else -> ToneTints(c.adjust) { a -> model.clipEdit("adjust") { it.copy(adjust = a) } }
    }
    if (model.project.clips.size > 1) Chips { Choice("Use for all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(adjust = c.adjust, curves = c.curves, bands = c.bands) }) } } }
}

private val FX_GROUPS = listOf("All") + VideoFx.entries.map { it.group }.filter { it.isNotEmpty() }.distinct()

@Composable
private fun FxGrid(model: EditorModel, base: Clip?, selected: VideoFx, height: Int, onPick: (VideoFx) -> Unit) {
    var group by rememberSaveable { mutableIntStateOf(0) }
    val picture = framePicture(model, base)
    LaunchedEffect(picture) { picture?.let { model.drawFxTiles("${base?.uri} ${System.identityHashCode(it)}", it) } }
    Tabs(FX_GROUPS, group) { group = it }
    TileGrid(height) {
        items(VideoFx.entries.filter { it == VideoFx.NONE || group == 0 || it.group == FX_GROUPS[group] }) { f ->
            Tile(f.label, selected == f, onClick = { onPick(f) }) { if (f == VideoFx.NONE) NoneMark() else TilePicture(model.fxTiles[f]) }
        }
    }
}

@Composable
private fun EffectsPanel(model: EditorModel) {
    val c = model.clip ?: return
    if (c.fx != VideoFx.NONE && c.fx != VideoFx.MIRROR) LabeledSlider("Strength", c.fxStrength, 0f..1f, percent(c.fxStrength)) { v -> model.clipEdit("fx") { it.copy(fxStrength = v) } }
    FxGrid(model, c, c.fx, 186) { f -> model.clipEdit { it.copy(fx = f) } }
}

/** Effects and filters with their own place on the timeline. */
@Composable
private fun FxLayerPanel(model: EditorModel) {
    val l = model.layer?.takeIf { it.kind == LayerKind.FX }
    val base = model.project.clips.getOrNull(model.project.clipIndexAt(l?.startMs ?: model.positionMs))
    if (model.fxTab == 0) {
        if (l != null && l.fx != VideoFx.NONE) LabeledSlider("Strength", l.fxStrength, 0f..1f, percent(l.fxStrength)) { v -> model.layerEdit("fx") { it.copy(fxStrength = v) } }
        else Note("Adds an effect of its own to the timeline. Drag its ends to set how long it lasts.")
        FxGrid(model, base, l?.fx ?: VideoFx.NONE, 176) { f -> if (f != VideoFx.NONE || l != null) model.addEffect { it.copy(fx = f) } }
    } else {
        if (l != null && l.look != Looks.ORIGINAL) LabeledSlider("Strength", l.lookStrength, 0f..1f, percent(l.lookStrength)) { v -> model.layerEdit("fx") { it.copy(lookStrength = v) } }
        else Note("Colours the whole video. Shorten it on the timeline to use it for one part.")
        LookGrid(framePicture(model, base), l?.look ?: Looks.ORIGINAL, 216) { id ->
            if (l == null && id != Looks.ORIGINAL) model.addEffect { it.copy(look = id, startMs = 0, endMs = model.project.durationMs) } else if (l != null) model.layerEdit { it.copy(look = id) }
        }
    }
}

@Composable
private fun TransitionPanel(model: EditorModel) {
    val c = model.clip ?: return
    val next = model.project.clips.getOrNull(model.project.clips.indexOf(c) + 1)
    val from = framePicture(model, c, c.durationMs - 1)
    val to = framePicture(model, next, 0)
    LaunchedEffect(from, to) { if (from != null && to != null) model.drawCutTiles("${c.id} ${next?.id} ${System.identityHashCode(from)}", from, to) }
    if (c.transition != Transition.NONE) LabeledSlider("Length", c.transitionMs / 1000f, 0.2f..4f, "%.1fs".format(c.transitionMs / 1000f)) { v -> model.clipEdit("transition") { it.copy(transitionMs = (v * 10).roundToInt() * 100L) } }
    Chips {
        Choice("Use between all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(transition = c.transition, transitionMs = c.transitionMs) }) } }
        Choice("Mix them up", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(transition = Transition.entries.drop(1).random(), transitionMs = c.transitionMs) }) } }
    }
    TileGrid(186) {
        items(Transition.entries) { t ->
            Tile(t.label, c.transition == t, onClick = {
                model.clipEdit { it.copy(transition = t) }
                val end = model.project.clipStart(model.project.clips.indexOfFirst { it.id == c.id }) + c.durationMs
                if (t != Transition.NONE) model.seek(end - 1 - c.transitionMs / 8)
            }) { if (t == Transition.NONE) NoneMark() else TilePicture(model.cutTiles[t]) }
        }
    }
}

@Composable
private fun CanvasPanel(model: EditorModel) {
    val p = model.project
    Chips {
        Ratio.entries.forEach { r ->
            val on = p.ratio == r
            val c = p.clips.firstOrNull()
            Tile(r.label, on, Modifier.width(72.dp), { model.edit { it.copy(ratio = r) } }) {
                RatioMark(if (r == Ratio.ORIGINAL) (if (c == null) 1f else c.shownWidth.toFloat() / max(1, c.shownHeight)).coerceIn(0.4f, 2.5f) else r.w.toFloat() / r.h, if (on) Tone.pencil else Tone.paper)
            }
        }
    }
    Label("Around the video")
    Chips { Backdrop.entries.forEach { b -> Choice(b.label, p.backdrop == b) { model.edit { it.copy(backdrop = b) } } } }
    if (p.backdrop == Backdrop.COLOUR) ColourRow("Colour", p.backColor, false) { v -> model.edit { it.copy(backColor = v) } }
}

@Composable
private fun OpacityPanel(model: EditorModel) {
    val l = model.layer?.at(model.positionMs) ?: return
    LabeledSlider("Opacity", l.opacity, 0.05f..1f, percent(l.opacity)) { v -> model.styleEdit("opacity") { it.copy(opacity = v) } }
    LabeledSlider("Size", l.size, 0.03f..3f, percent(l.size)) { v -> model.styleEdit("size") { it.copy(size = v) } }
    LabeledSlider("Rotation", ((l.rotation + 180) % 360 + 360) % 360 - 180, -180f..180f, "${l.rotation.roundToInt()}°") { v -> model.styleEdit("turn") { it.copy(rotation = v) } }
}

/** Emoji and AndroEdit's own drawings. [onPick] also gets the colour to draw it in; white means its own colours. */
@Composable
fun StickerGrid(onPick: (String, Long) -> Unit) {
    val context = LocalContext.current
    var group by rememberSaveable { mutableIntStateOf(0) }
    var colour by rememberSaveable { mutableStateOf(0L) }
    val art = remember { Art.all(context).groupBy { it.group }.toList() }
    Tabs(art.map { it.first } + Stickers.groups.map { it.first }, group) { group = it }
    val own = art.getOrNull(group)?.second
    if (own != null) {
        val painter = remember { LayerPainter(context) }
        ColourRow("Colour", colour, true) { colour = it }
        LazyVerticalGrid(GridCells.Adaptive(66.dp), Modifier.fillMaxWidth().height(182.dp)) {
            items(own, key = { it.id }) { s ->
                val sample = remember(s, colour) { listOf(Layer(kind = LayerKind.STICKER, startMs = 0, endMs = 1000, text = s.text, size = 0.66f, color = Art.tint(colour))) }
                Box(Modifier.size(66.dp).clip(MaterialTheme.shapes.small).clickable { onPick(s.text, Art.tint(colour)) }.semantics { contentDescription = s.name }) { LayerExample(painter, sample, 500, false) }
            }
        }
    } else LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.fillMaxWidth().height(222.dp)) {
        items(Stickers.groups[group - art.size].second) { s ->
            Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small).clickable { onPick(s, 0xFFFFFFFF) }, contentAlignment = Alignment.Center) {
                Text(s, fontSize = 28.sp, fontFamily = FontFamily.Default, maxLines = 1)
            }
        }
    }
}

@Composable
private fun StickerPanel(model: EditorModel) = StickerGrid { s, c ->
    if (model.layer?.kind == LayerKind.STICKER) model.layerEdit { it.copy(text = s, color = c) }
    else model.addLayer { a, b -> Layer(kind = LayerKind.STICKER, startMs = a, endMs = b, text = s, size = 0.2f, color = c, shadow = false, motion = LayerMotion.POP) }
    model.panel = null
}

@Composable
private fun CoverPanel(model: EditorModel) {
    val l = model.layer ?: return
    Segments(listOf("Blur", "Pixelate", "Colour"), if (l.solid != 0L) 2 else if (l.pixelate) 1 else 0, Modifier.fillMaxWidth()) { i ->
        model.layerEdit { it.copy(pixelate = i == 1, solid = if (i == 2) 0xFF17181C else 0) }
    }
    Segments(listOf("Box", "Oval"), if (l.round) 1 else 0, Modifier.fillMaxWidth().padding(top = 10.dp)) { i -> model.layerEdit { it.copy(round = i == 1) } }
    if (l.solid != 0L) ColourRow("Colour", l.solid, false) { v -> model.layerEdit { it.copy(solid = v) } }
    if (l.keys.isEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        LabeledSlider("Width", l.coverW, 0.03f..1f, percent(l.coverW), Modifier.weight(1f)) { v -> model.layerEdit("cover") { it.copy(coverW = v) } }
        LabeledSlider("Height", l.coverH, 0.03f..1f, percent(l.coverH), Modifier.weight(1f)) { v -> model.layerEdit("cover") { it.copy(coverH = v) } }
    }
    Note("Drag it into place and pinch to resize.")
}

@Composable
private fun SoundPanel(model: EditorModel) {
    val s = model.sound ?: return
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Tabs(listOf("Level", "Voice", "Beats"), tab) { tab = it }
    when (tab) {
        0 -> {
            LabeledSlider("Volume", s.volume, 0f..4f, percent(s.volume)) { v -> model.soundEdit("volume") { it.copy(volume = v) } }
            LabeledSlider("Fade in", s.fadeInMs / 1000f, 0f..10f, "%.1f s".format(s.fadeInMs / 1000f)) { v -> model.soundEdit("fade") { it.copy(fadeInMs = (v * 10).roundToInt() * 100L) } }
            LabeledSlider("Fade out", s.fadeOutMs / 1000f, 0f..10f, "%.1fs".format(s.fadeOutMs / 1000f)) { v -> model.soundEdit("fade") { it.copy(fadeOutMs = (v * 10).roundToInt() * 100L) } }
            if (!s.loop) LabeledSlider("Less noise", s.denoise, 0f..1f, if (s.denoise == 0f) "Off" else percent(s.denoise)) { v -> model.soundEdit("denoise") { it.copy(denoise = v) } }
            Toggle("Repeat until the video ends", s.loop) { v -> model.soundEdit { it.copy(loop = v) } }
        }
        1 -> VoiceChoices(s.voice, s.vocals, { v -> model.soundEdit { it.copy(voice = v) } }, { v -> model.soundEdit { it.copy(vocals = v) } })
        else -> {
            if (s.beats.isEmpty()) {
                Note("Finds the beat in this music and marks it on the timeline. Clips, text and effects then snap to it.")
                BigButton({ model.findBeats() }, Modifier.fillMaxWidth(), enabled = model.busy == null) { Text(model.busy ?: "Find the beats") }
            } else {
                Text("${Beats.tempo(s.beats)} beats a minute, ${s.beats.size} beats marked", style = MaterialTheme.typography.bodyMedium.tabular)
                Label("Trim clips so they change on the beat")
                Chips {
                    Choice("Every beat", false) { model.cutToBeats(1) }
                    Choice("Every 2nd", false) { model.cutToBeats(2) }
                    Choice("Every 4th", false) { model.cutToBeats(4) }
                    Choice("Remove marks", false) { model.soundEdit { it.copy(beats = emptyList()) } }
                }
            }
        }
    }
}

@Composable
fun ColourRow(label: String, value: Long, none: Boolean, onPick: (Long) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(92.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            if (none) Swatch(0, value == 0L, "$label: none") { onPick(0) }
            PALETTE.forEach { (c, n) -> Swatch(c, value == c, "$label: $n") { onPick(c) } }
        }
    }
}

@Composable
private fun VoicePanel(model: EditorModel) {
    val context = LocalContext.current
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var startAt by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }

    fun stop(save: Boolean) {
        val r = recorder ?: return
        recorder = null
        // stop() throws when nothing was recorded yet.
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        model.pause()
        val f = file
        if (save && ok && f != null) model.addSound(Uri.fromFile(f), voice = true, atMs = startAt) else f?.delete()
    }
    DisposableEffect(Unit) { onDispose { stop(false) } }
    LaunchedEffect(recorder) {
        val began = System.currentTimeMillis()
        while (recorder != null) { elapsed = System.currentTimeMillis() - began; delay(100) }
    }
    Text(
        if (recorder == null) "Recording starts at ${clock(model.positionMs, true)}, and the video plays along." else "Recording ${clock(elapsed, true)}",
        Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted,
    )
    BigButton({
        if (recorder != null) stop(true) else {
            val f = File(File(context.filesDir, "clips").apply { mkdirs() }, "voice_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            try {
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(128_000)
                r.setAudioSamplingRate(48_000)
                r.setOutputFile(f.absolutePath)
                r.prepare()
                r.start()
                file = f
                startAt = model.positionMs
                recorder = r
                if (!model.playing) model.toggle()
            } catch (e: Exception) {
                r.release()
                f.delete()
                model.message = "The microphone couldn't start. Another app may be using it."
            }
        }
    }, Modifier.fillMaxWidth()) { Text(if (recorder == null) "Record" else "Stop and keep") }
}

val CROP_RATIOS = listOf("Free" to null, "1:1" to 1f, "4:5" to 0.8f, "9:16" to 9f / 16, "16:9" to 16f / 9, "4:3" to 4f / 3, "3:4" to 0.75f, "3:2" to 1.5f, "2:3" to 2f / 3, "5:4" to 1.25f, "2:1" to 2f, "21:9" to 21f / 9)

@Composable
fun CropEditor(model: EditorModel, modifier: Modifier) {
    val c: Clip = model.clip ?: return
    val context = LocalContext.current
    var ratio by remember { mutableStateOf<Float?>(null) }
    var box by remember(c.id) { mutableStateOf(c.crop) }
    val picture by produceState<Bitmap?>(null, c.uri) {
        value = withContext(Dispatchers.IO) {
            if (c.isImage) runCatching { MediaProbe.loadBitmap(context, Uri.parse(c.uri), 1280) }.getOrNull()
            else MediaProbe.frame(context, Uri.parse(c.uri), min(c.endMs, max(c.startMs, c.startMs + 200)), maxSide = 1280)
        }
    }
    Column(modifier) {
        val p = picture
        if (p == null) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else CropBox(p, box, ratio, Modifier.weight(1f).fillMaxWidth()) { box = it }
        CropDesk(p, ratio, box, { r, b -> ratio = r; box = b }, { model.panel = null }) { model.clipEdit { it.copy(crop = box) }; model.panel = null }
    }
}

/** Shapes to crop to, drawn as they are, and the two ways to leave. */
@Composable
fun CropDesk(p: Bitmap?, ratio: Float?, box: com.androedit.model.Box, onPick: (Float?, com.androedit.model.Box) -> Unit, onCancel: () -> Unit, onApply: () -> Unit) = Desk {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Crop", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton({ onPick(null, com.androedit.model.Box()) }, enabled = box != com.androedit.model.Box()) { Text("Reset") }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        CROP_RATIOS.forEach { (label, r) -> RatioTile(label, r, ratio == r) { onPick(r, if (r != null && p != null) centredBox(p.width.toFloat() / p.height, r) else box) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MainButton("Cancel", Modifier.weight(1f), quiet = true, onClick = onCancel)
        MainButton("Apply crop", Modifier.weight(1.3f), onClick = onApply)
    }
}
