package com.androedit.ui

import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.runtime.produceState
import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.RectF
import android.net.Uri
import android.view.SurfaceView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.FormatPaint
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import com.androedit.model.Clip
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.Portrait
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Filter
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.androedit.media.ExportOptions
import com.androedit.media.Exporter
import com.androedit.media.Gallery
import com.androedit.media.Quality
import com.androedit.media.QuickTools
import com.androedit.media.Reverser
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Project
import com.androedit.model.onlyCuts
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

@Composable
fun EditorScreen(app: AppModel, screen: Screen.Editor) {
    val context = LocalContext.current
    val model = remember(screen) { EditorModel(context.applicationContext as Application, screen.project, app::saveDraft) }
    val snackbar = remember { SnackbarHostState() }
    var exporting by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    // 0 keeps the size and quality the videos came with.
    var side by rememberSaveable { mutableStateOf(0) }

    DisposableEffect(model) { onDispose { model.release() } }
    OnLeave { model.leave() }
    LaunchedEffect(model) {
        if (screen.panel != null) {
            model.pick = Pick.OfClip(model.project.clips.first().id)
            model.panel = screen.panel
        }
    }
    LaunchedEffect(app.replacement) {
        app.replacement?.let { (id, uri) -> model.replaceClip(id, uri, cleaned = true); app.replacement = null }
    }
    LaunchedEffect(model.message) { model.message?.let { snackbar.showSnackbar(it); model.message = null } }
    LaunchedEffect(app.render != null) { if (app.render != null) model.pause() }
    BackHandler(app.stack.last() is Screen.Editor) {
        when {
            full -> full = false
            model.panel != null -> model.panel = null
            model.pick != null -> model.pick = null
            model.menu != Menu.ROOT -> model.menu = Menu.ROOT
            else -> app.back()
        }
    }

    val addClips = rememberPicker(20, ActivityResultContracts.PickVisualMedia.ImageAndVideo) { model.addClips(it) }
    val addPicture = rememberPicker(1, ActivityResultContracts.PickVisualMedia.ImageOnly) { u ->
        com.androedit.media.MediaProbe.keepAccess(context, u[0])
        model.addLayer { a, b -> Layer(kind = LayerKind.IMAGE, startMs = a, endMs = b, uri = u[0].toString(), size = 0.45f, shadow = false) }
    }
    val addOverlay = rememberPicker(1, ActivityResultContracts.PickVisualMedia.VideoOnly) { model.addOverlay(it[0]) }
    val swap = rememberPicker(1, ActivityResultContracts.PickVisualMedia.ImageAndVideo) { u -> model.clip?.let { model.swapClip(it.id, u[0]) } }
    val addSound = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) model.addSound(it) }
    val fromVideo = rememberPicker(1, ActivityResultContracts.PickVisualMedia.VideoOnly) { model.addSound(it[0]) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) model.panel = Panel.VOICE else model.message = "Voice-over needs the microphone permission."
    }

    val go = Launchers(addClips, addPicture, addOverlay, swap, { addSound.launch(arrayOf("audio/*")) }, fromVideo) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) model.panel = Panel.VOICE
        else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            if (!full) EditorBar(model, side, { app.back() }, { model.pause(); exporting = true })
            if (model.panel == Panel.CROP && model.clip != null) {
                CropEditor(model, Modifier.weight(1f))
            } else if (model.panel == Panel.CUT && model.clip?.isImage == false) {
                TrimEditor(model, Modifier.weight(1f))
            } else {
                Preview(model, Modifier.weight(1f).fillMaxWidth().then(if (full) Modifier.statusBarsPadding() else Modifier))
                Transport(model, full) { full = !full }
                if (full) return@Column
                Timeline(model, addClips, Modifier.fillMaxWidth().height(if (model.panel == null) 196.dp else 92.dp))
                val panel = model.panel
                if (panel != null) PanelHost(app, model, panel) else Tools(app, model, go)
            }
        }
        // At the top, so a message never covers the tools or a panel.
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
    }

    if (exporting) ExportSheet(model.project, side, { side = it }, { exporting = false }) { options ->
        exporting = false
        val project = model.project
        app.start("Exporting ${project.name}") { progress ->
            val done = Exporter.export(context.applicationContext, project, options, progress)
            Finished(Gallery.save(context.applicationContext, done.file, Gallery.Kind.VIDEO), Gallery.Kind.VIDEO, done.note)
        }
    }
}

