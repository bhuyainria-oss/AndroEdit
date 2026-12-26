package com.androedit.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import com.androedit.media.MotionTools
import com.androedit.media.RegionRemover
import com.androedit.media.VideoInfo
import com.androedit.model.CoverKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

private val KINDS = listOf("Logo or text", "Object", "Moving object")

/** One thing to take out: what was painted, what sort of thing it is, and when it is there. */
private class Spot(length: Long) {
    val strokes = MaskStrokes()
    var kind by mutableIntStateOf(0)
    var from by mutableLongStateOf(0L)
    var to by mutableLongStateOf(length)
    var paintedAt = 0L
}

/** The box around everything white in a mask, as fractions, measured to its centre. */
private fun boundsOf(mask: Bitmap): CoverKey? {
    val s = Bitmap.createScaledBitmap(mask, 200, 200, true)
    val px = IntArray(40_000).also { s.getPixels(it, 0, 200, 0, 0, 200, 200) }
    val on = px.indices.filter { px[it] ushr 24 > 100 }
    if (on.isEmpty()) return null
    val l = on.minOf { it % 200 }; val r = on.maxOf { it % 200 } + 1
    val t = on.first() / 200; val b = on.last() / 200 + 1
    return CoverKey(0, (l + r) / 400f, (t + b) / 400f, (r - l) / 200f, (b - t) / 200f)
}

/** Learns about every mark. The slow part, so its result is kept for as long as nothing is repainted. */
private suspend fun learn(context: android.content.Context, uri: Uri, info: VideoInfo, spots: List<Spot>, onProgress: (Float) -> Unit): RegionRemover.Study {
    val used = spots.filter { it.strokes.hasArea }
    val k = min(1f, 1920f / max(info.width, info.height))
    val w = max(1, (info.width * k).toInt())
    val h = max(1, (info.height * k).toInt())
    val moving = used.count { it.kind == 2 }
    val share = if (moving == 0) 0f else 0.6f
    var done = 0
    val marks = used.map { s ->
        val mask = withContext(Dispatchers.Default) { drawMask(s.strokes.list.toList(), w, h) }
        val to = if (s.to >= info.durationMs - 40) RegionRemover.FOREVER else s.to
        val path = if (s.kind != 2) emptyList() else {
            val box = boundsOf(mask) ?: throw java.io.IOException("Paint over the object first.")
            MotionTools.followIn(context, uri, box, s.paintedAt, s.from..min(s.to, info.durationMs)) { onProgress(share * (done + it) / moving) }.also { done++ }
        }
        RegionRemover.Mark(mask, s.from, to, s.kind != 0, path, s.paintedAt)
    }
    return RegionRemover.study(context, uri, marks) { onProgress(share + it * (1 - share)) }
}

