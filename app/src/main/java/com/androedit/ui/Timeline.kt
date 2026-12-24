package com.androedit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.androedit.model.Clip
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Project
import com.androedit.model.Sound
import com.androedit.model.Transition
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Puts items that overlap in time on separate rows. */
fun <T> lanes(items: List<T>, start: (T) -> Long, end: (T) -> Long): List<List<T>> {
    val rows = mutableListOf<MutableList<T>>()
    for (i in items.sortedBy(start)) {
        val row = rows.firstOrNull { end(it.last()) <= start(i) }
        if (row != null) row += i else rows += mutableListOf(i)
    }
    return rows
}

@Composable
fun Timeline(model: EditorModel, onAddClip: () -> Unit, modifier: Modifier = Modifier) {
    val project = model.project
    val density = LocalDensity.current
    var dpPerSecond by remember { mutableFloatStateOf(64f) }
    val pxPerMs = with(density) { dpPerSecond.dp.toPx() } / 1000f
    val scale by rememberUpdatedState(pxPerMs)
    val scroll = rememberScrollState()
    var byHand by remember { mutableStateOf(false) }

    LaunchedEffect(scroll) {
        scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) { byHand = true; model.pause() } }
    }
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.value to scroll.isScrollInProgress }.collect { (v, moving) ->
            if (byHand) {
                model.seek((v / scale).roundToLong())
                if (!moving) byHand = false
            }
        }
    }
    LaunchedEffect(model.positionMs, pxPerMs, scroll.maxValue) {
        if (!byHand) scroll.scrollTo((model.positionMs * pxPerMs).roundToInt())
    }

    BoxWithConstraints(
        modifier.background(Tone.ink).pointerInput(Unit) {
            // Pinch to zoom, without taking single-finger drags from the scroller.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.count { it.pressed } > 1) {
                        dpPerSecond = (dpPerSecond * e.calculateZoom()).coerceIn(8f, 320f)
                        e.changes.forEach { it.consume() }
                    }
                } while (e.changes.any { it.pressed })
            }
        },
    ) {
        val half = maxWidth / 2
        val total = with(density) { (project.durationMs * pxPerMs).toDp() }
        Column(Modifier.fillMaxSize().horizontalScroll(scroll).padding(horizontal = half)) {
            Ruler(project.durationMs, dpPerSecond, total)
            Row(Modifier.height(58.dp), verticalAlignment = Alignment.CenterVertically) {
                project.clips.forEachIndexed { i, c ->
                    ClipBar(model, c, pxPerMs, (model.pick as? Pick.OfClip)?.id == c.id)
                    if (i < project.clips.lastIndex) Joint(c.transition) { model.pick = Pick.OfClip(c.id); model.panel = Panel.TRANSITION }
                }
                Box(
                    Modifier.floating(48.dp).offset(x = 14.dp).clip(MaterialTheme.shapes.medium).background(Tone.paper).clickable(onClick = onAddClip)
                        .semantics { contentDescription = "Add a clip" },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Add, null, tint = Tone.ink) }
            }
            Column(Modifier.width(max(total.value, 1f).dp).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in lanes(project.layers, { it.startMs }, { it.endMs })) {
                    Box(Modifier.fillMaxWidth().height(28.dp)) { row.forEach { LayerBar(model, it, pxPerMs) } }
                }
                for (row in lanes(project.sounds, { it.atMs }, { if (it.loop) project.durationMs else it.atMs + it.durationMs })) {
                    Box(Modifier.fillMaxWidth().height(34.dp)) { row.forEach { SoundBar(model, it, pxPerMs) } }
                }
            }
        }
        Playhead(Modifier.align(Alignment.TopCenter))
    }
}

/** A fixed size that takes no room in its row. */
private fun Modifier.floating(size: Dp) = layout { measurable, _ ->
    val px = size.roundToPx()
    val placed = measurable.measure(Constraints.fixed(px, px))
    layout(0, px) { placed.place(0, 0) }
}

