package com.androedit.ui

import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.setProgress
import kotlin.math.abs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import android.graphics.Bitmap
import android.net.Uri

fun clock(ms: Long, tenths: Boolean = false): String {
    val s = ms / 1000
    val base = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    return if (tenths) "$base.${ms / 100 % 10}" else base
}

fun fileSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    else -> "%d KB".format(maxOf(1, bytes / 1000))
}

/** Digits keep their width, so running times don't jitter. */
val TextStyle.tabular get() = copy(fontFeatureSettings = "tnum")

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text(title, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
fun ToolButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = Tone.paper, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier.widthIn(min = 66.dp).clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val c = if (enabled) tint else Tone.muted.copy(alpha = 0.45f)
        Icon(icon, null, Modifier.size(23.dp), tint = c)
        Text(label, style = MaterialTheme.typography.labelSmall, color = c, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/**
 * One setting. The name and value sit above a slim track. Tap to jump, drag from anywhere for fine control, double-tap to reset.
 * A setting that goes both ways fills from its middle.
 */
@Composable
fun LabeledSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, show: String,
    modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (Float) -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Tone.muted, maxLines = 1)
            Text(show, style = MaterialTheme.typography.labelMedium.tabular, maxLines = 1)
        }
        Track(label, value, range, Modifier.fillMaxWidth(), onDone, onChange)
    }
}

@Composable
fun Track(label: String, value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val now by rememberUpdatedState(value.coerceIn(range.start, range.endInclusive))
    val send by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val haptic = LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    val first = remember(label) { value }
    val span = range.endInclusive - range.start
    val both = range.start < 0 && range.endInclusive > 0
    val rest = if (both) 0f else first
    val grow by animateFloatAsState(if (held) 1f else 0f, label = "thumb")
    Canvas(
        modifier.height(34.dp).semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(now, range)
            setProgress { v -> send(v.coerceIn(range.start, range.endInclusive)); done(); true }
        }
            .pointerInput(range) {
                val inset = 11.dp.toPx()
                detectTapGestures(
                    onDoubleTap = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); send(rest); done() },
                    onTap = { o -> send(range.start + ((o.x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f) * span); done() },
                )
            }
            .pointerInput(range) {
                val inset = 11.dp.toPx()
                var raw = 0f
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        held = true
                        // Grabbing the thumb moves it from where it is; grabbing elsewhere brings it to the finger.
                        val at = inset + (now - range.start) / span * (size.width - 2 * inset)
                        raw = if (abs(o.x - at) < 40.dp.toPx()) now else range.start + ((o.x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f) * span
                    },
                    onDragEnd = { held = false; done() }, onDragCancel = { held = false; done() },
                ) { c, dx ->
                    c.consume()
                    val before = now
                    raw = (raw + dx / (size.width - 2 * inset) * span).coerceIn(range.start, range.endInclusive)
                    if ((both && before * raw < 0) || (raw == range.start && before != raw) || (raw == range.endInclusive && before != raw)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    send(raw)
                }
            },
    ) {
        val inset = 11.dp.toPx()
        val w = size.width - 2 * inset
        val y = size.height / 2
        val x = inset + (now - range.start) / span * w
        val from = if (both) inset + (0 - range.start) / span * w else inset
        drawLine(Tone.line, Offset(inset, y), Offset(inset + w, y), 4.dp.toPx(), StrokeCap.Round)
        if (abs(x - from) > 1) drawLine(Tone.pencil, Offset(from, y), Offset(x, y), 4.dp.toPx(), StrokeCap.Round)
        if (both) drawCircle(if (now == 0f) Tone.pencil else Tone.muted, 3.dp.toPx(), Offset(from, y))
        if (grow > 0) drawCircle(Tone.pencil.copy(alpha = 0.22f * grow), (10 + 6 * grow).dp.toPx(), Offset(x, y))
        drawCircle(Tone.paper, (8.5f + 1.5f * grow).dp.toPx(), Offset(x, y))
    }
}

@Composable
fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val back by animateColorAsState(if (selected) Tone.paper else Tone.raised, label = "chip")
    Box(
        modifier.height(34.dp).clip(CircleShape).background(back).clickable(onClick = onClick).semantics { this.selected = selected }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) Tone.ink else Tone.paper, maxLines = 1) }
}

