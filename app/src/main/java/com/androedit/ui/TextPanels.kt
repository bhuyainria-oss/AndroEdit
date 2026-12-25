package com.androedit.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.androedit.media.Fonts
import com.androedit.media.LayerPainter
import com.androedit.model.Captions
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.LayerMotion
import com.androedit.model.LoopMotion
import com.androedit.model.TextAlign
import com.androedit.model.TextStyles
import com.androedit.model.TypeFace
import kotlin.math.roundToInt

private typealias Change = (String?, (Layer) -> Layer) -> Unit

@Composable
fun TextPanel(model: EditorModel) {
    val raw = model.layer ?: return
    val l = raw.at(model.positionMs)
    val change: Change = { key, f -> model.styleEdit(key, f) }
    if (raw.caption && model.textTab != TextTab.WRITE) Text("Changes apply to every caption.", style = MaterialTheme.typography.labelMedium, color = Tone.muted)
    when (model.textTab) {
        TextTab.WRITE -> OutlinedTextField(
            raw.text, { t -> model.layerEdit("text") { if (it.caption) Captions.retext(it, t) else it.copy(text = t) } }, Modifier.fillMaxWidth(),
            placeholder = { Text("Your text") }, maxLines = 5,
        )
        TextTab.STYLES -> TextStylePicker(model.painter, l, change)
        TextTab.FONT -> FontPicker(l, change) { model.message = it }
        TextTab.COLOUR -> TextColours(l, change)
        TextTab.LAYOUT -> TextLayout(l, change)
        TextTab.MOTION -> MotionPanel(model)
    }
}

@Composable
fun TextStylePicker(painter: LayerPainter, l: Layer, change: Change) = TileGrid(230, 78) {
    items(TextStyles.presets) { p ->
        val sample = remember(p) { listOf(p.on(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 1000, text = "Aa", size = 0.42f))) }
        val now = p.on(l)
        Tile(p.label, now == l, onClick = { change(null) { p.on(it) } }) { LayerExample(painter, sample, 500, false) }
    }
}

