package com.androedit.ui

import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.androedit.media.MediaProbe
import com.androedit.model.Adjust
import com.androedit.model.Backdrop
import com.androedit.model.Captions
import com.androedit.model.Clip
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.LayerMotion
import com.androedit.model.Looks
import com.androedit.model.Ratio
import com.androedit.model.SpeedShape
import com.androedit.model.Transition
import com.androedit.model.TypeFace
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
    0xFFFFFFFF to "White", 0xFF17181C to "Black", 0xFFFF6A3D to "Orange", 0xFFFFC940 to "Yellow", 0xFF7BD88F to "Green",
    0xFF4DB6E8 to "Blue", 0xFF3B4CCA to "Indigo", 0xFFE84D8A to "Pink", 0xFFB23A48 to "Red", 0xFFF4DCC0 to "Cream",
)
private val STICKERS = ("😀 😂 🥹 😍 😎 🤩 🥳 😴 🤯 😱 😭 😡 👍 👎 👏 🙌 🙏 💪 👀 🧠 ❤️ 🧡 💛 💚 💙 💜 🖤 💔 💯 🔥 ✨ ⭐ 🌈 ☀️ 🌙 ⚡ ❄️ 🌊 🌸 🌵 🍕 🍔 🍩 ☕ " +
    "🎂 🎉 🎁 🎈 🎵 🎬 📸 🎮 ⚽ 🏀 🏆 🚗 ✈️ 🚀 🏝️ 🏠 🐶 🐱 🦊 🐼 🦄 🐢 🦋 ✅ ❌ ❗ ❓ 💬 💡 📍 ⏰ 💰 👉 👈 👆 👇 ➡️ ⬅️").split(" ")

@Composable
fun PanelHost(app: AppModel, model: EditorModel, panel: Panel) {
    Column(Modifier.fillMaxWidth().background(Tone.bench).imePadding().padding(start = 16.dp, end = 8.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title(panel), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton({ model.panel = null }) { Text("Done") }
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 250.dp).verticalScroll(rememberScrollState(), enabled = panel != Panel.STICKER).padding(end = 8.dp)) {
            when (panel) {
                Panel.CUT -> CutPanel(model)
                Panel.SPEED -> SpeedPanel(model)
                Panel.VOLUME -> VolumePanel(model)
                Panel.TURN -> TurnPanel(model)
                Panel.LOOKS -> LooksPanel(model)
                Panel.ADJUST -> AdjustPanel(model)
                Panel.EFFECTS -> EffectsPanel(model)
                Panel.TRANSITION -> TransitionPanel(model)
                Panel.CANVAS -> CanvasPanel(model)
                Panel.TEXT -> TextPanel(model)
                Panel.STYLE -> StylePanel(model)
                Panel.MOTION -> MotionPanel(model)
                Panel.STICKER -> StickerPanel(model)
                Panel.COVER -> CoverPanel(model)
                Panel.SOUND -> SoundPanel(model)
                Panel.VOICE -> VoicePanel(model)
                Panel.ZOOM -> ZoomPanel(model)
                Panel.CUTOUT -> CutoutPanel(model)
                Panel.OVERLAY -> OverlayPanel(model)
                Panel.CAPTIONS -> CaptionsPanel(app, model)
                Panel.LIBRARY -> SoundLibraryPanel(model)
                Panel.TEMPLATE -> SaveTemplatePanel(app, model)
                Panel.CROP -> Unit
            }
        }
    }
}

private fun title(p: Panel) = when (p) {
    Panel.CUT -> "Cut out a section"; Panel.SPEED -> "Speed"; Panel.VOLUME -> "Clip volume"; Panel.CROP -> "Crop"
    Panel.TURN -> "Turn and flip"; Panel.LOOKS -> "Looks"; Panel.ADJUST -> "Adjust"; Panel.EFFECTS -> "Effects"
    Panel.TRANSITION -> "Transition to the next clip"; Panel.CANVAS -> "Canvas"; Panel.TEXT -> "Text"; Panel.STYLE -> "Style"
    Panel.MOTION -> "Motion"; Panel.STICKER -> "Stickers"; Panel.COVER -> "Cover an area"; Panel.SOUND -> "Sound"; Panel.VOICE -> "Voice-over"
    Panel.ZOOM -> "Zoom and position"; Panel.CUTOUT -> "Background"; Panel.OVERLAY -> "Overlay"; Panel.CAPTIONS -> "Captions"
    Panel.LIBRARY -> "Sounds and music"; Panel.TEMPLATE -> "Save as template"
}

