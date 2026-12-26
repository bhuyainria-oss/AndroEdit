package com.androedit.ui

import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.key
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.androedit.model.Looks
import com.androedit.model.VideoFx
import com.androedit.model.Sound
import com.androedit.model.Transition
import com.androedit.model.dropIndex
import kotlin.math.floor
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
    // Followed from outside the layout, so that the bars aren't built again for every step of the playhead.
    LaunchedEffect(scroll) {
        snapshotFlow { Triple(model.positionMs, scale, scroll.maxValue) }.collect { (ms, k, _) -> if (!byHand && !model.playing) scroll.dispatchRawDelta(ms * k - scroll.value) }
    }
    // While playing it moves with every frame the screen shows.
    LaunchedEffect(model.playing) {
        while (model.playing) withFrameNanos { if (!byHand) scroll.dispatchRawDelta(model.nowMs() * scale - scroll.value) }
    }

    val haptic = LocalHapticFeedback.current
    LaunchedEffect(model.snapLine) { if (model.snapLine != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    var holding by remember { mutableIntStateOf(-1) }
    var dropAt by remember { mutableIntStateOf(0) }
    var finger by remember { mutableFloatStateOf(0f) }
    val live by rememberUpdatedState(project)

    BoxWithConstraints(
        modifier.background(Tone.ink).pointerInput(Unit) {
            // Press and hold a clip to pick it up. This listens before the scroller does, so the two don't fight.
            val rowTop = 24.dp.toPx()
            val rowEnd = rowTop + 58.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.position.y !in rowTop..rowEnd || live.clips.size < 2) return@awaitEachGesture
                val at = (scroll.value + down.position.x - size.width / 2f) / scale
                if (at < 0 || at >= live.durationMs) return@awaitEachGesture
                // Holding a trim handle still is not picking the clip up.
                (model.pick as? Pick.OfClip)?.let { pick ->
                    val i = live.clips.indexOfFirst { it.id == pick.id }
                    val from = live.clipStart(i.coerceAtLeast(0)) * scale
                    val to = from + (live.clips.getOrNull(i)?.durationMs ?: 0) * scale
                    val x = at * scale
                    val grip = 22.dp.toPx()
                    if (i >= 0 && (x in from..from + grip || x in to - grip..to)) return@awaitEachGesture
                }
                val stayed = try {
                    withTimeout(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            val c = e.changes.firstOrNull { it.id == down.id }
                            if (c == null || !c.pressed || e.changes.size > 1 || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                        }
                    }
                    false
                } catch (e: PointerEventTimeoutCancellationException) { true }
                if (!stayed || live.clips.size < 2) return@awaitEachGesture
                model.pause()
                holding = live.clipIndexAt(at.toLong())
                dropAt = holding
                finger = down.position.x
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val tile = minOf(56.dp.toPx(), size.width.toFloat() / live.clips.size)
                val left = (size.width - tile * live.clips.size) / 2
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    e.changes.forEach { it.consume() }
                    if (!c.pressed) break
                    finger = c.position.x
                    val next = dropIndex(List(live.clips.size) { tile }, finger - left).coerceIn(0, live.clips.lastIndex)
                    if (next != dropAt) { dropAt = next; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                }
                if (holding != dropAt) model.reorder(holding, dropAt)
                holding = -1
            }
        }.pointerInput(Unit) {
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
        val starts = remember(project.clips) { var t = 0L; project.clips.map { c -> t.also { t += c.durationMs } } }
        val total = with(density) { (project.durationMs * pxPerMs).toDp() }
        Column(Modifier.fillMaxSize().horizontalScroll(scroll).padding(horizontal = half)) {
            Ruler(project.durationMs, dpPerSecond, total, scroll)
            Row(Modifier.height(58.dp).alpha(if (holding >= 0) 0f else 1f), verticalAlignment = Alignment.CenterVertically) {
                if (project.clips.any { it.hasAudio }) MuteAll(model)
                project.clips.forEachIndexed { i, c ->
                    ClipBar(model, c, pxPerMs, (model.pick as? Pick.OfClip)?.id == c.id, starts[i], scroll)
                    if (i < project.clips.lastIndex) Joint(c.transition) { model.pick = Pick.OfClip(c.id); model.panel = Panel.TRANSITION }
                }
            }
            Column(Modifier.width(max(total.value, 1f).dp).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in remember(project.layers) { lanes(project.layers, { it.startMs }, { it.endMs }) }) {
                    Box(Modifier.fillMaxWidth().height(30.dp)) { row.forEach { LayerBar(model, it, pxPerMs) } }
                }
                for (row in remember(project.sounds, project.durationMs) { lanes(project.sounds, { it.atMs }, { if (it.loop) project.durationMs else it.atMs + it.durationMs }) }) {
                    Box(Modifier.fillMaxWidth().height(34.dp)) { row.forEach { SoundBar(model, it, pxPerMs) } }
                }
            }
        }
        model.snapLine?.let { ms -> Canvas(Modifier.fillMaxSize()) { val x = size.width / 2 - scroll.value + ms * pxPerMs; drawLine(Tone.paper, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx()) } }
        Playhead(Modifier.align(Alignment.TopCenter))
        // Always within reach, wherever the timeline is.
        Box(
            Modifier.align(Alignment.TopEnd).padding(top = 31.dp, end = 10.dp).size(44.dp).clip(MaterialTheme.shapes.medium).background(Tone.paper).clickable(onClick = onAddClip)
                .semantics { contentDescription = "Add a clip" },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Add, null, tint = Tone.ink) }
        if (holding in project.clips.indices) ReorderRow(project.clips, holding, dropAt.coerceIn(project.clips.indices), finger, Modifier.offset(y = 20.dp).background(Tone.ink))
    }
}

