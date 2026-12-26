package com.androedit.ui

import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Switch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import com.androedit.media.MotionTools
import com.androedit.media.Speaker
import com.androedit.media.Steadiness
import com.androedit.model.CurvePoint
import com.androedit.model.Layer
import com.androedit.model.LayerMotion
import com.androedit.model.Mask
import com.androedit.model.MaskShape
import com.androedit.model.Word
import kotlinx.coroutines.launch
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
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

/** Speed over the length of the clip. The scale is logarithmic, from a tenth to ten times. */
@Composable
fun SpeedCurve(model: EditorModel, clip: Clip) {
    Chips { SpeedShape.entries.forEach { s -> Choice(s.label, clip.curve == s.points) { model.clipEdit { it.copy(curve = s.points) } } } }
    val curve by rememberUpdatedState(clip.curve)
    fun height(speed: Float) = 1 - (log10(speed) + 1) / 2
    // The playhead's place in the clip, so points can be added exactly there.
    val into = (model.positionMs - model.project.clipStart(model.project.clips.indexOfFirst { it.id == clip.id })).coerceIn(0, clip.durationMs)
    val here = ((clip.sourceAt(into) - clip.startMs).toFloat() / clip.sourceSpanMs).coerceIn(0f, 1f)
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
        drawLine(Tone.paper, Offset(inset + here * w, 0f), Offset(inset + here * w, size.height), 1.5.dp.toPx())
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
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val near = clip.curve.withIndex().minBy { abs(it.value.at - here) }
        if (abs(near.value.at - here) > 0.05f) Choice("Add a point", false) {
            model.clipEdit { it.copy(curve = (it.curve + CurvePoint(here, TimeMap.speedAt(it.curve, here))).sortedBy { p -> p.at }) }
        } else Choice("Remove this point", false) {
            // The two ends hold the curve up.
            if (near.index in 1 until clip.curve.lastIndex) model.clipEdit { it.copy(curve = it.curve.filterIndexed { i, _ -> i != near.index }) } else model.message = "The first and last points have to stay."
        }
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        Text("${clock(clip.sourceSpanMs, true)} becomes ${clock(clip.durationMs, true)}", style = MaterialTheme.typography.labelMedium.tabular)
    }
}

@Composable
fun ZoomPanel(model: EditorModel) {
    val c = model.clip ?: return
    val into = (model.positionMs - model.project.clipStart(model.project.clips.indexOf(c))).coerceIn(0, c.durationMs)
    val now = c.poseAt(into)
    LabeledSlider("Zoom", now.size, 0.2f..6f, percent(now.size)) { v -> model.clipEdit("zoom") { it.placed(into) { p -> p.copy(size = v) } } }
    LabeledSlider("Rotation", now.rotation, -180f..180f, "${now.rotation.roundToInt()}°") { v -> model.clipEdit("zoom") { it.placed(into) { p -> p.copy(rotation = if (v in -2f..2f) 0f else v) } } }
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
        Choice("Glide up", false) { move(Pose(0, y = 0.6f, size = 1.25f), Pose(0, y = 0.4f, size = 1.25f)) }
        Choice("Glide down", false) { move(Pose(0, y = 0.4f, size = 1.25f), Pose(0, y = 0.6f, size = 1.25f)) }
        Choice("Corner to corner", false) { move(Pose(0, x = 0.62f, y = 0.62f, size = 1.3f), Pose(0, x = 0.38f, y = 0.38f, size = 1.3f)) }
        Choice("Punch in", false) {
            model.clipEdit { val m = it.startMs + it.sourceSpanMs / 2; it.copy(place = null, poses = listOf(Pose(it.startMs), Pose(m - 1), Pose(m + minOf(180, it.sourceSpanMs / 4), size = 1.4f))) }
        }
        Choice("Tilt and settle", false) { move(Pose(0, size = 1.5f, rotation = -8f), Pose(0)) }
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
    LabeledSlider("Size", l.size, 0.1f..3f, percent(l.size)) { v -> model.styleEdit("size") { it.copy(size = v) } }
    LabeledSlider("Opacity", l.opacity, 0.05f..1f, "${(l.opacity * 100).roundToInt()}%") { v -> model.styleEdit("opacity") { it.copy(opacity = v) } }
    LabeledSlider("Corners", l.corner, 0f..1f, "${(l.corner * 100).roundToInt()}") { v -> model.layerEdit("corner") { it.copy(corner = v) } }
    LabeledSlider("Volume", l.volume, 0f..4f, percent(l.volume)) { v -> model.layerEdit("volume") { it.copy(volume = v) } }
    LabeledSlider("Rotation", ((l.rotation + 180) % 360 + 360) % 360 - 180, -180f..180f, "${l.rotation.roundToInt()}°") { v -> model.styleEdit("turn") { it.copy(rotation = v) } }
    Label("Mix with the picture below")
    Chips {
        Choice("Fill the frame", false) { model.styleEdit { it.copy(x = 0.5f, y = 0.5f, rotation = 0f, size = maxOf(1f, it.shape / model.project.aspect)) } }
        Blend.entries.forEach { b -> Choice(b.label, l.blend == b) { model.layerEdit { it.copy(blend = b) } } }
    }
}

