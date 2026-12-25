package com.androedit.ui

import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.min
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max

// The parts every tool screen is built from: the picture on top, tools within reach of the thumb, one main button.

/** The slim bar over the picture. */
@Composable
fun StudioBar(title: String, onClose: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.Rounded.Close, "Back") }
        Text(title, Modifier.weight(1f).padding(start = 2.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

/** The sheet under the picture that holds the tools. */
@Composable
fun Desk(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Tone.bench).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
)

/** The one thing this screen is for. */
@Composable
fun MainButton(label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, quiet: Boolean = false, onClick: () -> Unit) = Button(
    onClick, modifier.height(52.dp), enabled, shape = RoundedCornerShape(18.dp),
    colors = if (quiet) ButtonDefaults.buttonColors(containerColor = Tone.raised, contentColor = Tone.paper, disabledContainerColor = Tone.raised.copy(alpha = 0.5f), disabledContentColor = Tone.muted.copy(alpha = 0.6f))
    else ButtonDefaults.buttonColors(disabledContainerColor = Tone.raised, disabledContentColor = Tone.muted),
) {
    if (icon != null) Icon(icon, null, Modifier.padding(end = 8.dp).size(20.dp))
    Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
}

/** A few answers to one question, side by side in one track. */
@Composable
fun Segments(names: List<String>, at: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) = BoxWithConstraints(modifier.height(38.dp).clip(CircleShape).background(Tone.raised)) {
    val each = maxWidth / names.size
    val x by animateFloatAsState(at.toFloat(), label = "segment")
    Box(Modifier.padding(3.dp).fillMaxHeight()) {
        Box(Modifier.padding(start = (each - 6.dp / names.size) * x).size(each - 6.dp / names.size, 32.dp).clip(CircleShape).background(Tone.paper))
    }
    Row(Modifier.fillMaxSize()) {
        names.forEachIndexed { i, n ->
            val on = i == at
            Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).clickable { onPick(i) }.semantics { selected = on }, contentAlignment = Alignment.Center) {
                Text(n, style = MaterialTheme.typography.labelMedium, color = if (on) Tone.ink else Tone.muted, maxLines = 1)
            }
        }
    }
}

/** One tool in a dock. The chosen one lights up. */
@Composable
fun RowScope.DockTool(icon: ImageVector, label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val back by animateColorAsState(if (selected) Tone.pencil else Color.Transparent, label = "dock")
    Column(
        Modifier.weight(1f).clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, onClick = onClick).semantics { this.selected = selected }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.size(46.dp, 32.dp).clip(CircleShape).background(back), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (selected) Tone.onPencil else if (enabled) Tone.paper else Tone.muted.copy(alpha = 0.4f))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) Tone.paper else if (enabled) Tone.muted else Tone.muted.copy(alpha = 0.4f), maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** A round button that floats on the picture. */
@Composable
fun FloatButton(icon: ImageVector, name: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.size(42.dp).clip(CircleShape).background(Tone.ink.copy(alpha = 0.62f)).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = name },
    contentAlignment = Alignment.Center,
) { Icon(icon, null, Modifier.size(21.dp), tint = if (enabled) Tone.paper else Tone.muted.copy(alpha = 0.45f)) }

/**
 * The video as a strip of pictures. Drag or tap to move through it. With a [range], its two handles choose a part, and the
 * rest is dimmed; with [takeOut] it's the part itself that is dimmed. [view] is the stretch of time the strip shows.
 */