@Composable
fun Swatch(color: Long, selected: Boolean, name: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick).padding(4.dp)
            .border(2.dp, if (selected) Tone.pencil else Tone.line, CircleShape).padding(5.dp).clip(CircleShape)
            .background(if (color == 0L) Color.Transparent else Color(color)).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { if (color == 0L) Icon(Icons.Rounded.Close, null, Modifier.size(14.dp), tint = Tone.muted) }
}

/** Opens Android's photo picker, which needs no storage permission. */
@Composable
fun rememberPicker(max: Int, type: ActivityResultContracts.PickVisualMedia.VisualMediaType, onPicked: (List<Uri>) -> Unit): () -> Unit {
    val request = PickVisualMediaRequest(type)
    return if (max == 1) {
        val l = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) onPicked(listOf(it)) };
        { l.launch(request) }
    } else {
        val l = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(max)) { if (it.isNotEmpty()) onPicked(it) };
        { l.launch(request) }
    }
}

@Composable
fun Thumb(uri: String, ms: Long, modifier: Modifier = Modifier, isImage: Boolean = false) {
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(Thumbs.cached(uri, ms), uri, ms) { value = Thumbs.load(context, uri, ms, isImage) }
    Box(modifier.background(Tone.raised)) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** One file being played: where it is, how long it is, and the two things you can do with it. */
class Playback(val player: ExoPlayer) {
    var aspect by mutableFloatStateOf(16f / 9f)
    var playing by mutableStateOf(false)
    var position by mutableLongStateOf(0)
    var length by mutableLongStateOf(1)
    fun toggle() { if (playing) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); player.play() } }
    fun seek(ms: Long) { player.pause(); player.seekTo(ms); position = ms }
}

@Composable
fun rememberPlayback(uri: Uri): Playback {
    val context = LocalContext.current
    val p = remember(uri) { Playback(ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(uri)); prepare() }) }
    DisposableEffect(p) {
        p.player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) { if (videoSize.height > 0) p.aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height }
            override fun onIsPlayingChanged(isPlaying: Boolean) { p.playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) p.length = maxOf(1, p.player.duration) }
        })
        onDispose { p.player.release() }
    }
    OnLeave { p.player.pause() }
    LaunchedEffect(p, p.playing) { while (p.playing) { p.position = p.player.currentPosition; delay(33) } }
    return p
}

/** The picture, with nothing on it but a play button while it stands still. Tap anywhere to play or pause. */
@Composable
fun PlayStage(p: Playback, modifier: Modifier = Modifier, button: Boolean = true, beforePlay: () -> Unit = {}) {
    Box(modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = if (p.playing) "Pause" else "Play") { if (!p.playing) beforePlay(); p.toggle() }, contentAlignment = Alignment.Center) {
        AndroidView({ TextureView(it) }, Modifier.aspectRatio(p.aspect.coerceIn(0.2f, 5f)), update = { p.player.setVideoTextureView(it) })
        AnimatedVisibility(button && !p.playing, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(Tone.ink.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.PlayArrow, "Play", Modifier.size(38.dp)) }
        }
    }
}

/** Plays one file with a simple progress line. */
@Composable
fun VideoBox(uri: Uri, modifier: Modifier = Modifier) {
    val p = rememberPlayback(uri)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        PlayStage(p, Modifier.weight(1f).fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(clock(p.position), style = MaterialTheme.typography.labelMedium.tabular)
            Track("Position", p.position.toFloat(), 0f..p.length.toFloat(), Modifier.weight(1f).padding(horizontal = 8.dp)) { p.seek(it.toLong()) }
            Text(clock(p.length), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
        }
    }
}

/**
 * Works on [value] whenever it changes. Work that has begun is finished and shown, and then the newest value is taken, so the picture
 * follows a finger on a slider instead of waiting for it to stop.
 */
@Composable
fun <T> Follow(value: T, work: suspend (T) -> Unit) {
    val now by rememberUpdatedState(value)
    val run by rememberUpdatedState(work)
    LaunchedEffect(Unit) {
        snapshotFlow { now }.collect {
            // One preview that fails, for want of memory for instance, mustn't take the app down with it.
            try { run(it) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("AndroEdit", "Preview", e) } catch (e: OutOfMemoryError) { android.util.Log.w("AndroEdit", "Preview", e) }
        }
    }
}

/** Sound and video stop when the app is left, and don't go on behind another one. */
@Composable
fun OnLeave(stop: () -> Unit) = LifecycleEventEffect(Lifecycle.Event.ON_STOP) { stop() }