@Composable
fun CaptionsPanel(app: AppModel, model: EditorModel) {
    val context = LocalContext.current.applicationContext
    var language by rememberSaveable { mutableStateOf("auto") }
    var style by rememberSaveable { mutableStateOf(CaptionStyle.KARAOKE) }
    var kind by rememberSaveable { mutableStateOf(CaptionMaker.Model.FAST) }
    var english by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(u)!!.use { it.readNBytesUpTo(4_000_000).decodeToString() } }.getOrNull() }
            val found = text?.let { Captions.fromSrt(it, style, model.project.durationMs) }.orEmpty()
            if (found.isEmpty()) model.message = "No subtitles were found in that file. Pick a .srt or .vtt file." else { model.setCaptions(found); model.panel = null }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { u ->
        if (u != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(u, "wt")!!.use { it.write(Captions.toSrt(model.project.layers).toByteArray()) } }.isSuccess }
            model.message = if (ok) "Subtitles saved." else "That place can't be written to."
        }
    }
    Chips {
        CaptionStyle.entries.forEach { s ->
            val sample = remember(s) { listOf(Captions.styled(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 3000, text = "Your words", caption = true, words = listOf(Word("Your", 0, 900), Word("words", 900, 3000)), y = 0.5f), s).copy(y = 0.5f, size = 0.17f, motion = LayerMotion.NONE)) }
            Tile(s.label, style == s, Modifier.width(92.dp), {
                style = s
                if (model.hasCaptions) model.edit { p -> p.copy(layers = p.layers.map { if (it.caption) Captions.styled(it, s) else it }) }
            }) { LayerExample(model.painter, sample, 1000, true) }
        }
    }
    if (!CaptionMaker.supported) Note("Automatic captions need a 64-bit phone. You can still open a subtitle file.")
    else {
        Label("Spoken language")
        Chips {
            CaptionMaker.languages.forEach { (code, name) -> Choice(name, language == code) { language = code } }
            if (more) CaptionMaker.moreLanguages.forEach { (code, name) -> Choice(name, language == code) { language = code } } else Choice("More…", false) { more = true }
        }
        Label("Speech model")
        Chips {
            CaptionMaker.Model.entries.forEach { m -> Choice(m.label, kind == m) { kind = m } }
            Choice("Translate to English", english) { english = !english }
        }
        val ready = remember(kind) { CaptionMaker.hasModel(context, kind) }
        Note(if (ready) "Your phone writes the captions itself. Nothing is uploaded." else "The first time, a ${fileSize(kind.bytes)} speech model is downloaded from Hugging Face. After that it works offline, and your video never leaves the phone.")
        BigButton({
            model.pause()
            val project = model.project
            app.start("Writing captions") { progress ->
                model.setCaptions(CaptionMaker.make(context, project, language, style, kind, english, progress))
                model.panel = null
                null
            }
        }, Modifier.fillMaxWidth()) { Text(if (model.hasCaptions) "Write them again" else if (ready) "Write captions" else "Download and write captions") }
    }
    Row(Modifier.padding(top = 8.dp)) {
        Chips {
            Choice("Open a subtitle file", false) { open.launch(arrayOf("*/*")) }
            if (model.hasCaptions) {
                Choice("Save as subtitle file", false) { save.launch("${model.project.name}.srt") }
                Choice("Remove all captions", false) { model.edit { p -> p.copy(layers = p.layers.filter { !it.caption }) } }
            }
        }
    }
}

