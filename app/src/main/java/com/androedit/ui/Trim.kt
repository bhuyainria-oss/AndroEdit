package com.androedit.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardTab
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.androedit.model.Clip
import com.androedit.model.Clock
import com.androedit.model.LayerKind
import com.androedit.model.Project
import com.androedit.model.timed
import com.androedit.model.trimClip
import com.androedit.model.within
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val LEAST = Project.MIN_CLIP_MS

/** With hundredths, so that a step of one frame shows. */
private fun fine(ms: Long) = "${clock(ms)}.${(ms % 1000 / 10).toString().padStart(2, '0')}"

/** What has been chosen on the trim screen, and which stretch of the video the strip shows. */
class TrimState(val length: Long, fps: Float, from: Long = 0, to: Long = length) {
    var from by mutableLongStateOf(from)
    var to by mutableLongStateOf(to)
    var takeOut by mutableStateOf(false)
    var zoom by mutableFloatStateOf(1f)
    private var left by mutableLongStateOf(0L)
    val frameMs = 1000.0 / fps.coerceIn(10f, 120f)
    /** Close enough to see half a second, whatever the length. */
    val mostZoom = (length / 500f).coerceIn(1f, 400f)

    private val span get() = (length / zoom).toLong().coerceIn(1, length)
    val window: LongRange get() { val s = left.coerceIn(0, length - span); return s..s + span }

    fun zoomBy(k: Float, around: Long) {
        val at = (around - window.first).toFloat() / span
        zoom = (zoom * k).coerceIn(1f, mostZoom)
        left = (around - at.coerceIn(0f, 1f) * span).toLong().coerceIn(0, length - span)
    }
    fun scrollTo(start: Long) { left = start.coerceIn(0, length - span) }
    /** Moves the strip just enough for [ms] to be on it. */
    fun show(ms: Long) {
        val w = window
        val edge = span / 8
        if (ms < w.first + edge) scrollTo(ms - edge) else if (ms > w.last - edge) scrollTo(ms + edge - span)
    }

    fun start(ms: Long) { from = ms.within(0, length - LEAST); if (to < from + LEAST) to = length; show(from) }
    fun end(ms: Long) { to = ms.within(minOf(LEAST, length), length); if (from > to - LEAST) from = 0; show(to) }
    fun mode(out: Boolean) {
        takeOut = out
        // Taking out everything makes no sense, so a part in the middle is offered instead.
        if (out && to - from > length - LEAST) { from = length / 3; to = length * 2 / 3 }
    }
    val result get() = if (takeOut) length - (to - from) else to - from
}