@Composable
fun Chips(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
private fun CutPanel(model: EditorModel) {
    var from by remember { mutableLongStateOf(-1L) }
    var to by remember { mutableLongStateOf(-1L) }
    Text("Move the timeline to where the unwanted part starts and mark it. Then do the same for the end.", style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
    Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ from = model.positionMs }, Modifier.weight(1f)) { Text(if (from < 0) "Mark start" else "Start ${clock(from, true)}") }
        OutlinedButton({ to = model.positionMs }, Modifier.weight(1f)) { Text(if (to < 0) "Mark end" else "End ${clock(to, true)}") }
    }
    Button(
        { val at = from; model.edit { it.cutOut(from, to) }; model.panel = null; model.seek(at) },
        Modifier.fillMaxWidth(), enabled = from >= 0 && to - from >= 100,
    ) { Text(if (from >= 0 && to > from) "Cut out ${clock(to - from, true)}" else "Cut out") }
}

@Composable
private fun SpeedPanel(model: EditorModel) {
    val c = model.clip ?: return
    Chips {
        Choice("Steady", c.steady) { model.clipEdit { it.copy(curve = emptyList()) } }
        Choice("Curve", !c.steady) { if (c.steady) model.clipEdit { it.copy(curve = SpeedShape.MOMENT.points) } }
    }
    if (!c.steady) { SpeedCurve(model, c); return }
    // The slider is logarithmic, so half and double speed sit the same distance from normal.
    val v = (Math.log(c.speed.toDouble()) / Math.log(2.0)).toFloat()
    LabeledSlider("Speed", v, -2f..3f, "%.2fx".format(c.speed)) { x ->
        val s = (Math.pow(2.0, x.toDouble()) * 20).roundToInt() / 20f
        model.clipEdit("speed") { it.copy(speed = s.coerceIn(0.25f, 8f)) }
    }
    Chips { listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f, 8f).forEach { s -> Choice("${if (s % 1f == 0f) s.toInt() else s}x", c.speed == s) { model.clipEdit { it.copy(speed = s) } } } }
}

