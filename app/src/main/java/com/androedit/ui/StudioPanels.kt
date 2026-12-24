package com.androedit.ui

import android.media.MediaPlayer
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androedit.media.CaptionMaker
import com.androedit.media.MediaProbe
import com.androedit.media.Sounds
import com.androedit.model.Blend
import com.androedit.model.CaptionStyle
import com.androedit.model.Captions
import com.androedit.model.Clip
import com.androedit.model.Cutout
import com.androedit.model.KeyBack
import com.androedit.model.KeyMode
import com.androedit.model.LayerKind
import com.androedit.model.Pose
import com.androedit.model.SpeedShape
import com.androedit.model.TimeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Tone.muted)

/** Speed over the length of the clip. The scale is logarithmic, from a tenth to ten times. */
@Composable
fun SpeedCurve(model: EditorModel, clip: Clip) {
    Chips { SpeedShape.entries.forEach { s -> Choice(s.label, clip.curve == s.points) { model.clipEdit { it.copy(curve = s.points) } } } }
    val curve by rememberUpdatedState(clip.curve)
    fun height(speed: Float) = 1 - (log10(speed) + 1) / 2
    Canvas(
        Modifier.fillMaxWidth().padding(top = 8.dp).height(132.dp).clip(MaterialTheme.shapes.small).background(Tone.ink)
            .semantics { contentDescription = "Speed curve" }
            .pointerInput(clip.id) {
                val inset = 14.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val at = (down.position.x - inset) / (size.width - 2 * inset)
                    val i = curve.indices.minByOrNull { abs(curve[it].at - at) } ?: return@awaitEachGesture
                    model.pause()
                    down.consume()
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        val y = ((c.position.y - inset) / (size.height - 2 * inset)).coerceIn(0f, 1f)
                        val raw = 10f.pow((1 - y) * 2 - 1)
                        // Normal speed is easy to hit.
                        val speed = if (raw in 0.92f..1.09f) 1f else (raw * 20).roundToInt().coerceAtLeast(2) / 20f
                        model.clipEdit("curve") { k -> k.copy(curve = k.curve.mapIndexed { n, p -> if (n == i) p.copy(speed = speed) else p }) }
                    }
                }
            },
    ) {
        val inset = 14.dp.toPx()
        val w = size.width - 2 * inset
        val h = size.height - 2 * inset
        fun y(speed: Float) = inset + height(speed) * h
        drawLine(Tone.line, Offset(0f, y(1f)), Offset(size.width, y(1f)), 1.dp.toPx())
        val path = Path()
        for (n in 0..80) {
            val at = n / 80f
            val o = Offset(inset + at * w, y(TimeMap.speedAt(clip.curve, at)))
            if (n == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
        }
        drawPath(path, Tone.pencil, style = Stroke(2.5.dp.toPx()))
        clip.curve.forEach { p ->
            val o = Offset(inset + p.at * w, y(p.speed))
            drawCircle(Tone.paper, 8.dp.toPx(), o)
            drawCircle(Tone.ink, 4.dp.toPx(), o)
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(clip.curve.joinToString("  ") { "%.1fx".format(it.speed) }, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
        Text("${clock(clip.sourceSpanMs, true)} becomes ${clock(clip.durationMs, true)}", style = MaterialTheme.typography.labelMedium.tabular)
    }
}

@Composable
fun ZoomPanel(model: EditorModel) {
    val c = model.clip ?: return
    val into = (model.positionMs - model.project.clipStart(model.project.clips.indexOf(c))).coerceIn(0, c.durationMs)
    val now = c.poseAt(into)
    LabeledSlider("Zoom", now.size, 0.2f..4f, "${(now.size * 100).roundToInt()}%") { v -> model.clipEdit("zoom") { it.placed(into) { p -> p.copy(size = v) } } }
    fun move(from: Pose, to: Pose) {
        model.clipEdit { it.copy(place = null, poses = listOf(from.copy(atMs = it.startMs), to.copy(atMs = it.endMs))) }
        model.seek(model.project.clipStart(model.project.clips.indexOfFirst { it.id == c.id }))
    }
    Chips {
        Choice("Reset", false) { model.clipEdit { it.copy(poses = emptyList(), place = null) } }
        Choice("Slow zoom in", false) { move(Pose(0), Pose(0, size = 1.25f)) }
        Choice("Slow zoom out", false) { move(Pose(0, size = 1.25f), Pose(0)) }
        Choice("Glide left", false) { move(Pose(0, x = 0.6f, size = 1.25f), Pose(0, x = 0.4f, size = 1.25f)) }
        Choice("Glide right", false) { move(Pose(0, x = 0.4f, size = 1.25f), Pose(0, x = 0.6f, size = 1.25f)) }
    }
    Note("Drag and pinch the picture. To animate it, tap the diamond, move the playhead, and change the picture again.")
}

@Composable
fun CutoutPanel(model: EditorModel) {
    val clip = model.clip
    val c: Cutout = clip?.cutout ?: model.layer?.cutout ?: return
    val context = LocalContext.current
    val pickBack = rememberPicker(1, ActivityResultContracts.PickVisualMedia.ImageOnly) { u ->
        MediaProbe.keepAccess(context, u[0])
        model.setCutout { it.copy(back = KeyBack.PICTURE, backUri = u[0].toString()) }
    }
    Chips { KeyMode.entries.forEach { m -> Choice(m.label, c.mode == m) { if (m == KeyMode.SCREEN && c.mode != m) { model.setCutout { it.copy(mode = m) }; model.findScreenColour() } else model.setCutout { it.copy(mode = m) } } } }
    when (c.mode) {
        KeyMode.NONE -> Note("Keep people cuts out everyone in the picture. Green screen removes one plain colour.")
        KeyMode.PERSON -> Note("Works on people only. Fine hair and fast movement can look rough at the edges.")
        KeyMode.SCREEN -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Swatch(c.color, true, "Colour being removed") {}
                Swatch(0xFF00B140, c.color == 0xFF00B140, "Green") { model.setCutout { it.copy(color = 0xFF00B140) } }
                Swatch(0xFF0047BB, c.color == 0xFF0047BB, "Blue") { model.setCutout { it.copy(color = 0xFF0047BB) } }
                TextButton({ model.findScreenColour() }) { Text("Find the colour") }
            }
            LabeledSlider("Reach", c.reach, 0f..1f, "${(c.reach * 100).roundToInt()}") { v -> model.setCutout { it.copy(reach = v) } }
            LabeledSlider("Soft edge", c.softness, 0f..1f, "${(c.softness * 100).roundToInt()}") { v -> model.setCutout { it.copy(softness = v) } }
        }
    }
    if (clip != null && c.mode != KeyMode.NONE) {
        Text("New background", Modifier.padding(top = 6.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Chips {
            Choice("Blur", c.back == KeyBack.BLUR) { model.setCutout { it.copy(back = KeyBack.BLUR) } }
            Choice("Colour", c.back == KeyBack.COLOUR) { model.setCutout { it.copy(back = KeyBack.COLOUR) } }
            Choice("Picture", c.back == KeyBack.PICTURE, onClick = pickBack)
        }
        if (c.back == KeyBack.COLOUR) ColourRow("Colour", c.backColor, false) { v -> model.setCutout { it.copy(backColor = v) } }
        Note("For a video behind, add this clip as an overlay instead.")
    }
}

@Composable
fun OverlayPanel(model: EditorModel) {
    val raw = model.layer?.takeIf { it.kind == LayerKind.VIDEO } ?: return
    val l = raw.at(model.positionMs)
    LabeledSlider("Size", l.size, 0.1f..2f, "${(l.size * 100).roundToInt()}%") { v -> model.styleEdit("size") { it.copy(size = v) } }
    LabeledSlider("Opacity", l.opacity, 0.05f..1f, "${(l.opacity * 100).roundToInt()}%") { v -> model.styleEdit("opacity") { it.copy(opacity = v) } }
    LabeledSlider("Corners", l.corner, 0f..1f, "${(l.corner * 100).roundToInt()}") { v -> model.layerEdit("corner") { it.copy(corner = v) } }
    LabeledSlider("Volume", l.volume, 0f..2f, "${(l.volume * 100).roundToInt()}%") { v -> model.layerEdit("volume") { it.copy(volume = v) } }
    Chips {
        Choice("Fill the frame", false) { model.styleEdit { it.copy(x = 0.5f, y = 0.5f, rotation = 0f, size = maxOf(1f, it.shape / model.project.aspect)) } }
        Blend.entries.forEach { b -> Choice(b.label, l.blend == b) { model.layerEdit { it.copy(blend = b) } } }
    }
}

@Composable
fun CaptionsPanel(app: AppModel, model: EditorModel) {
    val context = LocalContext.current.applicationContext
    if (!CaptionMaker.supported) { Note("Automatic captions need a 64-bit phone."); return }
    var language by rememberSaveable { mutableStateOf("auto") }
    var style by rememberSaveable { mutableStateOf(CaptionStyle.KARAOKE) }
    Chips {
        CaptionStyle.entries.forEach { s ->
            Choice(s.label, style == s) {
                style = s
                if (model.hasCaptions) model.edit { p -> p.copy(layers = p.layers.map { if (it.caption) Captions.styled(it, s) else it }) }
            }
        }
    }
    Text("Spoken language", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
    Chips { CaptionMaker.languages.forEach { (code, name) -> Choice(name, language == code) { language = code } } }
    val ready = remember { CaptionMaker.hasModel(context) }
    Note(if (ready) "Your phone writes the captions itself. Nothing is uploaded." else "The first time, a ${fileSize(CaptionMaker.MODEL_BYTES)} speech model is downloaded from Hugging Face. After that it works offline, and your video never leaves the phone.")
    Button({
        model.pause()
        val project = model.project
        app.start("Writing captions") { progress ->
            model.setCaptions(CaptionMaker.make(context, project, language, style, progress))
            model.panel = null
            null
        }
    }, Modifier.fillMaxWidth()) { Text(if (model.hasCaptions) "Write them again" else if (ready) "Write captions" else "Download and write captions") }
    if (model.hasCaptions) TextButton({ model.edit { p -> p.copy(layers = p.layers.filter { !it.caption }) } }) { Text("Remove all captions", color = Tone.alert) }
}

@Composable
fun SoundLibraryPanel(model: EditorModel) {
    val context = LocalContext.current
    val items by produceState(emptyList<Sounds.Item>()) { value = withContext(Dispatchers.IO) { Sounds.list(context) } }
    var music by rememberSaveable { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    fun hush() { player?.release(); player = null; playing = null }
    DisposableEffect(Unit) { onDispose { player?.release() } }
    Chips {
        Choice("Effects", !music) { hush(); music = false }
        Choice("Music", music) { hush(); music = true }
    }
    items.filter { (it.bpm > 0) == music }.forEach { item ->
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val on = playing == item.id
            IconButton({
                hush()
                if (!on) {
                    model.pause()
                    player = runCatching {
                        MediaPlayer().apply {
                            setDataSource(Sounds.file(context, item.id).path)
                            setOnCompletionListener { hush() }
                            prepare()
                            start()
                        }
                    }.getOrNull()
                    playing = item.id
                }
            }) { Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, if (on) "Stop ${item.name}" else "Listen to ${item.name}") }
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(if (item.bpm > 0) "${item.bpm} beats a minute, repeats" else "%.1f seconds".format(item.ms / 1000f), style = MaterialTheme.typography.labelSmall.tabular, color = Tone.muted)
            }
            TextButton({ hush(); model.addBuiltIn(item); if (music) model.panel = Panel.SOUND }, Modifier.semantics { contentDescription = "Add ${item.name}" }) { Text("Add") }
        }
    }
}

@Composable
fun SaveTemplatePanel(app: AppModel, model: EditorModel) {
    var name by rememberSaveable { mutableStateOf("") }
    Note("Saves the timing, looks, effects, transitions, text and the app's own sounds. Your clips and your own music are not included.")
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = { Text("Template name") }, singleLine = true)
    Button({ app.saveTemplate(model.project, name); model.panel = null }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = name.isNotBlank()) { Text("Save template") }
}
