package com.androedit.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.androedit.media.LayerPainter
import com.androedit.model.Layer
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max

/** A square picture with a name underneath, used wherever a choice is easier to see than to read. */
@Composable
fun Tile(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Column(
        modifier.clip(MaterialTheme.shapes.small).clickable(onClick = onClick).semantics { this.selected = selected }.padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val shape = MaterialTheme.shapes.small
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(Tone.raised)
                .border(if (selected) 2.dp else 0.dp, if (selected) Tone.pencil else Color.Transparent, shape),
            contentAlignment = Alignment.Center, content = content,
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) Tone.pencil else Tone.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun TilePicture(b: Bitmap?, filter: ColorFilter? = null) {
    if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize().padding(2.dp).clip(RoundedCornerShape(5.dp)), contentScale = ContentScale.Crop, colorFilter = filter)
}

/** The "nothing chosen" tile: a circle with a line through it. */
@Composable
fun NoneMark() = Canvas(Modifier.size(26.dp)) {
    val r = size.minDimension / 2 - 1.5.dp.toPx()
    drawCircle(Tone.muted, r, style = Stroke(2.dp.toPx()))
    drawLine(Tone.muted, center + Offset(-r * 0.7f, r * 0.7f), center + Offset(r * 0.7f, -r * 0.7f), 2.dp.toPx())
}

/** A scrolling grid of tiles. Its height is fixed, because it sits inside a panel. */
@Composable
fun TileGrid(height: Int = 214, least: Int = 66, content: LazyGridScope.() -> Unit) =
    LazyVerticalGrid(GridCells.Adaptive(least.dp), Modifier.fillMaxWidth().height(height.dp), content = content)

/** Names in a row; the open one is underlined. */
@Composable
fun Tabs(names: List<String>, at: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    Row(modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        names.forEachIndexed { i, n ->
            val on = i == at
            Column(Modifier.clip(MaterialTheme.shapes.small).clickable { onPick(i) }.semantics { selected = on }.padding(horizontal = 11.dp, vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(n, style = MaterialTheme.typography.titleSmall, color = if (on) Tone.paper else Tone.muted, maxLines = 1)
                Box(Modifier.padding(top = 4.dp).size(18.dp, 2.5.dp).clip(CircleShape).background(if (on) Tone.pencil else Color.Transparent))
            }
        }
    }
}

/** One setting, with a ring that shows how far it has been turned. [value] runs from -1 to 1. */
@Composable
fun Dial(icon: ImageVector, label: String, value: Float, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(66.dp).clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).semantics { this.selected = selected }.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val inset = 2.dp.toPx()
                val box = Size(size.width - 2 * inset, size.height - 2 * inset)
                drawArc(if (selected) Tone.muted else Tone.line, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(1.5.dp.toPx()))
                if (abs(value) > 0.004f) drawArc(Tone.pencil, -90f, 360 * value, false, Offset(inset, inset), box, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
            Icon(icon, null, Modifier.size(21.dp), tint = if (selected || value != 0f) Tone.paper else Tone.muted)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) Tone.paper else Tone.muted, maxLines = 1)
    }
}

@Composable
fun Note(text: String) = Text(text, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)

@Composable
fun Label(text: String) = Text(text, Modifier.padding(top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = Tone.muted)

/** Milliseconds that keep going, for examples that move. Tests can stop it, so they don't wait for ever. */
@Composable
fun rememberTicker(loopMs: Long): Long {
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(loopMs) {
        val run: suspend () -> Unit = { val from = withFrameMillis { it }; while (true) withFrameMillis { now = (it - from) % loopMs } }
        val policy = coroutineContext[InfiniteAnimationPolicy]
        if (policy == null) run() else policy.onInfiniteOperation { run() }
    }
    return now
}

/** Draws layers with the painter used for the real picture. */
@Composable
fun LayerExample(painter: LayerPainter, layers: List<Layer>, ms: Long, animate: Boolean, modifier: Modifier = Modifier.fillMaxSize()) = Canvas(modifier) {
    drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, size.height, layers, ms, animate) }
}

/** A small drawing of a shape's proportions. */
@Composable
fun RatioMark(aspect: Float, colour: Color) = Canvas(Modifier.size(34.dp)) {
    val w = if (aspect >= 1) size.width else size.width * aspect
    val h = if (aspect >= 1) size.height / aspect else size.height
    drawRoundRect(colour, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, max(4f, h)), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = Stroke(1.8.dp.toPx()))
}

@Composable
fun DoneButton(onClick: () -> Unit) = Box(
    Modifier.padding(end = 6.dp).size(44.dp, 36.dp).clip(CircleShape).background(Tone.pencil).clickable(onClick = onClick).semantics { contentDescription = "Done" }, contentAlignment = Alignment.Center,
) { Icon(androidx.compose.material.icons.Icons.Rounded.Check, null, Modifier.size(22.dp), tint = Tone.onPencil) }
