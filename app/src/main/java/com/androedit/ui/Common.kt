package com.androedit.ui

import android.view.TextureView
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
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
        modifier.widthIn(min = 68.dp).clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val c = if (enabled) tint else Tone.muted.copy(alpha = 0.45f)
        Icon(icon, null, Modifier.size(23.dp), tint = c)
        Text(label, style = MaterialTheme.typography.labelSmall, color = c, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
fun LabeledSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, show: String,
    modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (Float) -> Unit,
) {
    Row(modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(92.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted, maxLines = 1)
        Slider(
            value.coerceIn(range.start, range.endInclusive), onChange, Modifier.weight(1f).semantics { contentDescription = label },
            valueRange = range, onValueChangeFinished = onDone,
            colors = SliderDefaults.colors(inactiveTrackColor = Tone.line),
        )
        Text(show, Modifier.width(52.dp), style = MaterialTheme.typography.labelMedium.tabular, textAlign = TextAlign.End, maxLines = 1)
    }
}

@Composable
fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilterChip(
        selected, onClick, { Text(label, maxLines = 1) }, modifier,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Transparent, labelColor = Tone.paper,
            selectedContainerColor = Tone.paper, selectedLabelColor = Tone.ink,
        ),
        border = FilterChipDefaults.filterChipBorder(true, selected, borderColor = Tone.line),
    )
}

@Composable
fun Swatch(color: Long, selected: Boolean, name: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick).padding(4.dp)
            .border(2.dp, if (selected) Tone.pencil else Tone.line, CircleShape).padding(5.dp).clip(CircleShape)
            .background(if (color == 0L) Color.Transparent else Color(color)).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { if (color == 0L) Text("–", color = Tone.muted) }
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

/** Plays one file with a play button and a seek bar. */
@Composable
fun VideoBox(uri: Uri, modifier: Modifier = Modifier, onPosition: (Long) -> Unit = {}, seekTo: Long? = null) {
    val context = LocalContext.current
    var aspect by remember(uri) { mutableStateOf(16f / 9f) }
    var playing by remember(uri) { mutableStateOf(false) }
    var position by remember(uri) { mutableLongStateOf(0) }
    var length by remember(uri) { mutableLongStateOf(1) }
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(uri)); prepare() }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) length = maxOf(1, player.duration) }
        }
        player.addListener(l)
        onDispose { player.release() }
    }
    LaunchedEffect(player, playing) { while (playing) { position = player.currentPosition; onPosition(position); delay(50) } }
    LaunchedEffect(seekTo) { if (seekTo != null) { player.pause(); player.seekTo(seekTo); position = seekTo } }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AndroidView({ TextureView(it) }, Modifier.aspectRatio(aspect.coerceIn(0.2f, 5f)), update = { player.setVideoTextureView(it) })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                if (playing) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); player.play() }
            }) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play") }
            Slider(
                position.toFloat().coerceIn(0f, length.toFloat()), { position = it.toLong(); player.seekTo(position); onPosition(position) },
                Modifier.weight(1f).semantics { contentDescription = "Position" }, valueRange = 0f..length.toFloat(),
                colors = SliderDefaults.colors(inactiveTrackColor = Tone.line),
            )
            Text(clock(position), Modifier.width(52.dp), style = MaterialTheme.typography.labelMedium.tabular, textAlign = TextAlign.End)
        }
    }
}