/** Everything for choosing a part of a video to keep or to take out. */
@Composable
fun TrimDesk(uri: String, s: TrimState, play: Playback, actions: @Composable () -> Unit) {
    // Plays what will be left: only the chosen part, or everything around it.
    LaunchedEffect(play.position, s.from, s.to, s.takeOut) {
        if (!play.playing) return@LaunchedEffect
        if (!s.takeOut && play.position >= s.to) play.seek(s.from)
        else if (s.takeOut && play.position in s.from until s.to - 40) { if (s.to >= s.length - 60) play.seek(0) else play.player.seekTo(s.to) }
    }
    LaunchedEffect(play.playing) { while (play.playing) { s.show(play.position); delay(200) } }
    var typing by remember { mutableStateOf(0) }
    fun jump(ms: Long) { play.seek(ms); s.show(ms) }

    Desk {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Segments(listOf("Trim", "Cut out"), if (s.takeOut) 1 else 0, Modifier.weight(1f).padding(end = 4.dp)) { s.mode(it == 1) }
            DeskButton(Icons.Rounded.ZoomIn, "Zoom in", s.zoom < s.mostZoom) { s.zoomBy(2f, play.position); s.show(play.position) }
            DeskButton(Icons.Rounded.ZoomOut, "Zoom out", s.zoom > 1f) { s.zoomBy(0.5f, play.position) }
            DeskButton(Icons.AutoMirrored.Rounded.KeyboardTab, "Set the start here", turned = true) { s.start(play.position) }
            DeskButton(Icons.AutoMirrored.Rounded.KeyboardTab, "Set the end here") { s.end(play.position) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TimeChip("Start", s.from) { typing = 1 }
            Text(if (s.takeOut) "Leaves ${fine(s.result)}" else fine(s.result), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium.tabular, textAlign = TextAlign.Center, maxLines = 1)
            TimeChip("End", s.to) { typing = 2 }
        }
        Column {
            Filmstrip(
                uri, s.length, play.position, range = s.from..s.to, view = s.window, takeOut = s.takeOut, onPinch = { s.zoomBy(it, play.position) },
                onRange = { r, t -> s.from = r.first; s.to = r.last; play.seek(t) },
            ) { play.seek(it) }
            if (s.zoom > 1f) StripScroll(s)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Wheel("Fine-tune the start", s.from, s.frameMs, 0L..s.to - LEAST, Modifier.weight(1f)) { s.from = it; jump(it) }
            DeskButton(Icons.Rounded.SkipPrevious, "To the start", plain = true) { jump(if (s.takeOut) 0 else s.from) }
            DeskButton(if (play.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (play.playing) "Pause" else "Play", plain = true) {
                if (!play.playing && !s.takeOut && (play.position < s.from || play.position >= s.to - 60)) play.seek(s.from)
                play.toggle()
            }
            DeskButton(Icons.Rounded.SkipNext, "To the end", plain = true) { jump(if (s.takeOut) s.from else s.to) }
            Wheel("Fine-tune the end", s.to, s.frameMs, s.from + LEAST..s.length, Modifier.weight(1f)) { s.to = it; jump(it) }
        }
        actions()
    }
    if (typing > 0) TimeDialog(if (typing == 1) "Start" else "End", if (typing == 1) s.from else s.to, s.length, { typing = 0 }) { ms ->
        if (typing == 1) s.start(ms) else s.end(ms)
        jump(if (typing == 1) s.from else s.to)
        typing = 0
    }
}

@Composable
private fun DeskButton(icon: ImageVector, name: String, enabled: Boolean = true, turned: Boolean = false, plain: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.size(if (plain) 44.dp else 40.dp).clip(RoundedCornerShape(12.dp)).background(if (plain) Tone.bench else Tone.raised).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = name },
    contentAlignment = Alignment.Center,
) { Icon(icon, null, Modifier.size(if (plain) 26.dp else 20.dp).rotate(if (turned) 180f else 0f), tint = if (enabled) Tone.paper else Tone.muted.copy(alpha = 0.4f)) }

/** A time that can be typed over. */
@Composable
private fun TimeChip(name: String, ms: Long, onClick: () -> Unit) = Box(
    Modifier.height(34.dp).widthIn(min = 76.dp).clip(RoundedCornerShape(12.dp)).background(Tone.raised).clickable(onClickLabel = "Type the time", onClick = onClick)
        .semantics { contentDescription = "$name ${fine(ms)}" }.padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) { Text(fine(ms), style = MaterialTheme.typography.labelMedium.tabular, maxLines = 1) }

/** Where the strip is on the whole video, while it is zoomed in. */
@Composable
private fun StripScroll(s: TrimState) = Canvas(
    Modifier.fillMaxWidth().height(22.dp).semantics { contentDescription = "Move the strip" }.pointerInput(s) {
        detectHorizontalDragGestures { c, dx -> c.consume(); s.scrollTo(s.window.first + (dx / size.width * s.length).toLong()) }
    },
) {
    val y = size.height / 2
    val inset = 14.dp.toPx()
    val w = size.width - 2 * inset
    fun x(ms: Long) = inset + ms.toFloat() / s.length * w
    drawLine(Tone.line, Offset(inset, y), Offset(inset + w, y), 3.dp.toPx(), StrokeCap.Round)
    drawLine(Tone.pencil.copy(alpha = 0.6f), Offset(x(s.from), y), Offset(x(s.to), y), 3.dp.toPx(), StrokeCap.Round)
    val a = x(s.window.first)
    val b = max(x(s.window.last), a + 18.dp.toPx())
    drawRoundRect(Tone.paper, Offset(a, y - 4.dp.toPx()), Size(b - a, 8.dp.toPx()), CornerRadius(4.dp.toPx()))
}