/** Reads at most [most] bytes, in case someone picks a video by mistake. */
private fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(1 shl 16)
    while (out.size() < most) { val n = read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
    return out.toByteArray()
}

@Composable
fun SteadyPanel(app: AppModel, model: EditorModel) {
    val c = model.clip ?: return
    val context = LocalContext.current.applicationContext
    var level by rememberSaveable { mutableStateOf(Steadiness.MEDIUM) }
    if (c.steadied) {
        Note("This clip has been steadied.")
        QuietButton({ model.unrender() }, Modifier.fillMaxWidth()) { Text("Go back to the original") }
        return
    }
    Chips { Steadiness.entries.forEach { s -> Choice(s.label, level == s) { level = s } } }
    Note("Takes out hand shake. Stronger settings enlarge the picture more to hide the moving edges.")
    BigButton({
        model.pause()
        app.start("Steadying the clip") { p -> model.steadied(c.id, MotionTools.steady(context, c, level, p)); model.panel = null; null }
    }, Modifier.fillMaxWidth()) { Text("Steady it") }
}

@Composable
fun FollowPanel(app: AppModel, model: EditorModel) {
    val l = model.layer ?: return
    val context = LocalContext.current.applicationContext
    var scale by rememberSaveable { mutableStateOf(true) }
    val cover = l.kind == LayerKind.COVER
    Note(if (cover) "Put the cover over what it should hide, then tap Follow." else "Drag and pinch the dashed box around the thing to follow. It works best on something with clear edges.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Grow and shrink with it", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Switch(scale, { scale = it })
    }
    BigButton({
        model.pause()
        val project = model.project
        val at = model.positionMs
        val box = if (cover) l.coverAt(at) else model.target
        app.start("Following") { p ->
            val path = MotionTools.follow(context, project, box, at, l.startMs..l.endMs, p)
            model.followed(l.id, path, at, scale)
            null
        }
    }, Modifier.fillMaxWidth(), enabled = l.visibleAt(model.positionMs)) { Text("Follow") }
    if (l.tracked || cover && l.keys.isNotEmpty()) TextButton({
        model.layerEdit { val now = it.coverAt(model.positionMs); if (cover) it.copy(keys = emptyList(), x = now.x, y = now.y, coverW = now.w, coverH = now.h) else it.at(model.positionMs).copy(poses = emptyList(), tracked = false) }
    }) { Text("Stop following", color = Tone.alert) }
}

