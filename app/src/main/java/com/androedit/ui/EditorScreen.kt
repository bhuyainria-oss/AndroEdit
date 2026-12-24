package com.androedit.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.RectF
import android.net.Uri
import android.view.SurfaceView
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
import androidx.compose.material.icons.rounded.ZoomIn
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
import androidx.compose.ui.text.style.TextAlign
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
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

@Composable
fun EditorScreen(app: AppModel, screen: Screen.Editor) {
    val context = LocalContext.current
    val model = remember(screen) { EditorModel(context.applicationContext as Application, screen.project, app::saveDraft) }
    val snackbar = remember { SnackbarHostState() }
    var exporting by remember { mutableStateOf(false) }

    DisposableEffect(model) { onDispose { model.release() } }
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
            model.panel != null -> model.panel = null
            model.pick != null -> model.pick = null
            else -> app.back()
        }
    }

    val addClips = rememberPicker(20, ActivityResultContracts.PickVisualMedia.ImageAndVideo) { model.addClips(it) }
    val addPicture = rememberPicker(1, ActivityResultContracts.PickVisualMedia.ImageOnly) { u ->
        com.androedit.media.MediaProbe.keepAccess(context, u[0])
        model.addLayer { a, b -> Layer(kind = LayerKind.IMAGE, startMs = a, endMs = b, uri = u[0].toString(), size = 0.35f, shadow = false) }
    }
    val addOverlay = rememberPicker(1, ActivityResultContracts.PickVisualMedia.VideoOnly) { model.addOverlay(it[0]) }
    val swap = rememberPicker(1, ActivityResultContracts.PickVisualMedia.ImageAndVideo) { u -> model.clip?.let { model.swapClip(it.id, u[0]) } }
    val addSound = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) model.addSound(it) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) model.panel = Panel.VOICE else model.message = "Voice-over needs the microphone permission."
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            TopBar(model.project.name, { app.back() }) {
                Button({ model.pause(); exporting = true }, Modifier.padding(horizontal = 8.dp)) { Text("Export") }
            }
            if (model.panel == Panel.CROP && model.clip != null) {
                CropEditor(model, Modifier.weight(1f))
            } else {
                Preview(model, Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(clock(model.positionMs, tenths = true), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium.tabular)
                    IconButton(model::undo, enabled = model.canUndo) { Icon(Icons.Rounded.Undo, "Undo") }
                    IconButton(model::toggle) { Icon(if (model.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (model.playing) "Pause" else "Play", Modifier.size(30.dp)) }
                    IconButton(model::redo, enabled = model.canRedo) { Icon(Icons.Rounded.Redo, "Redo") }
                    KeyButton(model.keyHere, model::toggleKey)
                    Text(clock(model.project.durationMs, tenths = true), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted, textAlign = TextAlign.End)
                }
                Timeline(model, addClips, Modifier.fillMaxWidth().height(if (model.panel == null) 176.dp else 92.dp))
                val panel = model.panel
                if (panel != null) PanelHost(app, model, panel)
                else Tools(app, model, addClips, addPicture, addOverlay, swap, { addSound.launch(arrayOf("audio/*")) }) {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) model.panel = Panel.VOICE
                    else askMic.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
        // At the top, so a message never covers the tools or a panel.
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
    }

    if (exporting) ExportSheet(model.project, { exporting = false }) { options ->
        exporting = false
        val project = model.project
        app.start("Exporting ${project.name}") { progress ->
            val file = Exporter.project(context.applicationContext, project, options, progress)
            Finished(Gallery.save(context.applicationContext, file, Gallery.Kind.VIDEO), Gallery.Kind.VIDEO)
        }
    }
}