@Composable
private fun Playhead(modifier: Modifier) {
    Canvas(modifier.width(16.dp).fillMaxHeight()) {
        val x = size.width / 2
        drawLine(Tone.pencil, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        drawRoundRect(Tone.pencil, Offset(x - 5.dp.toPx(), 0f), Size(10.dp.toPx(), 12.dp.toPx()), CornerRadius(3.dp.toPx()))
    }
}

@Composable
private fun Ruler(totalMs: Long, dpPerSecond: Float, width: Dp) {
    // Labels stay at least 60dp apart at every zoom level.
    val step = listOf(500L, 1000L, 2000L, 5000L, 10_000L, 15_000L, 30_000L, 60_000L, 300_000L).first { it * dpPerSecond / 1000f >= 60f || it == 300_000L }
    Box(Modifier.width(width).height(24.dp)) {
        var t = 0L
        while (t <= totalMs) {
            Text(
                clock(t, tenths = step < 1000), Modifier.offset(x = (t * dpPerSecond / 1000f).dp).padding(top = 5.dp),
                style = MaterialTheme.typography.labelSmall.tabular, color = Tone.muted, maxLines = 1, softWrap = false,
            )
            t += step
        }
    }
}

@Composable
private fun Joint(transition: Transition, onClick: () -> Unit) {
    Box(
        Modifier.zIndex(1f).floating(48.dp).offset(x = (-24).dp).semantics { contentDescription = "Transition: ${transition.label}" }.clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(if (transition == Transition.NONE) Tone.paper else Tone.pencil), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Link, null, Modifier.size(14.dp), tint = Tone.ink)
        }
    }
}

@Composable
private fun ClipBar(model: EditorModel, clip: Clip, pxPerMs: Float, selected: Boolean) {
    val density = LocalDensity.current
    val width = with(density) { (clip.durationMs * pxPerMs).toDp() }
    Box(
        Modifier.width(width).height(56.dp).padding(horizontal = 0.5.dp).clip(RoundedCornerShape(6.dp)).background(Tone.raised)
            .clickable { model.pick = if (selected) null else Pick.OfClip(clip.id); model.panel = null }
            .then(if (selected) Modifier.border(2.dp, Tone.pencil, RoundedCornerShape(6.dp)) else Modifier),
    ) {
        val tile = 56.dp
        val count = (width / tile).toInt().coerceIn(0, 60) + 1
        val each = width / count
        Row(Modifier.fillMaxSize()) {
            repeat(count) { i ->
                // Times are rounded so that trimming reuses frames already loaded.
                val at = clip.startMs + clip.sourceSpanMs * (2 * i + 1) / (2 * count)
                Thumb(clip.uri, if (clip.isImage) 0 else at / 1000 * 1000, Modifier.width(each).fillMaxHeight(), clip.isImage)
            }
        }
        val tags = listOfNotNull(
            if (clip.speed != 1f) "%.2gx".format(clip.speed) else null,
            if (clip.hasAudio && clip.volume <= 0f) "Muted" else null,
        )
        if (tags.isNotEmpty()) Text(
            tags.joinToString(" · "), Modifier.align(Alignment.BottomStart).padding(5.dp).background(Color(0xB3000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelSmall, maxLines = 1,
        )
        if (selected) {
            val current by rememberUpdatedState(clip)
            Handle(Modifier.align(Alignment.CenterStart), "Trim start") { dx ->
                val by = (dx / pxPerMs * if (current.isImage) 1f else current.speed).roundToLong()
                model.clipEdit("trim") { c ->
                    if (c.isImage) c.copy(endMs = (c.endMs - by).coerceIn(Project.MIN_CLIP_MS, c.sourceMs))
                    else c.copy(startMs = (c.startMs + by).coerceIn(0, max(0, c.endMs - Project.MIN_CLIP_MS)))
                }
            }
            Handle(Modifier.align(Alignment.CenterEnd), "Trim end") { dx ->
                val by = (dx / pxPerMs * if (current.isImage) 1f else current.speed).roundToLong()
                model.clipEdit("trim") { c -> c.copy(endMs = (c.endMs + by).coerceIn(c.startMs + Project.MIN_CLIP_MS, c.sourceMs)) }
            }
        }
    }
}

@Composable
private fun Handle(modifier: Modifier, label: String, onDrag: (Float) -> Unit) {
    val drag by rememberUpdatedState(onDrag)
    Box(
        modifier.width(20.dp).fillMaxHeight().background(Tone.pencil).semantics { contentDescription = label }
            .pointerInput(Unit) { detectHorizontalDragGestures { change, dx -> change.consume(); drag(dx) } },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(2.dp).height(16.dp).background(Tone.onPencil)) }
}

@Composable
private fun LayerBar(model: EditorModel, layer: Layer, pxPerMs: Float) {
    val selected = (model.pick as? Pick.OfLayer)?.id == layer.id
    val tone = if (layer.kind == LayerKind.COVER) Tone.cover else Tone.words
    val label = when (layer.kind) {
        LayerKind.COVER -> if (layer.keys.isEmpty()) "Cover" else "Face cover"
        LayerKind.IMAGE -> "Picture"
        else -> layer.text.replace('\n', ' ')
    }
    Bar(
        layer.startMs, layer.endMs - layer.startMs, pxPerMs, tone, selected, label,
        onPick = { model.pick = if (selected) null else Pick.OfLayer(layer.id); model.panel = null },
        onMove = { by ->
            model.layerEdit("slide") {
                val span = it.endMs - it.startMs
                val s = (it.startMs + by).coerceIn(0, max(0, model.project.durationMs - span))
                val moved = s - it.startMs
                it.copy(startMs = s, endMs = s + span, keys = it.keys.map { k -> k.copy(atMs = k.atMs + moved) })
            }
        },
        onStart = { by -> model.layerEdit("edge") { it.copy(startMs = (it.startMs + by).coerceIn(0, it.endMs - 200)) } },
        onEnd = { by -> model.layerEdit("edge") { it.copy(endMs = (it.endMs + by).coerceIn(it.startMs + 200, max(it.startMs + 200, model.project.durationMs))) } },
    )
}

@Composable
private fun SoundBar(model: EditorModel, sound: Sound, pxPerMs: Float) {
    val selected = (model.pick as? Pick.OfSound)?.id == sound.id
    LaunchedEffect(sound.uri) { model.loadPeaks(sound) }
    val peaks = model.peaks[sound.uri]
    val room = max(1L, model.project.durationMs - sound.atMs)
    Bar(
        sound.atMs, if (sound.loop) room else min(room, sound.durationMs), pxPerMs, Tone.sound, selected, sound.name,
        onPick = { model.pick = if (selected) null else Pick.OfSound(sound.id); model.panel = null },
        onMove = { by -> model.soundEdit("slide") { it.copy(atMs = (it.atMs + by).coerceIn(0, max(0, model.project.durationMs - 500))) } },
        onStart = { by ->
            model.soundEdit("edge") {
                val s = (it.startMs + by).coerceIn(0, it.endMs - 200)
                it.copy(startMs = s, atMs = max(0, it.atMs + s - it.startMs))
            }
        },
        onEnd = { by -> model.soundEdit("edge") { it.copy(endMs = (it.endMs + by).coerceIn(it.startMs + 200, it.sourceMs)) } },
    ) {
        if (peaks != null && peaks.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
            val step = 3.dp.toPx()
            var x = 0f
            while (x < size.width) {
                val ms = sound.startMs + (x / pxPerMs).toLong() % max(1, sound.durationMs)
                val v = peaks[(ms * peaks.size / max(1, sound.sourceMs)).toInt().coerceIn(0, peaks.lastIndex)]
                val h = max(1f, v * size.height * 0.8f)
                drawLine(Tone.ink.copy(alpha = 0.35f), Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), 1.5.dp.toPx())
                x += step
            }
        }
    }
}