@Composable
fun MaskPanel(model: EditorModel) {
    val m = model.clip?.mask ?: model.layer?.mask ?: return
    Chips {
        MaskShape.entries.forEach { s ->
            Tile(s.label, m.shape == s, Modifier.width(64.dp), { model.setMask { it.copy(shape = s) } }) {
                if (s == MaskShape.NONE) NoneMark() else Canvas(Modifier.fillMaxWidth().height(58.dp)) {
                    // The real shape, drawn point by point at a coarse size.
                    val sample = Mask(s, size = 0.62f, feather = 0f)
                    val n = 29
                    val d = size.width / n
                    for (y in 0 until n) for (x in 0 until n) { val a = sample.at((x + 0.5f) / n, (y + 0.5f) / n, 1f); if (a > 0.02f) drawRect(Tone.paper.copy(alpha = a), Offset(x * d, y * d), Size(d + 0.6f, d + 0.6f)) }
                }
            }
        }
    }
    if (m.shape == MaskShape.NONE) { Note("Shows only part of the picture, in the shape you choose."); return }
    LabeledSlider("Size", m.size, 0.05f..2.5f, percent(m.size)) { v -> model.setMask { it.copy(size = v) } }
    LabeledSlider("Width", m.stretch, 0.2f..5f, percent(m.stretch)) { v -> model.setMask { it.copy(stretch = v) } }
    LabeledSlider("Soft edge", m.feather, 0f..1f, percent(m.feather)) { v -> model.setMask { it.copy(feather = v) } }
    LabeledSlider("Rotation", ((m.rotation + 180) % 360 + 360) % 360 - 180, -180f..180f, "${m.rotation.roundToInt()}°") { v -> model.setMask { it.copy(rotation = v) } }
    Chips {
        Choice("Turn inside out", m.invert) { model.setMask { it.copy(invert = !it.invert) } }
        Choice("Centre it", false) { model.setMask { it.copy(x = 0.5f, y = 0.5f, rotation = 0f) } }
    }
    Note("Drag and pinch on the picture to place it.")
}

/** Turns typed words into speech with the phone's own voices. */
@Composable
fun SpeakPanel(model: EditorModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(model.layer?.takeIf { it.kind == LayerKind.TEXT }?.text.orEmpty()) }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    var rate by rememberSaveable { mutableFloatStateOf(1f) }
    var pitch by rememberSaveable { mutableFloatStateOf(1f) }
    var speaker by remember { mutableStateOf<Speaker?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { try { speaker = Speaker.open(context) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = e.message } }
    DisposableEffect(Unit) { onDispose { speaker?.close() } }
    val people by produceState(emptyList<Speaker.Person>(), speaker) { value = speaker?.let { s -> withContext(Dispatchers.IO) { s.people } }.orEmpty() }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("What should it say?") }, maxLines = 4)
    problem?.let { Note(it); return }
    if (people.isNotEmpty()) {
        val shown = language ?: people.first().language
        Label("Language")
        Chips { people.map { it.language }.distinct().forEach { n -> Choice(n, shown == n) { language = n; person = null } } }
        Label("Voice")
        Chips { people.filter { it.language == shown }.forEachIndexed { i, p -> Choice(p.label, if (person == null) i == 0 else person == p.id) { person = p.id } } }
    }
    LabeledSlider("Speed", rate, 0.4f..2.5f, "%.1fx".format(rate)) { rate = it }
    LabeledSlider("Pitch", pitch, 0.5f..2f, "%.1fx".format(pitch)) { pitch = it }
    BigButton({
        val s = speaker ?: return@BigButton
        val who = person ?: people.firstOrNull { it.language == (language ?: people.first().language) }?.id
        model.pause()
        scope.launch { model.addSpeech(s, text, who, rate, pitch) }
    }, Modifier.fillMaxWidth(), enabled = text.isNotBlank() && speaker != null && model.busy == null) { Text(model.busy ?: "Add the voice") }
    Note("Uses the voices installed on your phone, without the internet. You can add more in Android's text-to-speech settings.")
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
    OnLeave { hush() }
    Chips {
        Choice("Effects", !music) { hush(); music = false }
        Choice("Music", music) { hush(); music = true }
    }
    LazyColumn(Modifier.fillMaxWidth().height(208.dp)) { items(items.filter { (it.bpm > 0) == music }, key = { it.id }) { item ->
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
    } }
}

@Composable
fun SaveTemplatePanel(app: AppModel, model: EditorModel) {
    var name by rememberSaveable { mutableStateOf("") }
    Note("Saves the timing, looks, effects, transitions, text and the app's own sounds. Your clips and your own music are not included.")
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = { Text("Template name") }, singleLine = true)
    BigButton({ app.saveTemplate(model.project, name); model.panel = null }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = name.isNotBlank()) { Text("Save template") }
}