@Composable
private fun VolumePanel(model: EditorModel) {
    val c = model.clip ?: return
    LabeledSlider("Volume", c.volume, 0f..2f, "${(c.volume * 100).roundToInt()}%") { v -> model.clipEdit("volume") { it.copy(volume = v) } }
    LabeledSlider("Less noise", c.denoise, 0f..1f, if (c.denoise == 0f) "Off" else "${(c.denoise * 100).roundToInt()}%") { v -> model.clipEdit("denoise") { it.copy(denoise = v) } }
    Text("Less noise keeps speech and takes out hum, fans and traffic. It weakens music.", Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
    Chips {
        Choice("Mute", c.volume == 0f) { model.clipEdit { it.copy(volume = if (it.volume == 0f) 1f else 0f) } }
        Choice("Use for all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(volume = c.volume, denoise = c.denoise) }) } }
    }
}

@Composable
private fun TurnPanel(model: EditorModel) {
    val c = model.clip ?: return
    Chips {
        Choice("Turn left", false) { model.clipEdit { it.copy(rotation = (it.rotation + 270) % 360) } }
        Choice("Turn right", false) { model.clipEdit { it.copy(rotation = (it.rotation + 90) % 360) } }
        Choice("Flip sideways", c.flipH) { model.clipEdit { it.copy(flipH = !it.flipH) } }
        Choice("Flip upside down", c.flipV) { model.clipEdit { it.copy(flipV = !it.flipV) } }
    }
}

@Composable
fun LookStrip(picture: Bitmap?, selected: String, onPick: (String) -> Unit) {
    Chips {
        Looks.all.forEach { look ->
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
    val picture by produceState<Bitmap?>(null, c.uri) { value = Thumbs.load(context, c.uri, if (c.isImage) 0 else c.startMs / 1000 * 1000, c.isImage) }
    LookStrip(picture, c.look) { id -> model.clipEdit { it.copy(look = id) } }
    if (c.look != Looks.ORIGINAL) LabeledSlider("Strength", c.lookStrength, 0f..1f, "${(c.lookStrength * 100).roundToInt()}%") { v -> model.clipEdit("look") { it.copy(lookStrength = v) } }
    if (model.project.clips.size > 1) Chips {
        Choice("Use for all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(look = c.look, lookStrength = c.lookStrength) }) } }
    }
}

@Composable
fun AdjustSliders(a: Adjust, onChange: (Adjust) -> Unit) {
    fun show(v: Float) = (v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" }
    LabeledSlider("Brightness", a.brightness, -1f..1f, show(a.brightness)) { onChange(a.copy(brightness = it)) }
    LabeledSlider("Contrast", a.contrast, -1f..1f, show(a.contrast)) { onChange(a.copy(contrast = it)) }
    LabeledSlider("Saturation", a.saturation, -1f..1f, show(a.saturation)) { onChange(a.copy(saturation = it)) }
    LabeledSlider("Warmth", a.warmth, -1f..1f, show(a.warmth)) { onChange(a.copy(warmth = it)) }
    LabeledSlider("Tint", a.tint, -1f..1f, show(a.tint)) { onChange(a.copy(tint = it)) }
    LabeledSlider("Fade", a.fade, 0f..1f, show(a.fade)) { onChange(a.copy(fade = it)) }
}

@Composable
private fun AdjustPanel(model: EditorModel) {
    val c = model.clip ?: return
    AdjustSliders(c.adjust) { a -> model.clipEdit("adjust") { it.copy(adjust = a) } }
    Chips {
        Choice("Reset", false) { model.clipEdit { it.copy(adjust = Adjust()) } }
        if (model.project.clips.size > 1) Choice("Use for all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(adjust = c.adjust) }) } }
    }
}

@Composable
private fun EffectsPanel(model: EditorModel) {
    val c = model.clip ?: return
    Chips { VideoFx.entries.forEach { f -> Choice(f.label, c.fx == f) { model.clipEdit { it.copy(fx = f) } } } }
    if (c.fx != VideoFx.NONE && c.fx != VideoFx.MIRROR) LabeledSlider("Strength", c.fxStrength, 0f..1f, "${(c.fxStrength * 100).roundToInt()}%") { v -> model.clipEdit("fx") { it.copy(fxStrength = v) } }
}

@Composable
private fun TransitionPanel(model: EditorModel) {
    val c = model.clip ?: return
    Chips { Transition.entries.forEach { t -> Choice(t.label, c.transition == t) { model.clipEdit { it.copy(transition = t) } } } }
    if (c.transition != Transition.NONE) LabeledSlider("Length", c.transitionMs / 1000f, 0.2f..2f, "%.1fs".format(c.transitionMs / 1000f)) { v -> model.clipEdit("transition") { it.copy(transitionMs = (v * 10).roundToInt() * 100L) } }
    Chips {
        Choice("Use between all clips", false) { model.edit { p -> p.copy(clips = p.clips.map { it.copy(transition = c.transition, transitionMs = c.transitionMs) }) } }
    }
}

@Composable
private fun CanvasPanel(model: EditorModel) {
    val p = model.project
    Chips { Ratio.entries.forEach { r -> Choice(r.label, p.ratio == r) { model.edit { it.copy(ratio = r) } } } }
    Text("Around the video", Modifier.padding(top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
    Chips { Backdrop.entries.forEach { b -> Choice(b.label, p.backdrop == b) { model.edit { it.copy(backdrop = b) } } } }
}

@Composable
private fun TextPanel(model: EditorModel) {
    val l = model.layer ?: return
    OutlinedTextField(
        l.text, { t -> model.layerEdit("text") { if (it.caption) Captions.retext(it, t) else it.copy(text = t) } }, Modifier.fillMaxWidth(),
        placeholder = { Text("Your text") }, maxLines = 4,
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TypeFace.entries.forEach { f -> Choice(f.label, l.face == f) { model.styleEdit { it.copy(face = f) } } }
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
fun LayerStyle(l: Layer, onChange: (String?, (Layer) -> Layer) -> Unit) {
    if (l.kind == LayerKind.TEXT) {
        ColourRow("Colour", l.color, false) { v -> onChange(null) { it.copy(color = v) } }
        ColourRow("Background", l.background, true) { v -> onChange(null) { it.copy(background = v) } }
        ColourRow("Outline", l.outline, true) { v -> onChange(null) { it.copy(outline = v) } }
        LabeledSlider("Size", l.size, 0.03f..0.4f, "${(l.size * 100).roundToInt()}") { v -> onChange("size") { it.copy(size = v) } }
    }
    LabeledSlider("Opacity", l.opacity, 0.05f..1f, "${(l.opacity * 100).roundToInt()}%") { v -> onChange("opacity") { it.copy(opacity = v) } }
    if (l.kind == LayerKind.TEXT) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Shadow", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Switch(l.shadow, { v -> onChange(null) { it.copy(shadow = v) } })
    }
}

@Composable
private fun StylePanel(model: EditorModel) {
    val l = model.layer ?: return
    if (l.caption) Text("Changes apply to every caption.", style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
    LayerStyle(l.at(model.positionMs)) { key, change -> model.styleEdit(key, change) }
}

@Composable
private fun MotionPanel(model: EditorModel) {
    val l = model.layer ?: return
    Chips {
        LayerMotion.entries.filter { it != LayerMotion.TYPE || l.kind == LayerKind.TEXT }.forEach { m ->
            Choice(m.label, l.motion == m) {
                model.layerEdit { it.copy(motion = m) }
                model.seek(l.startMs)
            }
        }
    }
    Text("Press play to see it move.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
}

@Composable
fun StickerGrid(onPick: (String) -> Unit) {
    LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.fillMaxWidth().height(230.dp)) {
        items(STICKERS) { s ->
            Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small).clickable { onPick(s) }, contentAlignment = Alignment.Center) {
                Text(s, fontSize = 28.sp, fontFamily = FontFamily.Default)
            }
        }
    }
}

@Composable
private fun StickerPanel(model: EditorModel) = StickerGrid { s ->
    if (model.layer?.kind == LayerKind.STICKER) model.layerEdit { it.copy(text = s) }
    else model.addLayer { a, b -> Layer(kind = LayerKind.STICKER, startMs = a, endMs = b, text = s, size = 0.2f, shadow = false) }
    model.panel = null
}

@Composable
private fun CoverPanel(model: EditorModel) {
    val l = model.layer ?: return
    Text("Drag it into place on the picture. Pinch to resize.", Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
    Chips {
        Choice("Blur", !l.pixelate) { model.layerEdit { it.copy(pixelate = false) } }
        Choice("Pixelate", l.pixelate) { model.layerEdit { it.copy(pixelate = true) } }
        Choice("Box", !l.round) { model.layerEdit { it.copy(round = false) } }
        Choice("Oval", l.round) { model.layerEdit { it.copy(round = true) } }
    }
    if (l.keys.isEmpty()) {
        LabeledSlider("Width", l.coverW, 0.03f..1f, "${(l.coverW * 100).roundToInt()}%") { v -> model.layerEdit("cover") { it.copy(coverW = v) } }
        LabeledSlider("Height", l.coverH, 0.03f..1f, "${(l.coverH * 100).roundToInt()}%") { v -> model.layerEdit("cover") { it.copy(coverH = v) } }
    }
}

@Composable
private fun SoundPanel(model: EditorModel) {
    val s = model.sound ?: return
    LabeledSlider("Volume", s.volume, 0f..2f, "${(s.volume * 100).roundToInt()}%") { v -> model.soundEdit("volume") { it.copy(volume = v) } }
    LabeledSlider("Fade in", s.fadeInMs / 1000f, 0f..5f, "%.1fs".format(s.fadeInMs / 1000f)) { v -> model.soundEdit("fade") { it.copy(fadeInMs = (v * 10).roundToInt() * 100L) } }
    LabeledSlider("Fade out", s.fadeOutMs / 1000f, 0f..5f, "%.1fs".format(s.fadeOutMs / 1000f)) { v -> model.soundEdit("fade") { it.copy(fadeOutMs = (v * 10).roundToInt() * 100L) } }
    if (!s.loop) LabeledSlider("Less noise", s.denoise, 0f..1f, if (s.denoise == 0f) "Off" else "${(s.denoise * 100).roundToInt()}%") { v -> model.soundEdit("denoise") { it.copy(denoise = v) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Repeat until the video ends", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Switch(s.loop, { v -> model.soundEdit { it.copy(loop = v) } })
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
    Button({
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

val CROP_RATIOS = listOf("Free" to null, "1:1" to 1f, "4:5" to 0.8f, "9:16" to 9f / 16, "16:9" to 16f / 9, "4:3" to 4f / 3, "3:4" to 0.75f)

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
        Column(Modifier.background(Tone.bench).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Chips {
                CROP_RATIOS.forEach { (label, r) ->
                    Choice(label, ratio == r) { ratio = r; if (r != null && p != null) box = centredBox(p.width.toFloat() / p.height, r) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ ratio = null; box = com.androedit.model.Box() }, Modifier.weight(1f)) { Text("Reset") }
                Button({ model.clipEdit { it.copy(crop = box) }; model.panel = null }, Modifier.weight(1f)) { Text("Apply crop") }
            }
        }
    }
}