@Composable
private fun Bar(
    startMs: Long, spanMs: Long, pxPerMs: Float, tone: Color, selected: Boolean, label: String,
    onPick: () -> Unit, onMove: (Long) -> Unit, onStart: (Long) -> Unit, onEnd: (Long) -> Unit, background: @Composable () -> Unit = {},
) {
    val density = LocalDensity.current
    val move by rememberUpdatedState(onMove)
    val perMs by rememberUpdatedState(pxPerMs)
    Box(
        Modifier.offset(x = with(density) { (startMs * pxPerMs).toDp() }).width(with(density) { (spanMs * pxPerMs).toDp() }.coerceAtLeast(6.dp)).fillMaxHeight()
            .clip(RoundedCornerShape(5.dp)).background(tone).clickable(onClick = onPick)
            .then(
                if (!selected) Modifier else Modifier.border(2.dp, Tone.paper, RoundedCornerShape(5.dp))
                    .pointerInput(Unit) { detectHorizontalDragGestures { c, dx -> c.consume(); move((dx / perMs).roundToLong()) } },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        background()
        Text(label, Modifier.padding(horizontal = if (selected) 24.dp else 8.dp), style = MaterialTheme.typography.labelMedium, color = Tone.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selected) {
            Handle(Modifier.align(Alignment.CenterStart), "Move start") { onStart((it / perMs).roundToLong()) }
            Handle(Modifier.align(Alignment.CenterEnd), "Move end") { onEnd((it / perMs).roundToLong()) }
        }
    }
}