/** Everything a tool can open outside the editor. */
private class Launchers(
    val clips: () -> Unit, val picture: () -> Unit, val overlay: () -> Unit, val swap: () -> Unit, val music: () -> Unit, val fromVideo: () -> Unit, val record: () -> Unit,
)

@Composable
private fun EditorBar(model: EditorModel, side: Int, onClose: () -> Unit, onExport: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(54.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.Rounded.Close, "Back") }
        Text(
            model.project.name, Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable { naming = true }.padding(horizontal = 6.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleSmall, color = Tone.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Row(
            Modifier.clip(MaterialTheme.shapes.small).background(Tone.raised).clickable(onClickLabel = "Export settings", onClick = onExport).padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(sideName(side), style = MaterialTheme.typography.labelMedium.tabular)
            Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp))
        }
        Button(onExport, Modifier.padding(horizontal = 8.dp).height(36.dp), shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Export") }
    }
    if (naming) NameDialog("Rename project", model.project.name, { naming = false }) { n -> model.rename(n) }
}

private fun sideName(side: Int) = when (side) { 0 -> "Original"; 1440 -> "2K"; 2160 -> "4K"; else -> "${side}p" }

@Composable
fun NameDialog(title: String, start: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    AlertDialog(
        onClose, { TextButton({ onClose(); onDone(name.trim()) }, enabled = name.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } },
        title = { Text(title) }, text = { OutlinedTextField(name, { name = it }, singleLine = true) }, containerColor = Tone.bench,
    )
}

/** Time on the left, play in the middle, and what changes the edit on the right. */
@Composable
private fun Transport(model: EditorModel, full: Boolean, onFull: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp)) {
        Row(Modifier.align(Alignment.CenterStart).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Now(model)
            Text(" / ", style = MaterialTheme.typography.labelMedium, color = Tone.muted)
            Text(clock(model.project.durationMs, tenths = true), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
        }
        IconButton(model::toggle, Modifier.align(Alignment.Center)) { Icon(if (model.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (model.playing) "Pause" else "Play", Modifier.size(34.dp)) }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            if (!full) {
                val small = Modifier.size(40.dp)
                val here by remember(model) { derivedStateOf { model.keyHere } }
                KeyButton(here, model::toggleKey, small)
                IconButton(model::undo, small, enabled = model.canUndo) { Icon(Icons.Rounded.Undo, "Undo", Modifier.size(22.dp)) }
                IconButton(model::redo, small, enabled = model.canRedo) { Icon(Icons.Rounded.Redo, "Redo", Modifier.size(22.dp)) }
            }
            IconButton(onFull, Modifier.size(40.dp)) { Icon(if (full) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, if (full) "Leave full screen" else "Full screen", Modifier.size(24.dp)) }
        }
    }
}

/** The time at the playhead, by itself, so that nothing around it is built again as it runs. */
@Composable
private fun Now(model: EditorModel) = Text(clock(model.positionMs, tenths = true), style = MaterialTheme.typography.labelMedium.tabular)

/** Adds a keyframe at the playhead, or removes the one that is there. */
@Composable
private fun KeyButton(here: Boolean?, onClick: () -> Unit, modifier: Modifier) {
    IconButton(onClick, modifier, enabled = here != null) {
        Canvas(Modifier.size(22.dp).semantics { contentDescription = if (here == true) "Remove keyframe" else "Add keyframe" }) {
            val colour = if (here == null) Tone.muted.copy(alpha = 0.45f) else if (here) Tone.pencil else Tone.paper
            val r = 9.dp.toPx()
            val c = center
            val shape = Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close() }
            if (here == true) drawPath(shape, colour) else drawPath(shape, colour, style = Stroke(1.8.dp.toPx()))
            val arm = 3.5.dp.toPx()
            val mark = if (here == true) Tone.onPencil else colour
            drawLine(mark, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), 1.6.dp.toPx())
            if (here != true) drawLine(mark, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), 1.6.dp.toPx())
        }
    }
}

@Composable
internal fun Preview(model: EditorModel, modifier: Modifier) {
    BoxWithConstraints(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val aspect = model.project.aspect
        val wide = maxWidth / maxHeight > aspect
        val w = if (wide) maxHeight * aspect else maxWidth
        val h = if (wide) maxHeight else maxWidth / aspect
        Box(Modifier.size(w, h)) {
            AndroidView({ SurfaceView(it).also(model::attach) }, Modifier.fillMaxSize())
            LayerStage(model, Modifier.fillMaxSize())
        }
    }
}