/** A wheel that moves a time by single frames. */
@Composable
private fun Wheel(name: String, value: Long, frameMs: Double, range: LongRange, modifier: Modifier, onChange: (Long) -> Unit) {
    val now by rememberUpdatedState(value)
    val limits by rememberUpdatedState(range)
    val send by rememberUpdatedState(onChange)
    val haptic = LocalHapticFeedback.current
    Canvas(
        modifier.height(44.dp).semantics {
            contentDescription = name
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..max(range.first, range.last).toFloat())
            setProgress { v -> send(v.toLong().coerceIn(range.first, max(range.first, range.last))); true }
        }.pointerInput(frameMs) {
            val notch = 8.dp.toPx()
            // Counted from where the drag began: several moves can arrive before the screen has caught up with the first.
            var began = 0L
            var way = 0f
            var last = 0L
            detectHorizontalDragGestures(onDragStart = { began = now; last = now; way = 0f }) { c, dx ->
                c.consume()
                way += dx
                val r = limits
                val wanted = (began + (way / notch).toInt() * frameMs).roundToInt().toLong()
                val next = wanted.coerceIn(r.first, max(r.first, r.last))
                // Pulling past the end doesn't have to be wound back.
                if (next != wanted) { began = next; way = 0f }
                if (next != last) { last = next; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); send(next) }
            }
        },
    ) {
        val notch = 8.dp.toPx()
        val mid = size.width / 2
        val tall = 9.dp.toPx()
        val y = size.height / 2
        val turn = ((value / frameMs) % 1000).toInt()
        val each = (mid / notch).toInt()
        for (i in -each..each) {
            // Fades and thins out towards the ends, like something round.
            val far = abs(i * notch) / mid
            val major = Math.floorMod(i - turn, 5) == 0
            drawLine(Tone.muted.copy(alpha = (1 - far * far) * if (major) 1f else 0.55f), Offset(mid + i * notch, y - if (major) tall else tall * 0.65f), Offset(mid + i * notch, y + if (major) tall else tall * 0.65f), 1.5.dp.toPx(), StrokeCap.Round)
        }
        drawLine(Tone.pencil, Offset(mid, y - 13.dp.toPx()), Offset(mid, y + 13.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
    }
}

/** Minutes and seconds, typed. */
@Composable
fun TimeField(label: String, value: Long, modifier: Modifier = Modifier, onChange: (Long) -> Unit) {
    var m by remember { mutableStateOf(TextFieldValue(Clock.minutes(value))) }
    var s by remember { mutableStateOf(TextFieldValue(Clock.seconds(value))) }
    var inMinutes by remember { mutableStateOf(false) }
    var inSeconds by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    LaunchedEffect(value, inMinutes, inSeconds) {
        if (!inMinutes && !inSeconds) { m = TextFieldValue(Clock.minutes(value)); s = TextFieldValue(Clock.seconds(value)) }
    }
    // Everything is selected at first, so typing replaces it.
    LaunchedEffect(inMinutes) { if (inMinutes) { delay(60); m = m.copy(selection = TextRange(0, m.text.length)) } }
    LaunchedEffect(inSeconds) { if (inSeconds) { delay(60); s = s.copy(selection = TextRange(0, s.text.length)) } }
    fun send() { Clock.parse(m.text, s.text)?.let(onChange) }
    val style = MaterialTheme.typography.titleMedium.tabular.copy(color = Tone.paper, textAlign = TextAlign.Center)
    @Composable
    fun part(name: String, v: TextFieldValue, width: Int, action: ImeAction, onFocus: (Boolean) -> Unit, on: (TextFieldValue) -> Unit) = BasicTextField(
        v, { n -> if (n.text.length <= 6 && n.text.all { it.isDigit() || it == '.' || it == ',' }) { val typed = n.text != v.text; on(n); if (typed) send() } },
        Modifier.width(width.dp).height(48.dp).semantics { contentDescription = name }.onFocusChanged { onFocus(it.isFocused) },
        textStyle = style, singleLine = true, cursorBrush = SolidColor(Tone.pencil),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = action), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        // The whole height can be tapped, not just the digits.
        decorationBox = { inner -> Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) { inner() } },
    )
    Column(modifier) {
        Text(label, Modifier.padding(start = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Row(
            Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(14.dp)).background(Tone.raised)
                .border(1.5.dp, if (inMinutes || inSeconds) Tone.pencil else Tone.raised, RoundedCornerShape(14.dp)),
            Arrangement.Center, Alignment.CenterVertically,
        ) {
            part("$label minutes", m, 48, ImeAction.Next, { inMinutes = it }) { m = it }
            Text(":", style = style)
            part("$label seconds", s, 74, ImeAction.Done, { inSeconds = it }) { s = it }
        }
    }
}

@Composable
private fun TimeDialog(title: String, start: Long, most: Long, onClose: () -> Unit, onDone: (Long) -> Unit) {
    var ms by remember { mutableLongStateOf(start) }
    AlertDialog(
        onClose, { TextButton({ onDone(ms) }, enabled = ms <= most) { Text("Set") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } },
        title = { Text(title) }, containerColor = Tone.bench,
        text = {
            Column {
                TimeField("Minutes : seconds", start) { ms = it }
                Text(if (ms > most) "The video ends at ${clock(most, true)}." else "Up to ${clock(most, true)}", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = if (ms > most) Tone.alert else Tone.muted)
            }
        },
    )
}