@Composable
fun FontPicker(l: Layer, change: Change, onError: (String) -> Unit) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val mine = remember(version) { Fonts.mine(context) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) runCatching { Fonts.import(context, u) }.onSuccess { f -> version++; change(null) { it.copy(font = f.id) } }.onFailure { onError(it.message ?: "That font couldn't be read.") }
    }
    @Composable fun row(name: String, family: FontFamily, on: Boolean, pick: () -> Unit) {
        val shape = MaterialTheme.shapes.small
        Box(
            Modifier.padding(3.dp).fillMaxWidth().clip(shape).border(if (on) 2.dp else 1.dp, if (on) Tone.pencil else Tone.line, shape).clickable(onClick = pick).padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) { Text(name, fontFamily = family, fontSize = 18.sp, maxLines = 1, lineHeight = 24.sp) }
    }
    val items = Fonts.bundled + mine
    Chips { Choice("Import a font", false) { import.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream")) } }
    androidx.compose.foundation.layout.Column(Modifier.padding(top = 4.dp)) {
        (TypeFace.entries.map { f -> Triple(f.label, "", f) } + items.map { Triple(it.label, it.id, TypeFace.BOLD) }).chunked(2).forEach { pair ->
            Row {
                pair.forEach { (label, id, face) ->
                    val family = remember(id, face) { FontFamily(LayerPainter.typeface(context, Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 1, font = id, face = face))) }
                    Box(Modifier.weight(1f)) { row(label, family, l.font == id && (id.isNotEmpty() || l.face == face)) { change(null) { it.copy(font = id, face = face) } } }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun TextColours(l: Layer, change: Change) {
    ColourRow("Colour", l.color, false) { v -> change(null) { it.copy(color = v) } }
    ColourRow("Fade into", l.color2, true) { v -> change(null) { it.copy(color2 = v) } }
    ColourRow("Background", l.background, true) { v -> change(null) { it.copy(background = v) } }
    ColourRow("Outline", l.outline, true) { v -> change(null) { it.copy(outline = v) } }
    if (l.outline != 0L) LabeledSlider("Thickness", l.stroke, 0.02f..0.4f, "${(l.stroke * 100).roundToInt()}") { v -> change("stroke") { it.copy(stroke = v) } }
    ColourRow("Glow", l.glow, true) { v -> change(null) { it.copy(glow = v) } }
    if (l.caption) ColourRow("Spoken word", l.highlight, true) { v -> change(null) { it.copy(highlight = v) } }
    LabeledSlider("Opacity", l.opacity, 0.05f..1f, percent(l.opacity)) { v -> change("opacity") { it.copy(opacity = v) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Shadow", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Switch(l.shadow, { v -> change(null) { it.copy(shadow = v) } })
    }
}

@Composable
fun TextLayout(l: Layer, change: Change) {
    LabeledSlider("Size", l.size, 0.02f..0.6f, "${(l.size * 100).roundToInt()}") { v -> change("size") { it.copy(size = v) } }
    LabeledSlider("Letters", l.spacing, -0.05f..0.5f, "${(l.spacing * 100).roundToInt()}") { v -> change("spacing") { it.copy(spacing = v) } }
    LabeledSlider("Lines", l.lineGap, 0.8f..2.2f, "${(l.lineGap * 100).roundToInt()}") { v -> change("gap") { it.copy(lineGap = v) } }
    LabeledSlider("Rotation", ((l.rotation + 180) % 360 + 360) % 360 - 180, -180f..180f, "${l.rotation.roundToInt()}°") { v -> change("turn") { it.copy(rotation = v) } }
    Chips {
        TextAlign.entries.forEach { a -> Choice(a.label, l.align == a) { change(null) { it.copy(align = a) } } }
        Choice("Middle", false) { change(null) { it.copy(x = 0.5f, y = 0.5f) } }
        Choice("Top", false) { change(null) { it.copy(x = 0.5f, y = 0.14f) } }
        Choice("Bottom", false) { change(null) { it.copy(x = 0.5f, y = 0.86f) } }
    }
}

/** How a layer comes in, goes out and moves in between. The tiles show each one moving. */
@Composable
fun MotionPanel(model: EditorModel) {
    val l = model.layer ?: return
    val isText = l.kind == LayerKind.TEXT
    var part by rememberSaveable { mutableIntStateOf(0) }
    val now = rememberTicker(2400)
    fun play(from: Long) { model.pause(); model.seek(from) }
    Tabs(listOf("In", "Out", "Loop"), part) { part = it }
    val sample = remember(isText, l.text) { Layer(kind = if (isText) LayerKind.TEXT else LayerKind.STICKER, startMs = 0, endMs = 2400, text = if (isText) "Ab cd" else l.text.ifEmpty { "🖼️" }, size = if (isText) 0.26f else 0.5f, motionMs = 700) }
    if (part < 2) {
        LabeledSlider("Length", l.motionMs / 1000f, 0.1f..3f, "%.1fs".format(l.motionMs / 1000f)) { v -> model.styleEdit("motion") { it.copy(motionMs = (v * 10).roundToInt() * 100L) } }
        TileRow {
            LayerMotion.entries.filter { isText || (it != LayerMotion.TYPE && it != LayerMotion.WORDS) }.filter { part == 0 || it !in setOf(LayerMotion.TYPE, LayerMotion.WORDS, LayerMotion.WIGGLE) }.forEach { m ->
                val on = (if (part == 0) l.motion else l.motionOut) == m
                Tile(m.label, on, Modifier.weight(1f), {
                    model.styleEdit { if (part == 0) it.copy(motion = m) else it.copy(motionOut = m) }
                    play(if (part == 0) l.startMs else maxOf(l.startMs, l.endMs - l.motionMs))
                }) { if (m == LayerMotion.NONE) NoneMark() else LayerExample(model.painter, listOf(if (part == 0) sample.copy(motion = m) else sample.copy(motionOut = m)), now, true) }
            }
        }
    } else TileRow {
        LoopMotion.entries.forEach { m ->
            Tile(m.label, l.loop == m, Modifier.weight(1f), { model.styleEdit { it.copy(loop = m) } }) {
                if (m == LoopMotion.NONE) NoneMark() else LayerExample(model.painter, listOf(sample.copy(loop = m)), now, true)
            }
        }
    }
    Note("Press play to see it on your video.")
}

/** Rows of five equal tiles, for panels that scroll as a whole. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TileRow(content: @Composable androidx.compose.foundation.layout.FlowRowScope.() -> Unit) =
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 5) { content() }

@Composable
fun TitlesPanel(model: EditorModel) {
    val now = rememberTicker(3000)
    TileGrid(236, 96) {
        items(TextStyles.titles) { t ->
            val sample = remember(t) { TextStyles.title(t, 0, 3000) }
            Tile(t.label, false, onClick = { model.addTitle(t) }) { LayerExample(model.painter, sample, now, true) }
        }
    }
}