/** Sits just before the first clip and scrolls away with it. */
@Composable
private fun MuteAll(model: EditorModel) {
    val muted = model.allMuted
    Column(
        Modifier.floating(56.dp).offset(x = (-68).dp).clip(MaterialTheme.shapes.small).clickable { model.muteAll() },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(20.dp), tint = if (muted) Tone.pencil else Tone.paper)
        Text(if (muted) "Unmute" else "Mute clips", style = MaterialTheme.typography.labelSmall, color = Tone.muted, maxLines = 1, softWrap = false)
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
private fun Ruler(totalMs: Long, dpPerSecond: Float, width: Dp, scroll: ScrollState) {
    // Labels stay at least 60dp apart at every zoom level.
    val step = listOf(500L, 1000L, 2000L, 5000L, 10_000L, 15_000L, 30_000L, 60_000L, 300_000L).first { it * dpPerSecond / 1000f >= 60f || it == 300_000L }
    val each = with(LocalDensity.current) { (step * dpPerSecond / 1000f).dp.toPx() }
    val seen by remember(each, scroll) { derivedStateOf { inView(scroll, 0f, each) } }
    Box(Modifier.width(width).height(24.dp)) {
        var t = seen.first * step
        while (t <= min(totalMs, seen.last * step)) {
            Text(
                clock(t, tenths = step < 1000), Modifier.offset(x = (t * dpPerSecond / 1000f).dp).padding(top = 5.dp),
                style = MaterialTheme.typography.labelSmall.tabular, color = Tone.muted, maxLines = 1, softWrap = false,
            )
            t += step
        }
    }
}

/** Which of many equally wide things in a row can be seen, with a few to spare on either side. Only a change of these builds anything. */
private fun inView(scroll: ScrollState, from: Float, each: Float): IntRange {
    // The row starts in the middle of the screen, so half of it shows on each side of the playhead.
    val half = max(scroll.viewportSize, 1) / 2f + 2 * each
    return max(0, floor((scroll.value - half - from) / each).toInt())..floor((scroll.value + half - from) / each).toInt()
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
private fun ClipBar(model: EditorModel, clip: Clip, pxPerMs: Float, selected: Boolean, startMs: Long, scroll: ScrollState) {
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
        val wide = with(density) { each.toPx() }
        val seen by remember(startMs, pxPerMs, wide, scroll) { derivedStateOf { inView(scroll, startMs * pxPerMs, max(1f, wide)) } }
        Box(Modifier.fillMaxSize()) {
            for (i in seen.first..min(count - 1, seen.last)) key(i) {
                // Times are rounded so that trimming reuses frames already loaded.
                val at = clip.startMs + clip.sourceSpanMs * (2 * i + 1) / (2 * count)
                Thumb(clip.uri, if (clip.isImage) 0 else at / 1000 * 1000, Modifier.offset(x = each * i).width(each).fillMaxHeight(), clip.isImage)
            }
        }
        if (clip.hasAudio) {
            LaunchedEffect(clip.uri) { model.loadPeaks(clip.uri) }
            Canvas(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(17.dp)) {
                drawRect(Color(0x80000000))
                // Louder sound is drawn taller, up to the top of the strip.
                wave(model.peaks[clip.uri], clip.sourceMs, Color(0xD9F1EDE6), clip.volume.coerceIn(0f, 2f)) { x -> clip.startMs + clip.time.toSource((x / pxPerMs).toLong()) }
            }
        }
        val tags = listOfNotNull(
            if (clip.uri in model.missing) "File missing" else null,
            if (!clip.steady) "Curve" else if (clip.speed != 1f) "%.2gx".format(clip.speed) else null,
            if (clip.hasAudio && clip.volume <= 0f) "Muted" else null,
            if (clip.steadied) "Steady" else null,
        )
        if (tags.isNotEmpty()) Text(
            tags.joinToString(", "), Modifier.align(Alignment.TopStart).padding(5.dp).background(Color(0xB3000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelSmall, maxLines = 1,
        )
        if (clip.poses.isNotEmpty()) Diamonds(clip.poses.filter { it.atMs in clip.startMs..clip.endMs }.map { clip.time.toTimeline(it.atMs - clip.startMs) }, pxPerMs, Modifier.matchParentSize())
        if (selected) {
            val reach = with(density) { (SNAP_DP.dp.toPx() / pxPerMs).toLong() }
            Handle(Modifier.align(Alignment.CenterStart), "Trim start", pxPerMs, model) { model.dragClip(clip.id, EditorModel.Edge.START, it, reach) }
            Handle(Modifier.align(Alignment.CenterEnd), "Trim end", pxPerMs, model) { model.dragClip(clip.id, EditorModel.Edge.END, it, reach) }
        }
    }
}

/** How close, on screen, something has to be before it snaps. */
private const val SNAP_DP = 9

/** Reports how far the finger has gone in total, in milliseconds, since it went down. */
private fun Modifier.dragBy(pxPerMs: () -> Float, model: EditorModel, onDrag: (Long) -> Unit) = pointerInput(Unit) {
    var total = 0f
    detectHorizontalDragGestures(
        onDragStart = { total = 0f; model.grab() }, onDragEnd = { model.letGo() }, onDragCancel = { model.letGo() },
    ) { change, dx -> change.consume(); total += dx; onDrag((total / pxPerMs()).roundToLong()) }
}

@Composable
private fun Handle(modifier: Modifier, label: String, pxPerMs: Float, model: EditorModel, onDrag: (Long) -> Unit) {
    val drag by rememberUpdatedState(onDrag)
    val scale by rememberUpdatedState(pxPerMs)
    Box(
        modifier.width(20.dp).fillMaxHeight().background(Tone.pencil).semantics { contentDescription = label }.dragBy({ scale }, model) { drag(it) },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(2.dp).height(16.dp).background(Tone.onPencil)) }
}

/** Marks keyframes along a bar. */
@Composable
private fun Diamonds(at: List<Long>, pxPerMs: Float, modifier: Modifier) {
    Canvas(modifier) {
        val r = 5.dp.toPx()
        for (ms in at) {
            val c = Offset(ms * pxPerMs, size.height - r - 3.dp.toPx())
            val p = Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close() }
            drawPath(p, Tone.paper)
            drawPath(p, Tone.ink, style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
private fun LayerBar(model: EditorModel, layer: Layer, pxPerMs: Float) {
    val selected = (model.pick as? Pick.OfLayer)?.id == layer.id
    val tone = when (layer.kind) { LayerKind.COVER -> Tone.cover; LayerKind.FX -> Tone.effect; LayerKind.VIDEO -> Tone.film; else -> if (layer.caption) Tone.speech else Tone.words }
    val label = when (layer.kind) {
        LayerKind.COVER -> if (layer.keys.isEmpty()) "Cover" else "Face cover"
        LayerKind.IMAGE -> if (layer.uri in model.missing) "File missing" else "Picture"
        LayerKind.VIDEO -> if (layer.uri in model.missing) "File missing" else "Video"
        LayerKind.FX -> listOfNotNull(layer.fx.label.takeIf { layer.fx != VideoFx.NONE }, layer.look.takeIf { it != Looks.ORIGINAL }?.let { id -> Looks.all.find { it.id == id }?.label }).joinToString(" and ").ifEmpty { "Effect" }
        else -> layer.text.replace('\n', ' ')
    }
    Bar(
        model, layer.startMs, layer.endMs - layer.startMs, pxPerMs, tone, selected, label,
        onPick = { model.pick = if (selected) null else Pick.OfLayer(layer.id); model.panel = null },
        onDrag = { edge, by, reach -> model.dragLayer(layer.id, edge, by, reach) },
    ) { if (layer.poses.isNotEmpty() && !layer.tracked) Diamonds(layer.poses.filter { layer.visibleAt(it.atMs) }.map { it.atMs - layer.startMs }, pxPerMs, Modifier.fillMaxSize()) }
}

@Composable
private fun SoundBar(model: EditorModel, sound: Sound, pxPerMs: Float) {
    val selected = (model.pick as? Pick.OfSound)?.id == sound.id
    LaunchedEffect(sound.uri) { model.loadPeaks(sound.uri) }
    val peaks = model.peaks[sound.uri]
    val room = max(1L, model.project.durationMs - sound.atMs)
    Bar(
        model, sound.atMs, if (sound.loop) room else min(room, sound.durationMs), pxPerMs, Tone.sound, selected, if (sound.uri in model.missing) "File missing" else sound.name,
        onPick = { model.pick = if (selected) null else Pick.OfSound(sound.id); model.panel = null },
        onDrag = { edge, by, reach -> model.dragSound(sound.id, edge, by, reach) },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            wave(peaks, sound.sourceMs, Tone.ink.copy(alpha = 0.35f), sound.volume.coerceIn(0f, 2f), centred = true) { x -> sound.startMs + (x / pxPerMs).toLong() % max(1, sound.durationMs) }
            if (sound.beats.isNotEmpty()) {
                val r = 2.2.dp.toPx()
                for (b in sound.beatsAt(sound.atMs + room)) drawCircle(Tone.paper, r, Offset((b - sound.atMs) * pxPerMs, size.height - r - 1.dp.toPx()))
            }
        }
    }
}

/** Bars for the loudness at each place. [sourceAt] turns pixels into a position in the file. */
private fun DrawScope.wave(peaks: FloatArray?, sourceMs: Long, colour: Color, gain: Float, centred: Boolean = false, sourceAt: (Float) -> Long) {
    if (peaks == null || peaks.isEmpty()) return
    val step = 3.dp.toPx()
    var x = step / 2
    while (x < size.width) {
        val v = peaks[(sourceAt(x) * peaks.size / max(1, sourceMs)).toInt().coerceIn(0, peaks.lastIndex)] * gain
        val h = max(1f, min(1f, v) * size.height * 0.86f)
        if (centred) drawLine(colour, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), 1.5.dp.toPx())
        else drawLine(colour, Offset(x, size.height - h), Offset(x, size.height), 1.5.dp.toPx())
        x += step
    }
}

@Composable
private fun Bar(
    model: EditorModel, startMs: Long, spanMs: Long, pxPerMs: Float, tone: Color, selected: Boolean, label: String,
    onPick: () -> Unit, onDrag: (EditorModel.Edge, Long, Long) -> Unit, background: @Composable () -> Unit = {},
) {
    val density = LocalDensity.current
    val drag by rememberUpdatedState(onDrag)
    val perMs by rememberUpdatedState(pxPerMs)
    val near = with(density) { SNAP_DP.dp.toPx() }
    Box(
        Modifier.offset(x = with(density) { (startMs * pxPerMs).toDp() }).width(with(density) { (spanMs * pxPerMs).toDp() }.coerceAtLeast(6.dp)).fillMaxHeight()
            .clip(RoundedCornerShape(5.dp)).background(tone).clickable(onClick = onPick)
            .then(
                if (!selected) Modifier else Modifier.border(2.dp, Tone.paper, RoundedCornerShape(5.dp))
                    .dragBy({ perMs }, model) { drag(EditorModel.Edge.BODY, it, (near / perMs).toLong()) },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        background()
        Text(label, Modifier.padding(horizontal = if (selected) 24.dp else 8.dp), style = MaterialTheme.typography.labelMedium, color = Tone.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selected) {
            Handle(Modifier.align(Alignment.CenterStart), "Move start", pxPerMs, model) { drag(EditorModel.Edge.START, it, (near / perMs).toLong()) }
            Handle(Modifier.align(Alignment.CenterEnd), "Move end", pxPerMs, model) { drag(EditorModel.Edge.END, it, (near / perMs).toLong()) }
        }
    }
}

/** While a clip is held, every clip shrinks to an equal tile, so long and short ones are equally easy to pass. */
@Composable
private fun ReorderRow(clips: List<Clip>, held: Int, target: Int, fingerX: Float, modifier: Modifier) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().height(64.dp)) {
        val tile = minOf(56.dp, maxWidth / clips.size)
        val left = (maxWidth - tile * clips.size) / 2
        val order = clips.indices.toMutableList().apply { add(target, removeAt(held)) }
        order.forEachIndexed { place, i ->
            val x by animateDpAsState(left + tile * place, label = "tile")
            if (i != held) Thumb(clips[i].uri, if (clips[i].isImage) 0 else clips[i].startMs / 1000 * 1000, Modifier.offset(x = x, y = 6.dp).size(tile - 2.dp, 52.dp).clip(RoundedCornerShape(6.dp)), clips[i].isImage)
        }
        val c = clips[held]
        Thumb(
            c.uri, if (c.isImage) 0 else c.startMs / 1000 * 1000,
            Modifier.offset(x = with(density) { fingerX.toDp() } - 32.dp).size(64.dp).clip(RoundedCornerShape(8.dp)).border(2.dp, Tone.pencil, RoundedCornerShape(8.dp)), c.isImage,
        )
    }
}