/** True when [p], a fraction of the canvas, falls on the layer. */
private fun hit(model: EditorModel, raw: Layer, p: Offset, aspect: Float): Boolean {
    val l = raw.at(model.positionMs)
    if (l.kind == LayerKind.FX) return false
    if (l.kind == LayerKind.COVER) {
        val k = l.coverAt(model.positionMs)
        return abs(p.x - k.x) < max(0.05f, k.w / 2) && abs(p.y - k.y) < max(0.05f, k.h / 2)
    }
    val (hw, hh) = model.painter.halfExtent(l)  // of the layer as it is now, keyframes included
    val dx = p.x - l.x
    val dy = (p.y - l.y) / aspect
    val a = Math.toRadians(-l.rotation.toDouble())
    val x = dx * cos(a) - dy * sin(a)
    val y = dx * sin(a) + dy * cos(a)
    return abs(x) < max(0.05f, hw) && abs(y) < max(0.05f, hh)
}

/** Where the four handles of the chosen layer are, in pixels: delete, edit, duplicate, and size and turn. */
private fun handles(model: EditorModel, l: Layer, w: Float, h: Float, inset: Float): List<Offset> {
    val c: Offset
    val ex: Float
    val ey: Float
    if (l.kind == LayerKind.COVER) {
        val k = l.coverAt(model.positionMs)
        c = Offset(k.x * w, k.y * h); ex = k.w / 2 * w; ey = k.h / 2 * h
    } else {
        val (hw, hh) = model.painter.halfExtent(l)
        c = Offset(l.x * w, l.y * h); ex = hw * w; ey = hh * w
    }
    val a = if (l.kind == LayerKind.COVER) 0.0 else Math.toRadians(l.rotation.toDouble())
    return listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1).map { (sx, sy) ->
        val x = sx * (ex + inset * 0.3f)
        val y = sy * (ey + inset * 0.3f)
        // Kept inside the picture, so that they can still be reached when the layer is larger than it.
        Offset((c.x + x * cos(a) - y * sin(a)).toFloat().coerceIn(inset, max(inset, w - inset)), (c.y + x * sin(a) + y * cos(a)).toFloat().coerceIn(inset, max(inset, h - inset)))
    }
}

private fun openEditor(model: EditorModel, l: Layer) {
    model.panel = when (l.kind) {
        LayerKind.TEXT -> { model.textTab = TextTab.WRITE; Panel.TEXT }
        LayerKind.STICKER -> Panel.STICKER
        LayerKind.IMAGE -> Panel.STYLE
        LayerKind.VIDEO -> Panel.OVERLAY
        LayerKind.COVER -> Panel.COVER
        LayerKind.FX -> Panel.FX_LAYER
    }
}

