package com.androedit.ui

import android.app.Application
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.androedit.media.LayerPainter
import com.androedit.media.SampleFiles
import com.androedit.media.TemplateReel
import com.androedit.model.Project
import com.androedit.model.Template
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun facts(t: Template) = listOf(if (t.slots == 1) "1 clip" else "${t.slots} clips", clock(t.project.durationMs)).joinToString(", ")

/** False while the app is in the background, or when the phone is set to show no animations. */
@Composable
private fun rememberMoving(): Boolean {
    val context = LocalContext.current
    val life = (context as? ComponentActivity)?.lifecycle
    var on by remember { mutableStateOf(life?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true) }
    DisposableEffect(life) {
        val watch = LifecycleEventObserver { _, _ -> on = life?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true }
        life?.addObserver(watch)
        onDispose { life?.removeObserver(watch) }
    }
    val allowed = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    return on && allowed
}

private class Still(val picture: ImageBitmap, val project: Project, val ms: Long)
private val Stills = android.util.LruCache<String, Still>(24)

/** The template at work on sample pictures: its real cuts, effects, transitions and text, only smaller and without sound. */
@Composable
fun ReelView(t: Template, moving: Boolean, modifier: Modifier = Modifier, hold: () -> Boolean = { false }) = BoxWithConstraints(modifier.background(Tone.raised)) {
    val context = LocalContext.current.applicationContext
    val painter = remember { LayerPainter(context) }
    val k = with(LocalDensity.current) { minOf(1f, 640f / maxOf(maxWidth.toPx(), maxHeight.toPx())) * density }
    val w = maxOf(16, (maxWidth.value * k).toInt() and 1.inv())
    val h = maxOf(16, (maxHeight.value * k).toInt() and 1.inv())
    var project by remember(t) { mutableStateOf<Project?>(null) }
    var frame by remember(t) { mutableStateOf<ImageBitmap?>(null) }
    var ms by remember(t) { mutableLongStateOf(0L) }
    val wait by rememberUpdatedState(hold)
    // Seen before: its picture is there at once, while the moving one is made ready.
    val seen = remember(t, w, h) { Stills.get("${t.id} $w $h") }
    LaunchedEffect(t, w, h, moving) {
        var reel: TemplateReel? = null
        try {
            // Nothing is made ready, or moves, while a finger is scrolling past.
            while (wait()) delay(60)
            val p = SampleFiles.project(context, t)
            // Opened here, or the first drawing would wait for them.
            withContext(kotlinx.coroutines.Dispatchers.IO) { p.layers.forEach { LayerPainter.typeface(context, it) } }
            reel = TemplateReel(context, p, w, h)
            reel.open()
            project = p
            // Standing still, it shows a moment with the title on it.
            val still = p.layers.firstOrNull()?.let { (it.startMs + it.endMs) / 2 } ?: (p.clips[0].durationMs / 2)
            if (!moving) { frame = reel.draw(still).asImageBitmap(); ms = still; return@LaunchedEffect }
            var began = System.nanoTime() - ms * 1_000_000
            if (seen == null) { val b = reel.draw(still); Stills.put("${t.id} $w $h", Still(b.copy(android.graphics.Bitmap.Config.RGB_565, false).asImageBitmap(), p, still)) }
            while (true) {
                if (wait()) {
                    val from = System.nanoTime()
                    while (wait()) delay(60)
                    began += System.nanoTime() - from
                }
                val from = System.nanoTime()
                val at = (from - began) / 1_000_000 % p.durationMs
                val b = reel.draw(at)
                frame = b.asImageBitmap()
                ms = at
                delay((62 - (System.nanoTime() - from) / 1_000_000).coerceAtLeast(8))
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { Log.w("AndroEdit", "The preview of ${t.id} couldn't be drawn", e)
        } finally { reel?.let { r -> withContext(NonCancellable) { r.close() } } }
    }
    val f = frame ?: seen?.picture
    val p = project?.takeIf { frame != null } ?: seen?.project
    val at = if (frame != null) ms else seen?.ms ?: 0L
    if (f != null && p != null) Canvas(Modifier.fillMaxSize()) {
        drawImage(f, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1))
        drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, size.height, p.layers, at) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TemplateCard(t: Template, height: Dp, hold: () -> Boolean, onOpen: () -> Unit, onHold: () -> Unit) {
    val moving = rememberMoving()
    Column(Modifier.width(height * t.project.aspect).clip(MaterialTheme.shapes.medium).combinedClickable(onClick = onOpen, onLongClick = onHold)) {
        ReelView(t, moving, Modifier.fillMaxWidth().height(height).clip(MaterialTheme.shapes.medium), hold)
        Text(t.name, Modifier.padding(start = 2.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(facts(t), Modifier.padding(start = 2.dp, top = 1.dp, bottom = 4.dp), style = MaterialTheme.typography.labelSmall.tabular, color = Tone.muted, maxLines = 1)
    }
}

/** The template playing in full, with its music, before any clips are chosen. */
@Composable
fun TemplateScreen(app: AppModel, t: Template) {
    val context = LocalContext.current.applicationContext
    // Fewer clips are fine: they are used again at different moments.
    val pick = rememberPicker(maxOf(2, t.slots), PickVisualMedia.ImageAndVideo) { app.fillTemplate(t, it) }
    val project by produceState<Project?>(null, t) { value = runCatching { SampleFiles.project(context, t) }.getOrNull() }
    var quiet by remember { mutableStateOf(false) }
    val model = remember(project) { project?.let { EditorModel(context as Application, it) {} } }
    DisposableEffect(model) { onDispose { model?.release() } }
    OnLeave { model?.pause() }
    Column(Modifier.fillMaxSize()) {
        StudioBar(t.name, { app.back() }) {
            IconButton({ quiet = !quiet; model?.muted = quiet }) { Icon(if (quiet) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, if (quiet) "Turn the sound on" else "Turn the sound off") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) { if (model != null) Showing(model, t) }
        Desk {
            Text(t.about, style = MaterialTheme.typography.titleMedium)
            Text("${facts(t)}, ${t.project.ratio.label}", style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted)
            MainButton("Choose clips", Modifier.fillMaxWidth()) { model?.pause(); pick() }
            Text("Pick up to ${maxOf(2, t.slots)} videos or photos, in the order you want them. You can change everything afterwards.", style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        }
    }
}

@Composable
private fun Showing(model: EditorModel, t: Template) {
    var seen by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val length = model.project.durationMs
    LaunchedEffect(model) { while (!model.start()) delay(40) }
    LaunchedEffect(model.playing, model.positionMs > 60) {
        if (model.playing && model.positionMs > 60) seen = true
        // Round and round, until it is stopped or left.
        if (seen && !model.playing && !held && model.positionMs >= length - 150) model.toggle()
    }
    Preview(model, Modifier.fillMaxSize())
    // The player takes a moment to start, so until then the small version stands in.
    AnimatedVisibility(!seen, enter = fadeIn(), exit = fadeOut()) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ReelView(t, false, if (maxWidth / maxHeight > t.project.aspect) Modifier.height(maxHeight).aspectRatio(t.project.aspect, true) else Modifier.width(maxWidth).aspectRatio(t.project.aspect))
        }
    }
    Box(
        Modifier.fillMaxSize().semantics { contentDescription = "Template preview" }
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = if (model.playing) "Pause" else "Play") { held = model.playing; model.toggle() },
        contentAlignment = Alignment.Center,
    ) {
        if (held) Box(Modifier.size(64.dp).clip(CircleShape).background(Tone.ink.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(38.dp)) }
        Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)) {
            drawLine(Tone.paper.copy(alpha = 0.25f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height)
            drawLine(Tone.pencil, Offset(0f, size.height / 2), Offset(size.width * model.positionMs / maxOf(1, length), size.height / 2), size.height)
        }
    }
}