@Composable
fun Filmstrip(
    uri: String, lengthMs: Long, atMs: Long, modifier: Modifier = Modifier, range: LongRange? = null, isImage: Boolean = false,
    view: LongRange = 0..max(1, lengthMs), takeOut: Boolean = false, onPinch: ((Float) -> Unit)? = null,
    onRange: (LongRange, Long) -> Unit = { _, _ -> }, onSeek: (Long) -> Unit,
) {
    val seek by rememberUpdatedState(onSeek)
    val change by rememberUpdatedState(onRange)
    val part by rememberUpdatedState(range)
    val length by rememberUpdatedState(max(1, lengthMs))
    val shown by rememberUpdatedState(view)
    val pinch by rememberUpdatedState(onPinch)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(58.dp).semantics { contentDescription = "Video strip" }.pointerInput(uri) {
            val edge = 14.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                val w = size.width - 2 * edge
                fun time(x: Float) = shown.first + (((x - edge) / w).coerceIn(0f, 1f) * (shown.last - shown.first)).toLong()
                fun place(ms: Long) = edge + (ms - shown.first).toFloat() / (shown.last - shown.first) * w
                val r = part
                val hold = if (r == null) 0 else {
                    val a = abs(down.position.x - place(r.first) + edge / 2)
                    val b = abs(down.position.x - place(r.last) - edge / 2)
                    val near = 26.dp.toPx()
                    if (minOf(a, b) > near) 0 else if (a < b) 1 else 2
                }
                fun move(x: Float) {
                    val q = part
                    if (hold == 0 || q == null) { seek(time(x)); return }
                    val least = minOf(100L, length)
                    val t = time(x + if (hold == 1) edge / 2 else -edge / 2)
                    val n = if (hold == 1) t.coerceAtMost(q.last - least).coerceAtLeast(0)..q.last else q.first..t.coerceAtLeast(q.first + least).coerceAtMost(length)
                    change(n, if (hold == 1) n.first else n.last)
                }
                down.consume()
                var pinched = false
                if (hold == 0) move(down.position.x)
                while (true) {
                    val all = awaitPointerEvent()
                    val by = pinch
                    if (by != null && all.changes.count { it.pressed } > 1) {
                        by(all.calculateZoom())
                        all.changes.forEach { it.consume() }
                        pinched = true
                        continue
                    }
                    val e = all.changes.firstOrNull { it.id == down.id } ?: break
                    if (!e.pressed) break
                    e.consume()
                    if (!pinched) move(e.position.x)
                }
            }
        },
    ) {
        val count = max(1, ((maxWidth - 28.dp) / 42.dp).toInt())
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp).fillMaxSize().clip(RoundedCornerShape(10.dp))) {
            for (i in 0 until count) Thumb(uri, if (isImage) 0 else (view.first + (view.last - view.first) * (2 * i + 1) / (2 * count)) / 100 * 100, Modifier.weight(1f).fillMaxHeight(), isImage)
        }
        Canvas(Modifier.fillMaxSize()) {
            val edge = 14.dp.toPx()
            val w = size.width - 2 * edge
            val top = 4.dp.toPx()
            val h = size.height - 2 * top
            fun x(ms: Long) = edge + (ms - view.first).toFloat() / (view.last - view.first) * w
            clipRect {
            if (range != null) {
                val a = x(range.first)
                val b = x(range.last)
                val shade = Tone.ink.copy(alpha = 0.72f)
                if (takeOut) drawRect(shade, Offset(a, top), Size(b - a, h))
                else {
                    if (a > edge) drawRect(shade, Offset(edge, top), Size(min(a, edge + w) - edge, h))
                    if (b < edge + w) drawRect(shade, Offset(max(b, edge), top), Size(edge + w - max(b, edge), h))
                }
                drawRoundRect(Tone.pencil, Offset(a - edge, 1.5.dp.toPx()), Size(b - a + 2 * edge, size.height - 3.dp.toPx()), CornerRadius(12.dp.toPx()), Stroke(3.dp.toPx()))
                for ((e, s) in listOf(a - edge to 1, b to 2)) {
                    drawRoundRect(Tone.pencil, Offset(e, 1.5.dp.toPx()), Size(edge, size.height - 3.dp.toPx()), CornerRadius(8.dp.toPx()))
                    val c = e + edge / 2 + if (s == 1) 1 else -1
                    drawLine(Tone.onPencil, Offset(c, size.height / 2 - 7.dp.toPx()), Offset(c, size.height / 2 + 7.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                }
            }
            val p = x(atMs.coerceIn(0, length))
            drawLine(Color(0x66000000), Offset(p, 0f), Offset(p, size.height), 6.dp.toPx(), StrokeCap.Round)
            drawLine(Tone.paper, Offset(p, 1.dp.toPx()), Offset(p, size.height - 1.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

/** The main button of a panel. */
@Composable
fun BigButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) = Button(
    onClick, modifier.heightIn(min = 48.dp), enabled, shape = RoundedCornerShape(16.dp),
    colors = ButtonDefaults.buttonColors(disabledContainerColor = Tone.raised, disabledContentColor = Tone.muted), content = content,
)

/** A second choice beside it. */
@Composable
fun QuietButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) = Button(
    onClick, modifier.heightIn(min = 48.dp), enabled, shape = RoundedCornerShape(16.dp),
    colors = ButtonDefaults.buttonColors(containerColor = Tone.raised, contentColor = Tone.paper), content = content,
)

/** Something you can turn on or off, with its switch. */
@Composable
fun Toggle(label: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().height(48.dp).clip(MaterialTheme.shapes.medium).toggleable(on, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically,
) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
    Switch(on, null)
}

/** Shows the original for as long as it's held. */
@Composable
fun CompareButton(modifier: Modifier = Modifier, onHold: (Boolean) -> Unit) {
    val hold by rememberUpdatedState(onHold)
    Box(
        modifier.size(42.dp).clip(CircleShape).background(Tone.ink.copy(alpha = 0.62f)).semantics { contentDescription = "Hold to see the original" }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                hold(true)
                while (awaitPointerEvent().changes.any { it.pressed }) Unit
                hold(false)
            }
        }, contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Compare, null, Modifier.size(21.dp)) }
}