@Composable
private fun LayerStage(model: EditorModel, modifier: Modifier) {
    val project by rememberUpdatedState(model.project)
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(model.guides) { if (model.guides.first || model.guides.second) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    Canvas(
        modifier
            .pointerInput(Unit) {
                // Only watches: a drag starts with the first finger and ends with the last.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    model.startDrag()
                    do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed })
                    model.endDrag()
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { model.layer?.let { openEditor(model, it) } }) { o ->
                    if (model.panel in setOf(Panel.ZOOM, Panel.MASK, Panel.FOLLOW)) return@detectTapGestures
                    val p = Offset(o.x / size.width, o.y / size.height)
                    val found = project.layers.lastOrNull { it.visibleAt(model.positionMs) && hit(model, it, p, project.aspect) }
                    if (found?.id != model.layer?.id) model.panel = null
                    model.pick = found?.let { Pick.OfLayer(it.id) }
                }
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, turn ->
                    model.nudge(pan.x / size.width, pan.y / size.height, zoom, turn)
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val l = model.layer?.takeIf { it.kind != LayerKind.FX && it.visibleAt(model.positionMs) && !model.playing && model.panel != Panel.FOLLOW && model.panel != Panel.MASK }?.at(model.positionMs) ?: return@awaitEachGesture
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val at = handles(model, l, w, h, 12.dp.toPx())
                    val i = at.indices.minBy { (at[it] - down.position).getDistance() }
                    if ((at[i] - down.position).getDistance() > 20.dp.toPx()) return@awaitEachGesture
                    down.consume()
                    val c = if (l.kind == LayerKind.COVER) l.coverAt(model.positionMs).let { Offset(it.x * w, it.y * h) } else Offset(l.x * w, l.y * h)
                    var last = down.position - c
                    var moved = false
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        e.consume()
                        if (!e.pressed) break
                        val now = e.position - c
                        if ((e.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (i == 3 && now.getDistance() > 4 && last.getDistance() > 4) {
                            var turn = Math.toDegrees((atan2(now.y, now.x) - atan2(last.y, last.x)).toDouble()).toFloat()
                            if (turn > 180) turn -= 360 else if (turn < -180) turn += 360
                            model.nudge(0f, 0f, now.getDistance() / last.getDistance(), turn)
                            last = now
                        }
                    }
                    if (!moved) when (i) { 0 -> model.delete(); 1 -> openEditor(model, l); 2 -> model.duplicate() }
                }
            },
    ) {
        val ms = model.positionMs
        model.redraw  // reading it redraws the canvas once a prepared picture arrives
        drawIntoCanvas { model.painter.draw(it.nativeCanvas, size.width, size.height, project.layers, ms, animate = model.playing) }
        if (model.guides.first) drawLine(Tone.pencil, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
        if (model.guides.second) drawLine(Tone.pencil, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
        val l = model.layer?.at(ms)
        if (l != null && l.kind != LayerKind.FX && l.visibleAt(ms) && !model.playing) {
            val line = Stroke(1.5.dp.toPx())
            if (l.kind == LayerKind.COVER) {
                val k = l.coverAt(ms)
                val r = RectF((k.x - k.w / 2) * size.width, (k.y - k.h / 2) * size.height, (k.x + k.w / 2) * size.width, (k.y + k.h / 2) * size.height)
                if (l.round) drawOval(Tone.paper, Offset(r.left, r.top), Size(r.width(), r.height()), style = line)
                else drawRect(Tone.paper, Offset(r.left, r.top), Size(r.width(), r.height()), style = line)
            } else {
                val (hw, hh) = model.painter.halfExtent(l)
                val c = Offset(l.x * size.width, l.y * size.height)
                rotate(l.rotation, c) {
                    drawRect(Tone.paper, Offset(c.x - hw * size.width, c.y - hh * size.width), Size(2 * hw * size.width, 2 * hh * size.width), style = line)
                }
            }
            if (model.panel != Panel.FOLLOW && model.panel != Panel.MASK) handles(model, l, size.width, size.height, 12.dp.toPx()).forEachIndexed { i, o -> handle(i, o) }
        }
        if (model.panel == Panel.FOLLOW && l != null && l.kind != LayerKind.COVER) {
            val t = model.target
            val at = Offset((t.x - t.w / 2) * size.width, (t.y - t.h / 2) * size.height)
            drawRect(Tone.pencil, at, Size(t.w * size.width, t.h * size.height), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))))
            val c = Offset(t.x * size.width, t.y * size.height)
            val arm = 7.dp.toPx()
            drawLine(Tone.pencil, c - Offset(arm, 0f), c + Offset(arm, 0f), 2.dp.toPx())
            drawLine(Tone.pencil, c - Offset(0f, arm), c + Offset(0f, arm), 2.dp.toPx())
        }
    }
}

