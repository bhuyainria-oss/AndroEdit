package com.androedit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.androedit.media.ExportOptions
import com.androedit.media.Exporter
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import com.androedit.media.Quality
import com.androedit.media.QuickTools
import com.androedit.media.Reverser
import com.androedit.media.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConvertScreen(app: AppModel, screen: Screen.Convert) {
    val context = LocalContext.current.applicationContext
    val uri = screen.uri
    val task = screen.task
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var range by remember { mutableStateOf(0f..1f) }
    var seek by remember { mutableStateOf<Long?>(null) }
    var at by remember { mutableLongStateOf(0L) }
    var side by remember { mutableStateOf(720) }
    var quality by remember { mutableStateOf(Quality.BALANCED) }
    var gifWidth by remember { mutableStateOf(480) }
    var fps by remember { mutableStateOf(12) }

    LaunchedEffect(uri) {
        try {
            val i = withContext(Dispatchers.IO) { MediaProbe.video(context, uri) }
            info = i
            range = 0f..(if (task == Task.GIF) min(i.durationMs, 5000L) else i.durationMs).toFloat()
        } catch (e: Exception) { app.message = e.message; app.back() }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(task.title, { app.back() })
        VideoBox(uri, Modifier.weight(1f).fillMaxWidth(), onPosition = { at = it }, seekTo = seek)
        val v = info ?: return@Column
        Column(Modifier.fillMaxWidth().background(Tone.bench).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val from = range.start.toLong()
            val to = range.endInclusive.toLong()
            if (task != Task.COMPRESS && task != Task.FRAMES) {
                RangeSlider(
                    range,
                    { r ->
                        seek = (if (r.start != range.start) r.start else r.endInclusive).toLong()
                        range = r.start..max(r.endInclusive, r.start + 100)
                    },
                    valueRange = 0f..v.durationMs.toFloat(), colors = SliderDefaults.colors(inactiveTrackColor = Tone.line),
                )
                Text("${clock(from, true)} to ${clock(to, true)}, ${clock(to - from, true)} long", style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted)
            }
            val options = ExportOptions(side, quality)
            val shortest = min(v.width, v.height)
            val target = min(side, shortest)
            val long = (max(v.width, v.height).toLong() * target / shortest).toInt()
            val bitrate = min(Exporter.bitrate(target, long, v.frameRate, options), max(300_000, (v.bitrate * 0.9f).toInt()))
            when (task) {
                Task.COMPRESS -> {
                    Options { listOf(240, 360, 480, 720, 1080, 1440, 2160).filter { it <= shortest || it == 240 }.forEach { s -> Choice("${s}p", side == s) { side = s } } }
                    Options { Quality.entries.forEach { q -> Choice(q.label, quality == q) { quality = q } } }
                    val before = v.bitrate / 8L * v.durationMs / 1000
                    val after = (bitrate + 128_000L) / 8 * v.durationMs / 1000
                    Text("${fileSize(before)} now, about ${fileSize(after)} after", style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted)
                }
                Task.GIF -> {
                    Options { listOf(240, 320, 480, 640, 800).forEach { w -> Choice("$w px wide", gifWidth == w) { gifWidth = w } } }
                    Options { listOf(6, 8, 12, 15, 20, 25).forEach { f -> Choice("$f frames/s", fps == f) { fps = f } } }
                    if (to - from > 25_000) Text("GIFs longer than 25 seconds get very large. Choose a shorter part.", style = MaterialTheme.typography.bodyMedium, color = Tone.alert)
                }
                Task.TRIM -> Text("Cuts without re-encoding wherever it can, so quality stays the same.", style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
                Task.REVERSE -> Text("The reversed video has no sound. You can add music in the editor.", style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
                Task.SOUND -> Text(if (v.hasAudio) "Saves the sound as an M4A file." else "This video has no sound.", style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
                Task.FRAMES -> Text("Pause on the moment you want, at ${clock(at, true)} now.", style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted)
            }
            Button(
                {
                    app.start(task.title) { p ->
                        when (task) {
                            Task.TRIM -> Finished(Gallery.save(context, QuickTools.trim(context, uri, from, to, v.hasAudio, p), Gallery.Kind.VIDEO, "Trim"), Gallery.Kind.VIDEO)
                            Task.COMPRESS -> Finished(Gallery.save(context, QuickTools.compress(context, uri, side, bitrate, p), Gallery.Kind.VIDEO, "Small"), Gallery.Kind.VIDEO)
                            Task.SOUND -> Finished(Gallery.save(context, QuickTools.extractSound(context, uri, from, to, p), Gallery.Kind.AUDIO, "Sound"), Gallery.Kind.AUDIO)
                            Task.GIF -> Finished(Gallery.save(context, QuickTools.gif(context, uri, from, to, gifWidth, fps, p), Gallery.Kind.GIF, "Gif"), Gallery.Kind.GIF)
                            Task.REVERSE -> Finished(Gallery.save(context, Reverser.run(context, uri, from, to, p), Gallery.Kind.VIDEO, "Reverse"), Gallery.Kind.VIDEO)
                            Task.FRAMES -> {
                                val b = withContext(Dispatchers.IO) { MediaProbe.frame(context, uri, at) } ?: error("That frame couldn't be read.")
                                Finished(QuickTools.saveBitmap(context, b, "Frame"), Gallery.Kind.IMAGE)
                            }
                        }
                    }
                },
                Modifier.fillMaxWidth().height(52.dp), enabled = (task != Task.SOUND || v.hasAudio) && (task != Task.GIF || to - from <= 25_000),
            ) { Text(task.action) }
        }
    }
}

@Composable
private fun Options(content: @Composable () -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
