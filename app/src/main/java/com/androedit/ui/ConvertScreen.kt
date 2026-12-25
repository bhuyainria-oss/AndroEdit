package com.androedit.ui

import android.net.Uri
import com.androedit.model.Clip
import com.androedit.model.Project
import com.androedit.model.keptParts
import com.androedit.model.newId
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.androedit.media.ExportOptions
import com.androedit.media.Exporter
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import com.androedit.media.Quality
import com.androedit.media.QuickTools
import com.androedit.media.Reverser
import com.androedit.media.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

@Composable
fun ConvertScreen(app: AppModel, screen: Screen.Convert) {
    val context = LocalContext.current.applicationContext
    val uri = screen.uri
    val task = screen.task
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var range by remember { mutableStateOf(0L..1L) }
    var side by remember { mutableStateOf(720) }
    var quality by remember { mutableStateOf(Quality.BALANCED) }
    var gifWidth by remember { mutableStateOf(480) }
    var fps by remember { mutableStateOf(12) }
    val play = rememberPlayback(uri)
    val cuts = task != Task.COMPRESS && task != Task.FRAMES
    if (task == Task.TRIM) { QuickTrim(app, uri); return }

    LaunchedEffect(uri) {
        try {
            val i = withContext(Dispatchers.IO) { MediaProbe.video(context, uri) }
            info = i
            range = 0L..(if (task == Task.GIF) min(i.durationMs, 5000L) else i.durationMs)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { app.message = e.message; app.back() }
    }
    // Only the chosen part plays, so what you hear and see is what you get.
    LaunchedEffect(play.position, range) { if (cuts && info != null && play.playing && play.position >= range.last) play.seek(range.first) }

    Column(Modifier.fillMaxSize()) {
        StudioBar(task.title, { app.back() })
        PlayStage(play, Modifier.weight(1f).fillMaxWidth()) { if (cuts && (play.position < range.first || play.position >= range.last - 60)) play.seek(range.first) }
        val v = info ?: return@Column
        val from = range.first
        val to = range.last
        val shortest = min(v.width, v.height)
        val target = min(side, shortest)
        val long = (max(v.width, v.height).toLong() * target / shortest).toInt()
        val bitrate = min(Exporter.bitrate(target, long, v.frameRate, ExportOptions(side, quality)), max(300_000, (v.bitrate * 0.9f).toInt()))
        val tooLong = task == Task.GIF && to - from > 25_000
        Desk {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (cuts) clock(from, true) else clock(play.position, true), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium.tabular, color = if (cuts) Tone.muted else Tone.paper)
                if (cuts) Text(clock(to - from, true), style = MaterialTheme.typography.titleMedium.tabular)
                Text(if (cuts) clock(to, true) else clock(v.durationMs, true), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted, textAlign = TextAlign.End)
            }
            Filmstrip(uri.toString(), v.durationMs, play.position, range = if (cuts) range else null, onRange = { r, t -> range = r; play.seek(t) }) { play.seek(it) }
            when (task) {
                Task.COMPRESS -> {
                    val before = v.bitrate / 8L * v.durationMs / 1000
                    val after = (bitrate + 128_000L) / 8 * v.durationMs / 1000
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Tone.raised).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Size("Now", fileSize(before), Modifier.weight(1f))
                        Size("After", "about ${fileSize(after)}", Modifier.weight(1.3f))
                        Text("${((after - before) * 100 / max(1, before)).coerceAtMost(0)}%", style = MaterialTheme.typography.headlineSmall.tabular, color = Tone.sound)
                    }
                    Options { listOf(240, 360, 480, 720, 1080, 1440, 2160).filter { it <= shortest || it == 240 }.forEach { s -> Choice("${s}p", side == s) { side = s } } }
                    Segments(Quality.entries.map { it.label }, quality.ordinal, Modifier.fillMaxWidth()) { quality = Quality.entries[it] }
                }
                Task.GIF -> {
                    Options { listOf(240, 320, 480, 640, 800).forEach { w -> Choice("$w px wide", gifWidth == w) { gifWidth = w } } }
                    Options { listOf(6, 8, 12, 15, 20, 25).forEach { f -> Choice("$f frames/s", fps == f) { fps = f } } }
                    if (tooLong) Text("GIFs longer than 25 seconds get very large. Choose a shorter part.", style = MaterialTheme.typography.labelMedium, color = Tone.alert)
                }
                Task.FRAMES -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    val step = (1000 / v.frameRate.coerceIn(10f, 120f)).toLong().coerceAtLeast(8)
                    IconButton({ play.seek((play.position - step).coerceAtLeast(0)) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "One frame back") }
                    Text("Step one frame", style = MaterialTheme.typography.labelMedium, color = Tone.muted)
                    IconButton({ play.seek((play.position + step).coerceAtMost(v.durationMs)) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "One frame on") }
                }
                else -> Text(
                    when { task == Task.REVERSE -> "The reversed video has no sound"; v.hasAudio -> "Saved as an M4A file"; else -> "This video has no sound" },
                    Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium, color = Tone.muted, textAlign = TextAlign.Center,
                )
            }
            MainButton(task.action, Modifier.fillMaxWidth(), enabled = (task != Task.SOUND || v.hasAudio) && !tooLong) {
                val at = play.position
                play.player.pause()
                app.start(task.title) { p ->
                    when (task) {
                        Task.TRIM -> null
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
            }
        }
    }
}

/** Keeps a part of a video, or takes one out, at its original quality. */
@Composable
private fun QuickTrim(app: AppModel, uri: Uri) {
    val context = LocalContext.current.applicationContext
    var clip by remember { mutableStateOf<Clip?>(null) }
    val play = rememberPlayback(uri)
    LaunchedEffect(uri) { try { clip = MediaProbe.clip(context, uri) } catch (e: CancellationException) { throw e } catch (e: Exception) { app.message = e.message; app.back() } }
    Column(Modifier.fillMaxSize()) {
        StudioBar(Task.TRIM.title, { app.back() })
        val c = clip
        val s = remember(c) { c?.let { TrimState(it.sourceMs, it.fps) } }
        PlayStage(play, Modifier.weight(1f).fillMaxWidth(), button = false) { if (s != null && !s.takeOut && (play.position < s.from || play.position >= s.to - 60)) play.seek(s.from) }
        if (c == null || s == null) return@Column
        TrimDesk(uri.toString(), s, play) {
            val parts = keptParts(s.length, s.from, s.to, s.takeOut)
            MainButton(if (s.takeOut) "Cut out" else "Trim", Modifier.fillMaxWidth(), enabled = parts.isNotEmpty()) {
                play.player.pause()
                app.start("Trimming the video") { p ->
                    val cut = Project(name = "Trim", clips = parts.map { r -> c.copy(id = newId(), startMs = r.first, endMs = r.last) })
                    val done = Exporter.export(context, cut, ExportOptions(shortSide = 0), p)
                    Finished(Gallery.save(context, done.file, Gallery.Kind.VIDEO, "Trim"), Gallery.Kind.VIDEO, done.note)
                }
            }
            Text("Keeps the original quality", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium, color = Tone.muted, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Size(name: String, value: String, modifier: Modifier) = Column(modifier) {
    Text(name, style = MaterialTheme.typography.labelSmall, color = Tone.muted)
    Text(value, style = MaterialTheme.typography.titleSmall.tabular, maxLines = 1)
}

@Composable
private fun Options(content: @Composable () -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