/** One round handle: 0 delete, 1 edit, 2 duplicate, 3 size and turn. */
private fun DrawScope.handle(kind: Int, o: Offset) {
    val u = 1.dp.toPx()
    val t = 1.7f * u
    drawCircle(Color(0x66000000), 12f * u, o)
    drawCircle(Tone.paper, 10.5f * u, o)
    fun line(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(Tone.ink, o + Offset(x0 * u, y0 * u), o + Offset(x1 * u, y1 * u), t, StrokeCap.Round)
    when (kind) {
        0 -> { line(-3.6f, -3.6f, 3.6f, 3.6f); line(3.6f, -3.6f, -3.6f, 3.6f) }
        1 -> { line(-4f, 4f, 3.4f, -3.4f); line(-4f, 4f, -1.4f, 3.6f); line(-4f, 4f, -3.6f, 1.4f); line(1.2f, -4.4f, 4.4f, -1.2f) }
        2 -> { drawRect(Tone.ink, o + Offset(-4.5f * u, -1.8f * u), Size(6.3f * u, 6.3f * u), style = Stroke(t)); line(-1.8f, -4.5f, 4.5f, -4.5f); line(4.5f, -4.5f, 4.5f, 1.8f) }
        else -> { line(-4f, -4f, 4f, 4f); line(-4f, -4f, -0.8f, -4f); line(-4f, -4f, -4f, -0.8f); line(4f, 4f, 0.8f, 4f); line(4f, 4f, 4f, 0.8f) }
    }
}

/**
 * The bottom row. With nothing chosen it holds the groups; choosing something on the timeline swaps in the tools for it,
 * and the arrow on the left goes back.
 */
@Composable
private fun Tools(app: AppModel, model: EditorModel, go: Launchers) {
    val inside = model.pick != null || model.menu != Menu.ROOT
    Row(Modifier.fillMaxWidth().background(Tone.bench).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        if (inside) Box(
            Modifier.padding(start = 6.dp).size(34.dp, 50.dp).clip(MaterialTheme.shapes.small).background(Tone.raised).clickable { if (model.pick != null) model.pick = null else model.menu = Menu.ROOT },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Back to all tools") }
        // Each set of tools starts from its own beginning.
        androidx.compose.runtime.key(model.pick?.javaClass, model.layer?.kind, model.menu) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp)) {
                val clip = model.clip
                val layer = model.layer
                when {
                    clip != null -> ClipTools(app, model, clip, go)
                    layer != null -> LayerTools(app, model, layer)
                    model.sound != null -> SoundTools(model)
                    else -> MenuTools(app, model, go)
                }
            }
        }
    }
}

@Composable
private fun ClipTools(app: AppModel, model: EditorModel, clip: Clip, go: Launchers) {
    val context = LocalContext.current.applicationContext
    val open = { p: Panel -> model.pause(); model.panel = p }
    val index = model.project.clips.indexOfFirst { it.id == clip.id }
    if (clip.uri in model.missing) ToolButton(Icons.Rounded.Autorenew, "Find file", tint = Tone.pencil, onClick = go.swap)
    ToolButton(Icons.Rounded.VerticalSplit, "Split") { model.split() }
    if (clip.isImage) ToolButton(Icons.Rounded.Timer, "Duration") { open(Panel.TIME) }
    else {
        ToolButton(Icons.Rounded.ContentCut, "Trim") { model.pause(); model.rest(); model.panel = Panel.CUT }
        ToolButton(Icons.Rounded.Speed, "Speed") { open(Panel.SPEED) }
        ToolButton(Icons.AutoMirrored.Rounded.VolumeUp, "Volume", enabled = clip.hasAudio) { open(Panel.VOLUME) }
    }
    ToolButton(Icons.Rounded.Animation, "Zoom") { open(Panel.ZOOM) }
    ToolButton(Icons.Rounded.Palette, "Filters") { open(Panel.LOOKS) }
    ToolButton(Icons.Rounded.Tune, "Adjust") { open(Panel.ADJUST) }
    ToolButton(Icons.Rounded.AutoFixHigh, "Effects") { open(Panel.EFFECTS) }
    ToolButton(Icons.Rounded.Layers, "Transition", enabled = index < model.project.clips.lastIndex) { open(Panel.TRANSITION) }
    ToolButton(Icons.Rounded.Portrait, "Background") { open(Panel.CUTOUT) }
    ToolButton(Icons.Rounded.Star, "Mask") { open(Panel.MASK) }
    if (!clip.isImage) {
        ToolButton(Icons.Rounded.Vibration, "Steady") { open(Panel.STEADY) }
        ToolButton(Icons.Rounded.CleaningServices, "Clean up", tint = Tone.pencil) { model.pause(); app.open(Screen.Clean(Uri.parse(clip.uri), clip.id)) }
    }
    ToolButton(Icons.Rounded.Crop, "Crop") { open(Panel.CROP) }
    ToolButton(Icons.AutoMirrored.Rounded.RotateRight, "Turn") { open(Panel.TURN) }
    ToolButton(Icons.Rounded.AcUnit, "Freeze") { model.freeze() }
    if (!clip.isImage) {
        ToolButton(Icons.Rounded.FastRewind, "Reverse") {
            model.pause()
            app.start("Reversing the clip") { progress ->
                val f = Reverser.run(context, Uri.parse(clip.uri), clip.startMs, clip.endMs, progress)
                model.replaceClip(clip.id, Uri.fromFile(keep(context.filesDir, f)), cleaned = false)
                null
            }
        }
        ToolButton(Icons.Rounded.GraphicEq, "Detach sound", enabled = clip.hasAudio) { model.detachSound() }
        ToolButton(Icons.Rounded.Filter, "Save frame") {
            val ms = clip.sourceAt((model.positionMs - model.project.clipStart(index)).coerceIn(0, clip.durationMs - 1))
            app.start("Saving the frame") {
                val b = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.androedit.media.MediaProbe.frame(context, Uri.parse(clip.uri), ms) } ?: error("That frame couldn't be read.")
                Finished(QuickTools.saveBitmap(context, b, "Frame"), Gallery.Kind.IMAGE)
            }
        }
    }
    ToolButton(Icons.Rounded.Autorenew, "Replace", onClick = go.swap)
    ToolButton(Icons.Rounded.ContentCopy, "Duplicate") { model.duplicate() }
    ToolButton(Icons.Rounded.FormatPaint, "Copy look") { model.copyLook() }
    if (model.canPaste) ToolButton(Icons.Rounded.ContentPaste, "Paste look", tint = Tone.pencil) { model.pasteLook() }
    ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert) { model.delete() }
}