/** Adds a keyframe at the playhead, or removes the one that is there. */
@Composable
private fun KeyButton(here: Boolean?, onClick: () -> Unit) {
    IconButton(onClick, enabled = here != null) {
        Canvas(Modifier.size(24.dp).semantics { contentDescription = if (here == true) "Remove keyframe" else "Add keyframe" }) {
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
private fun Preview(model: EditorModel, modifier: Modifier) {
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

@Composable
private fun LayerStage(model: EditorModel, modifier: Modifier) {
    val project by rememberUpdatedState(model.project)
    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTapGestures { o ->
                    val p = Offset(o.x / size.width, o.y / size.height)
                    val found = project.layers.lastOrNull { it.visibleAt(model.positionMs) && hit(model, it, p, project.aspect) }
                    if (found == null && model.panel == Panel.ZOOM) return@detectTapGestures
                    model.pick = found?.let { Pick.OfLayer(it.id) }
                    if (found == null) model.panel = null
                }
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, turn ->
                    model.nudge(pan.x / size.width, pan.y / size.height, zoom, turn)
                }
            },
    ) {
        val ms = model.positionMs
        model.redraw  // reading it redraws the canvas once a prepared picture arrives
        drawIntoCanvas { model.painter.draw(it.nativeCanvas, size.width, size.height, project.layers, ms, animate = model.playing) }
        val l = model.layer?.at(ms)
        if (l != null && l.visibleAt(ms) && !model.playing) {
            val line = Stroke(1.5.dp.toPx())
            if (l.kind == LayerKind.COVER) {
                val k = l.coverAt(ms)
                val r = RectF((k.x - k.w / 2) * size.width, (k.y - k.h / 2) * size.height, (k.x + k.w / 2) * size.width, (k.y + k.h / 2) * size.height)
                if (l.round) drawOval(Tone.pencil, Offset(r.left, r.top), Size(r.width(), r.height()), style = line)
                else drawRect(Tone.pencil, Offset(r.left, r.top), Size(r.width(), r.height()), style = line)
            } else {
                val (hw, hh) = model.painter.halfExtent(l)
                val c = Offset(l.x * size.width, l.y * size.height)
                rotate(l.rotation, c) {
                    drawRect(Tone.pencil, Offset(c.x - hw * size.width, c.y - hh * size.width), Size(2 * hw * size.width, 2 * hh * size.width), style = line)
                }
            }
        }
    }
}

@Composable
private fun Tools(app: AppModel, model: EditorModel, addClips: () -> Unit, addPicture: () -> Unit, addOverlay: () -> Unit, swap: () -> Unit, addSound: () -> Unit, record: () -> Unit) {
    val context = LocalContext.current.applicationContext
    Row(Modifier.fillMaxWidth().background(Tone.bench).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp)) {
        val clip = model.clip
        val layer = model.layer
        when {
            clip != null -> {
                val open = { p: Panel -> model.pause(); model.panel = p }
                val index = model.project.clips.indexOfFirst { it.id == clip.id }
                if (clip.uri in model.missing) ToolButton(Icons.Rounded.Autorenew, "Find file", tint = Tone.pencil, onClick = swap)
                ToolButton(Icons.Rounded.VerticalSplit, "Split") { model.split() }
                ToolButton(Icons.Rounded.ContentCut, "Cut out") { open(Panel.CUT) }
                if (!clip.isImage) {
                    ToolButton(Icons.Rounded.Speed, "Speed") { open(Panel.SPEED) }
                    ToolButton(Icons.AutoMirrored.Rounded.VolumeUp, "Volume", enabled = clip.hasAudio) { open(Panel.VOLUME) }
                }
                ToolButton(Icons.Rounded.AcUnit, "Freeze") { model.freeze() }
                ToolButton(Icons.Rounded.ZoomIn, "Zoom") { open(Panel.ZOOM) }
                ToolButton(Icons.Rounded.Portrait, "Background") { open(Panel.CUTOUT) }
                ToolButton(Icons.Rounded.Crop, "Crop") { open(Panel.CROP) }
                ToolButton(Icons.AutoMirrored.Rounded.RotateRight, "Turn") { open(Panel.TURN) }
                ToolButton(Icons.Rounded.Palette, "Looks") { open(Panel.LOOKS) }
                ToolButton(Icons.Rounded.Tune, "Adjust") { open(Panel.ADJUST) }
                ToolButton(Icons.Rounded.AutoFixHigh, "Effects") { open(Panel.EFFECTS) }
                ToolButton(Icons.Rounded.Layers, "Transition", enabled = index < model.project.clips.lastIndex) { open(Panel.TRANSITION) }
                if (!clip.isImage) {
                    ToolButton(Icons.Rounded.CleaningServices, "Clean up", tint = Tone.pencil) { model.pause(); app.open(Screen.Clean(Uri.parse(clip.uri), clip.id)) }
                    ToolButton(Icons.Rounded.FastRewind, "Reverse") {
                        model.pause()
                        app.start("Reversing the clip") { progress ->
                            val f = Reverser.run(context, Uri.parse(clip.uri), clip.startMs, clip.endMs, progress)
                            model.replaceClip(clip.id, Uri.fromFile(keep(context.filesDir, f)), cleaned = false)
                            null
                        }
                    }
                    ToolButton(Icons.Rounded.Filter, "Save frame") {
                        val ms = clip.sourceAt((model.positionMs - model.project.clipStart(index)).coerceIn(0, clip.durationMs - 1))
                        app.start("Saving the frame") {
                            val b = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.androedit.media.MediaProbe.frame(context, Uri.parse(clip.uri), ms) } ?: error("That frame couldn't be read.")
                            Finished(QuickTools.saveBitmap(context, b, "Frame"), Gallery.Kind.IMAGE)
                        }
                    }
                }
                ToolButton(Icons.Rounded.Autorenew, "Replace", onClick = swap)
                ToolButton(Icons.Rounded.ContentCopy, "Duplicate") { model.duplicate() }
                ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert) { model.delete() }
            }
            layer != null -> {
                when (layer.kind) {
                    LayerKind.TEXT -> {
                        ToolButton(Icons.Rounded.TextFields, "Edit") { model.panel = Panel.TEXT }
                        ToolButton(Icons.Rounded.Palette, "Style") { model.panel = Panel.STYLE }
                    }
                    LayerKind.STICKER -> ToolButton(Icons.Rounded.EmojiEmotions, "Change") { model.panel = Panel.STICKER }
                    LayerKind.COVER -> ToolButton(Icons.Rounded.BlurOn, "Style") { model.panel = Panel.COVER }
                    LayerKind.IMAGE -> {
                        ToolButton(Icons.Rounded.Opacity, "Opacity") { model.panel = Panel.STYLE }
                        ToolButton(Icons.Rounded.Portrait, "Background") { model.panel = Panel.CUTOUT }
                    }
                    LayerKind.VIDEO -> {
                        ToolButton(Icons.Rounded.Tune, "Options") { model.panel = Panel.OVERLAY }
                        ToolButton(Icons.Rounded.Portrait, "Background") { model.pause(); model.panel = Panel.CUTOUT }
                    }
                }
                if (layer.caption) ToolButton(Icons.Rounded.ClosedCaption, "Captions") { model.panel = Panel.CAPTIONS }
                else if (layer.kind != LayerKind.COVER && layer.kind != LayerKind.VIDEO) ToolButton(Icons.Rounded.Animation, "Motion") { model.panel = Panel.MOTION }
                if (!layer.caption && layer.kind != LayerKind.VIDEO) ToolButton(Icons.Rounded.SwapHoriz, "Full length") { model.layerEdit { it.copy(startMs = 0, endMs = model.project.durationMs) } }
                ToolButton(Icons.Rounded.ContentCopy, "Duplicate") { model.duplicate() }
                ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert) { model.delete() }
            }
            model.sound != null -> {
                ToolButton(Icons.AutoMirrored.Rounded.VolumeUp, "Level") { model.panel = Panel.SOUND }
                ToolButton(Icons.Rounded.ContentCopy, "Duplicate") { model.duplicate() }
                ToolButton(Icons.Rounded.Delete, "Delete", tint = Tone.alert) { model.delete() }
            }
            else -> {
                ToolButton(Icons.Rounded.Add, "Add clip", onClick = addClips)
                ToolButton(Icons.Rounded.VerticalSplit, "Split") { model.split() }
                ToolButton(Icons.Rounded.MusicNote, "Music", onClick = addSound)
                ToolButton(Icons.Rounded.LibraryMusic, "Sounds") { model.pause(); model.panel = Panel.LIBRARY }
                ToolButton(Icons.Rounded.Mic, "Voice", onClick = record)
                ToolButton(Icons.Rounded.TextFields, "Text") {
                    model.addLayer { a, b -> Layer(kind = LayerKind.TEXT, startMs = a, endMs = b, text = "Your text") }
                    model.panel = Panel.TEXT
                }
                ToolButton(Icons.Rounded.ClosedCaption, "Captions") { model.pause(); model.panel = Panel.CAPTIONS }
                ToolButton(Icons.Rounded.PictureInPicture, "Overlay", onClick = addOverlay)
                ToolButton(Icons.Rounded.EmojiEmotions, "Sticker") { model.panel = Panel.STICKER }
                ToolButton(Icons.Rounded.Image, "Picture", onClick = addPicture)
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
                ToolButton(Icons.Rounded.AspectRatio, "Canvas") { model.panel = Panel.CANVAS }
                ToolButton(Icons.Rounded.BookmarkAdd, "Template") { model.panel = Panel.TEMPLATE }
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
private fun ExportSheet(project: Project, onClose: () -> Unit, onExport: (ExportOptions) -> Unit) {
    var side by remember { mutableStateOf(1080) }
    var quality by remember { mutableStateOf(Quality.BALANCED) }
    var hevc by remember { mutableStateOf(false) }
    var fps by remember { mutableStateOf(0) }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Tone.bench) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Export", style = MaterialTheme.typography.headlineSmall)
            Text("Size", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(480 to "480p", 720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K").forEach { (v, l) -> Choice(l, side == v) { side = v } }
            }
            Text("Frames per second", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Same as clips (${project.fps})", fps == 0) { fps = 0 }
                // More frames than were filmed would only repeat them.
                listOf(24, 30, 60).filter { it < project.fps }.forEach { v -> Choice("$v", fps == v) { fps = v } }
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