@Composable
fun CleanScreen(app: AppModel, screen: Screen.Clean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    val length = max(1L, info?.durationMs ?: 1L)
    val spots = remember { mutableStateListOf<Spot>() }
    var chosen by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(MaskTool.BRUSH) }
    var brush by remember { mutableFloatStateOf(0.06f) }
    var at by remember { mutableLongStateOf(-1L) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var dark by remember { mutableStateOf(false) }
    var fast by remember { mutableStateOf(false) }

    var study by remember { mutableStateOf<RegionRemover.Study?>(null) }
    var result by remember { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    val busy = work?.isActive == true

    /** What was learnt no longer fits what is painted. */
    fun forget() { study?.let(app::free); study = null; result = null }
    DisposableEffect(Unit) { onDispose { study?.let(app::free) } }

    LaunchedEffect(screen.uri) {
        MediaProbe.keepAccess(context, screen.uri)
        try {
            val i = withContext(Dispatchers.IO) { MediaProbe.video(context, screen.uri) }
            info = i
            spots += Spot(i.durationMs)
            val first = RegionRemover.firstPicture(context, screen.uri, i.durationMs)
            if (first == null) { app.message = "No frame of this video could be read."; app.back() } else { at = first.first; picture = first.second; dark = RegionRemover.isBlank(first.second) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { app.message = e.message; app.back() }
    }
    LaunchedEffect(at) {
        if (at < 0) return@LaunchedEffect
        delay(90)
        val s = study
        try {
            if (result != null && s != null) result = s.preview(at) ?: result
            else withContext(Dispatchers.IO) { MediaProbe.frame(context, screen.uri, at, maxSide = 1600) }?.let { picture = it; dark = RegionRemover.isBlank(it) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("AndroEdit", "Frame at $at", e) } catch (e: OutOfMemoryError) { app.message = "The phone ran out of memory. Try a smaller area." }
    }

    fun preview() {
        val i = info ?: return
        progress = 0f
        work = scope.launch {
            try {
                val s = study ?: learn(context, screen.uri, i, spots.toList()) { p -> scope.launch { progress = p } }.also { study = it }
                result = s.preview(at) ?: error("That frame couldn't be read.")
            } catch (e: CancellationException) { throw e
            } catch (e: OutOfMemoryError) { app.message = "The phone ran out of memory. Try a smaller area."
            } catch (e: Exception) { app.message = e.message ?: "The preview didn't work." }
        }
    }
    fun remove() {
        val i = info ?: return
        val ready = study
        study = null
        val list = spots.toList()
        val quick = fast
        app.start("Cleaning the video") { p ->
            val share = if (ready == null) 0.2f else 0f
            val r = (ready ?: learn(context, screen.uri, i, list) { p(it * share) }).use { s -> RegionRemover.video(s, quick) { p(share + it * (1 - share)) } }
            val note = if (r.lostSound) "The original sound couldn't be copied across." else null
            if (screen.clipId != null) {
                app.replacement = screen.clipId to Uri.fromFile(keep(context.filesDir, r.file))
                app.message = note ?: "The clip in your project is now the cleaned one."
                app.back()
                null
            } else Finished(Gallery.save(context, r.file, Gallery.Kind.VIDEO, "Clean"), Gallery.Kind.VIDEO, note)
        }
        result = null
    }
    BackHandler(result != null || busy) { if (busy) work?.cancel() else result = null }

    val spot = spots.getOrNull(chosen)
    val ready = spots.any { it.strokes.hasArea } && !busy
    Column(Modifier.fillMaxSize()) {
        StudioBar(if (result != null) "Preview" else "Clean up", { if (result != null) result = null else app.back() }) {
            if (result == null && spot != null) UndoRedo(spot.strokes.also { s -> LaunchedEffect(s.list.size) { if (study != null) forget() } }, !busy)
        }
        val p = picture
        val r = result
        Box(Modifier.weight(1f).fillMaxWidth().background(Tone.ink)) {
            when {
                r != null -> CompareStage(r.first, r.second, Modifier.fillMaxSize())
                p == null || spot == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> MaskPad(
                    p, spot.strokes.list, tool, brush, Modifier.fillMaxSize(),
                    hint = when {
                        dark -> "This frame is dark. Slide the strip to another one."
                        spot.strokes.canUndo -> null
                        spot.kind == 0 -> "Paint roughly over the logo. Two fingers zoom."
                        else -> "Paint over all of it, with a small edge."
                    },
                    onBrush = { brush = it },
                ) { if (!spot.strokes.hasArea) spot.paintedAt = at; spot.strokes.add(it) }
            }
            if (busy) Column(
                Modifier.fillMaxSize().background(Tone.ink.copy(alpha = 0.7f)).clickable(enabled = false) {}, Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator({ progress.coerceIn(0.02f, 1f) }, Modifier.size(54.dp), trackColor = Tone.line)
                Text(if (progress < 1) "Studying the video" else "Filling this frame", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleSmall)
                MainButton("Cancel", Modifier.padding(top = 14.dp).height(44.dp), quiet = true) { work?.cancel() }
            }
        }
        Desk {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(clock(max(0, at), true), style = MaterialTheme.typography.labelMedium.tabular)
                val whole = spot == null || (spot.from == 0L && spot.to >= length)
                Text(
                    if (result != null) result?.let { study?.let(::finding) }.orEmpty() else if (whole) "Whole video" else "From ${clock(spot!!.from, true)} to ${clock(spot.to, true)}",
                    Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted, textAlign = TextAlign.Center, maxLines = 1,
                )
                Text(clock(length), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
            }
            Filmstrip(
                screen.uri.toString(), length, max(0, at), range = if (result == null && spot != null) spot.from..min(spot.to, length) else null,
                onRange = { q, t -> if (spot != null && !busy) { spot.from = q.first; spot.to = q.last; at = t; forget() } },
            ) { if (!busy) at = it }
            if (result == null) {
                Segments(KINDS, spot?.kind ?: 0, Modifier.fillMaxWidth()) { k -> if (spot != null && !busy && spot.kind != k) { spot.kind = k; forget() } }
                MaskDock(tool, !busy) { tool = it }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (spots.size > 1) spots.forEachIndexed { i, s ->
                        Row(
                            Modifier.height(34.dp).clip(CircleShape).border(1.5.dp, if (i == chosen) Tone.pencil else Tone.line, CircleShape).clickable { chosen = i }.padding(start = 14.dp, end = if (i == chosen) 0.dp else 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Mark ${i + 1}", style = MaterialTheme.typography.labelMedium)
                            if (i == chosen) Box(Modifier.size(34.dp).clip(CircleShape).clickable(enabled = !busy) { spots.remove(s); chosen = max(0, i - 1); forget() }.semantics { contentDescription = "Remove mark ${i + 1}" }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)) }
                        }
                    }
                    if (spot?.strokes?.hasArea == true && spots.size < 6) Row(
                        Modifier.height(34.dp).clip(CircleShape).background(Tone.raised).clickable(enabled = !busy) { spots += Spot(length); chosen = spots.lastIndex }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) { Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)); Text("Another mark", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium) }
                    Choice("Best quality", !fast) { fast = false }
                    Choice("Faster", fast) { fast = true }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (result == null) MainButton("Preview", Modifier.weight(1f), enabled = ready && at >= 0, quiet = true) { preview() }
                else MainButton("Keep painting", Modifier.weight(1f), quiet = true) { result = null }
                MainButton("Remove it", Modifier.weight(1.3f), enabled = ready) { remove() }
            }
            Text("Only use this on videos you made or have permission to edit.", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, color = Tone.muted, textAlign = TextAlign.Center)
        }
    }
}

private fun finding(s: RegionRemover.Study): String {
    val (exact, all) = s.exact
    return when {
        exact == 0 -> "Filling the painted area"
        s.seeThrough -> "See-through mark found"
        exact == all -> "Exact shape found"
        else -> "Exact shape found for $exact of $all"
    }
}