@Composable
private fun LayerTools(app: AppModel, model: EditorModel, layer: Layer) {
    fun text(tab: TextTab) { model.textTab = tab; model.panel = Panel.TEXT }
    val picture = layer.kind == LayerKind.IMAGE || layer.kind == LayerKind.VIDEO
    when (layer.kind) {
        LayerKind.TEXT -> {
            ToolButton(Icons.Rounded.TextFields, "Edit") { text(TextTab.WRITE) }
            ToolButton(Icons.Rounded.AutoAwesome, "Styles") { text(TextTab.STYLES) }
            ToolButton(Icons.Rounded.FontDownload, "Font") { text(TextTab.FONT) }
            ToolButton(Icons.Rounded.Palette, "Colour") { text(TextTab.COLOUR) }
            ToolButton(Icons.Rounded.FormatSize, "Layout") { text(TextTab.LAYOUT) }
            ToolButton(Icons.Rounded.Animation, "Motion") { text(TextTab.MOTION) }
        }
        LayerKind.STICKER -> {
            ToolButton(Icons.Rounded.EmojiEmotions, "Change") { model.panel = Panel.STICKER }
            ToolButton(Icons.Rounded.Opacity, "Opacity") { model.panel = Panel.STYLE }
            ToolButton(Icons.Rounded.Animation, "Motion") { model.panel = Panel.MOTION }
        }
        LayerKind.COVER -> ToolButton(Icons.Rounded.BlurOn, "Style") { model.panel = Panel.COVER }
        LayerKind.IMAGE -> {
            ToolButton(Icons.Rounded.Opacity, "Opacity") { model.panel = Panel.STYLE }
            ToolButton(Icons.Rounded.Animation, "Motion") { model.panel = Panel.MOTION }
        }
        LayerKind.VIDEO -> ToolButton(Icons.Rounded.Tune, "Options") { model.panel = Panel.OVERLAY }
        LayerKind.FX -> {
            ToolButton(Icons.Rounded.AutoFixHigh, "Effect") { model.fxTab = 0; model.panel = Panel.FX_LAYER }
            ToolButton(Icons.Rounded.Palette, "Filter") { model.fxTab = 1; model.panel = Panel.FX_LAYER }
        }
    }
    if (picture) {
        ToolButton(Icons.Rounded.Portrait, "Background") { model.pause(); model.panel = Panel.CUTOUT }
        ToolButton(Icons.Rounded.Star, "Mask") { model.pause(); model.panel = Panel.MASK }
    }
    if (layer.caption) ToolButton(Icons.Rounded.ClosedCaption, "Captions") { model.panel = Panel.CAPTIONS }
    else if (layer.kind != LayerKind.FX) ToolButton(Icons.Rounded.CenterFocusStrong, "Follow") { model.pause(); model.panel = Panel.FOLLOW }
    if (layer.kind == LayerKind.TEXT) ToolButton(Icons.Rounded.RecordVoiceOver, "Read aloud") { model.pause(); model.panel = Panel.SPEAK }
    ToolButton(Icons.Rounded.VerticalSplit, "Split") { model.split() }
    ToolButton(Icons.Rounded.Timer, "Duration") { model.pause(); model.panel = Panel.TIME }
    if (!layer.caption && layer.kind != LayerKind.FX && layer.kind != LayerKind.COVER) {
        ToolButton(Icons.Rounded.FlipToFront, "To front") { model.restack(front = true) }
        ToolButton(Icons.Rounded.FlipToBack, "To back") { model.restack(front = false) }
    }
    ToolButton(Icons.Rounded.ContentCopy, "Duplicate") { model.duplicate() }
    ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert) { model.delete() }
}