/** Trims or cuts the chosen clip, with its whole original to choose from. */
@Composable
fun TrimEditor(model: EditorModel, modifier: Modifier) {
    val c: Clip = model.clip ?: return
    val state = remember(c.id) { TrimState(c.sourceMs, c.fps, c.startMs, c.endMs) }
    val play = rememberPlayback(Uri.parse(c.uri))
    LaunchedEffect(play) { play.seek(c.startMs) }
    Column(modifier) {
        PlayStage(play, Modifier.weight(1f).fillMaxWidth(), button = false) { if (!state.takeOut && (play.position < state.from || play.position >= state.to - 60)) play.seek(state.from) }
        TrimDesk(c.uri, state, play) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MainButton("Cancel", Modifier.weight(1f), quiet = true) { model.panel = null }
                MainButton(if (state.takeOut) "Cut out" else "Apply trim", Modifier.weight(1.3f)) {
                    val at = model.project.clipStart(model.project.clips.indexOfFirst { it.id == c.id })
                    model.edit { it.trimClip(c.id, state.from, state.to, state.takeOut) }
                    model.panel = null
                    model.seek(at)
                }
            }
        }
    }
}

/** When something shows or plays, typed or taken from the playhead. */
@Composable
fun DurationPanel(model: EditorModel) {
    val focus = LocalFocusManager.current
    val total = model.project.durationMs
    val photo = model.clip?.takeIf { it.isImage }
    if (photo != null) {
        TimeField("Show the photo for", photo.durationMs, Modifier.fillMaxWidth()) { v -> if (v in LEAST..photo.sourceMs) model.clipEdit("time") { it.copy(startMs = 0, endMs = v) } }
        Chips { listOf(1, 2, 3, 5, 10).forEach { n -> Choice("$n s", photo.durationMs == n * 1000L) { focus.clearFocus(); model.clipEdit { it.copy(startMs = 0, endMs = n * 1000L) } } } }
        Note("From ${clock(LEAST, true)} to ${clock(photo.sourceMs, true)}.")
        return
    }
    val layer = model.layer
    val sound = model.sound
    if (layer == null && sound == null) return
    val from = layer?.startMs ?: sound!!.atMs
    val to = min(total, layer?.endMs ?: if (sound!!.loop) total else sound.atMs + sound.durationMs)
    // What was typed, which may not make sense until both ends are in.
    var a by remember(layer?.id ?: sound?.id) { mutableLongStateOf(from) }
    var b by remember(layer?.id ?: sound?.id) { mutableLongStateOf(to) }
    LaunchedEffect(from, to) { a = from; b = to }
    val problem = when {
        a > total - 200 || b > total -> "The video ends at ${clock(total, true)}."
        b - a < 200 -> "Set an end that comes after ${clock(a, true)}."
        else -> null
    }
    fun apply(key: String?, fill: Boolean = false) {
        if (a > total - 200 || b > total || b - a < 200) return
        val (x, y) = a to b
        if (layer != null) model.layerEdit(key) { it.timed(x, y) } else model.soundEdit(key) { it.timed(x, y, fill || (it.loop && y == total)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TimeField("From", a, Modifier.weight(1f)) { a = it; apply("time") }
        TimeField("To", b, Modifier.weight(1f)) { b = it; apply("time") }
    }
    val short = problem == null && (layer?.kind == LayerKind.VIDEO || sound != null) && b - to > 50
    Text(
        problem ?: if (short) "It is only ${clock(to - from, true)} long." else "${if (sound != null) "Plays" else "Shows"} for ${clock(b - a, true)}",
        Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelMedium.tabular, color = if (problem != null) Tone.alert else Tone.muted,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuietButton({ focus.clearFocus(); a = model.positionMs; if (b - a < 200) b = total; apply(null) }, Modifier.weight(1f)) { Text("Start here", maxLines = 1) }
        QuietButton({ focus.clearFocus(); b = max(200, model.positionMs); if (b - a < 200) a = 0; apply(null) }, Modifier.weight(1f)) { Text("End here", maxLines = 1) }
    }
    BigButton({ focus.clearFocus(); a = 0; b = total; apply(null, fill = true) }, Modifier.fillMaxWidth().padding(top = 10.dp)) { Text("Full length") }
}