@Composable
private fun SoundTools(model: EditorModel) {
    ToolButton(Icons.AutoMirrored.Rounded.VolumeUp, "Level") { model.panel = Panel.SOUND }
    ToolButton(Icons.Rounded.VerticalSplit, "Split") { model.split() }
    ToolButton(Icons.Rounded.Timer, "Duration") { model.pause(); model.panel = Panel.TIME }
    ToolButton(Icons.Rounded.GraphicEq, "Find beats", enabled = model.busy == null) { model.findBeats() }
    ToolButton(Icons.Rounded.ContentCopy, "Duplicate") { model.duplicate() }
    ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert) { model.delete() }
}

@Composable
private fun MenuTools(app: AppModel, model: EditorModel, go: Launchers) {
    val context = LocalContext.current.applicationContext
    val open = { p: Panel -> model.pause(); model.panel = p }
    when (model.menu) {
        Menu.ROOT -> {
            ToolButton(Icons.Rounded.ContentCut, "Edit") { model.takeClip() }
            ToolButton(Icons.Rounded.MusicNote, "Audio") { model.menu = Menu.AUDIO }
            ToolButton(Icons.Rounded.TextFields, "Text") { model.menu = Menu.TEXT }
            ToolButton(Icons.Rounded.PictureInPicture, "Overlay") { model.menu = Menu.OVERLAY }
            ToolButton(Icons.Rounded.AutoFixHigh, "Effects") { model.fxTab = 0; open(Panel.FX_LAYER) }
            ToolButton(Icons.Rounded.Palette, "Filters") { model.fxTab = 1; open(Panel.FX_LAYER) }
            ToolButton(Icons.Rounded.ClosedCaption, "Captions") { open(Panel.CAPTIONS) }
            ToolButton(Icons.Rounded.EmojiEmotions, "Stickers") { open(Panel.STICKER) }
            ToolButton(Icons.Rounded.Tune, "Adjust") { if (model.takeClip() != null) open(Panel.ADJUST) }
            ToolButton(Icons.Rounded.AspectRatio, "Canvas") { model.panel = Panel.CANVAS }
            ToolButton(Icons.Rounded.BookmarkAdd, "Template") { open(Panel.TEMPLATE) }
        }
        Menu.AUDIO -> {
            ToolButton(Icons.Rounded.LibraryMusic, "Sounds") { open(Panel.LIBRARY) }
            ToolButton(Icons.Rounded.MusicNote, "Your music", onClick = go.music)
            ToolButton(Icons.Rounded.Movie, "From video", onClick = go.fromVideo)
            ToolButton(Icons.Rounded.Mic, "Voice-over", onClick = go.record)
            ToolButton(Icons.Rounded.RecordVoiceOver, "Text to speech") { open(Panel.SPEAK) }
        }
        Menu.TEXT -> {
            ToolButton(Icons.Rounded.Add, "Add text") {
                model.pause()
                model.addLayer { a, b -> Layer(kind = LayerKind.TEXT, startMs = a, endMs = b, text = "Your text") }
                model.textTab = TextTab.WRITE
                model.panel = Panel.TEXT
            }
            ToolButton(Icons.Rounded.Title, "Title templates") { open(Panel.TITLES) }
            ToolButton(Icons.Rounded.ClosedCaption, "Auto captions") { open(Panel.CAPTIONS) }
            ToolButton(Icons.Rounded.EmojiEmotions, "Stickers") { open(Panel.STICKER) }
            ToolButton(Icons.Rounded.RecordVoiceOver, "Text to speech") { open(Panel.SPEAK) }
        }
        Menu.OVERLAY -> {
            ToolButton(Icons.Rounded.Movie, "Video", onClick = go.overlay)
            ToolButton(Icons.Rounded.Image, "Picture", onClick = go.picture)
            ToolButton(Icons.Rounded.BlurOn, "Cover") {
                model.addLayer { a, b -> Layer(kind = LayerKind.COVER, startMs = a, endMs = b) }
                model.panel = Panel.COVER
            }
            ToolButton(Icons.Rounded.Face, "Blur faces") {
                model.pause()
                val project = model.project
                app.start("Finding faces") { progress ->
                    val covers = QuickTools.coverFaces(context, project, progress)
                    if (covers.isEmpty()) model.message = "No faces were found."
                    else {
                        model.edit { it.copy(layers = it.layers + covers) }
                        model.message = "Check every face before you share: some may have been missed."
                    }
                    null
                }
            }
        }
    }
}

/** Moves a rendered clip out of the cache, since the project keeps using it. */
fun keep(filesDir: File, f: File): File {
    val dir = File(filesDir, "clips").apply { mkdirs() }
    val target = File(dir, "${com.androedit.model.newId()}.mp4")
    if (!f.renameTo(target)) { f.copyTo(target); f.delete() }
    return target
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(project: Project, side: Int, onSide: (Int) -> Unit, onClose: () -> Unit, onExport: (ExportOptions) -> Unit) {
    val context = LocalContext.current.applicationContext
    var quality by remember { mutableStateOf(Quality.BALANCED) }
    var hevc by remember { mutableStateOf(false) }
    var fps by remember { mutableStateOf(0) }
    val original by produceState<Exporter.Forecast?>(null, project) {
        val began = System.currentTimeMillis()
        try { value = Exporter.forecast(context, project) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("AndroEdit", "No forecast", e) }
        android.util.Log.i("AndroEdit", "AndroEdit: forecast took ${System.currentTimeMillis() - began} ms")
    }
    val same = side == 0
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Tone.bench) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Export", style = MaterialTheme.typography.headlineSmall)
            Text("Size", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "Same as original", 480 to "480p", 720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K").forEach { (v, l) -> Choice(l, side == v) { onSide(v) } }
            }
            Text("Frames per second", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Same as clips (${project.fps})", fps == 0) { fps = 0 }
                // More frames than were filmed would only repeat them.
                listOf(24, 30, 60).filter { it < project.fps }.forEach { v -> Choice("$v", fps == v) { fps = v } }
            }
            val f = original
            if (same) {
                val copied = f?.copied == true && fps == 0
                // An edited project is always rebuilt. Only plain cuts need a look at the files first.
                val waiting = f == null && fps == 0 && remember(project) { project.onlyCuts }
                val rate = if (fps == 0) f?.fps else fps
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Tone.raised).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (copied) Icons.Rounded.Verified else Icons.Rounded.HighQuality, null, Modifier.size(24.dp), tint = if (copied) Tone.sound else Tone.pencil)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(if (waiting) "Checking your videos" else if (copied) (if (f!!.plan!!.rebuiltMs * 2 < f.plan!!.lengthMs) "Original quality kept" else "Mostly rebuilt, at very high quality") else "Rebuilt at very high quality", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (waiting) "One moment" else if (copied) f!!.plan!!.summary else if (f?.losesHdr == true) "It has edits or different videos. HDR becomes standard colour." else "It has edits or different videos, so a new video is made.",
                            style = MaterialTheme.typography.bodyMedium, color = Tone.muted,
                        )
                    }
                }
                if (f != null) {
                    val bytes = if (copied) f.plan!!.bytes else (f.bitrate + 128_000L) / 8 * project.durationMs / 1000
                    Text("${f.width} × ${f.height}, $rate frames per second, about ${fileSize(bytes)}", style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted)
                }
                Button({ onExport(ExportOptions(0, fps = fps)) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Export video") }
                return@Column
            }
            Text("Quality", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Quality.entries.forEach { q -> Choice(q.label, quality == q) { quality = q } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Save as HEVC", style = MaterialTheme.typography.titleSmall)
                    Text("About a third smaller, but some older devices can't play it.", style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
                }
                Switch(hevc, { hevc = it })
            }
            val options = ExportOptions(side, quality, hevc, fps)
            val (w, h) = project.canvasSize(side)
            val bytes = (Exporter.bitrate(w, h, (if (fps == 0) project.fps else fps).toFloat(), options) + 128_000L) / 8 * project.durationMs / 1000
            Text("$w × $h, about ${fileSize(bytes)}", style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted)
            Button({ onExport(options) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Export video") }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, action: String, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onClose, { TextButton({ onClose(); onConfirm() }) { Text(action, color = Tone.alert) } },
        dismissButton = { TextButton(onClose) { Text("Keep") } },
        title = { Text(title) }, text = { Text(text) }, containerColor = Tone.bench,
    )
}
