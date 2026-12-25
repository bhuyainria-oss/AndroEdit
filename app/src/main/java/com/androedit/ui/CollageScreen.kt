package com.androedit.ui

import android.graphics.Bitmap
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androedit.media.CollageCell
import com.androedit.media.CollageLayouts
import com.androedit.media.CollageMaker
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import com.androedit.media.QuickTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CollageScreen(app: AppModel, screen: Screen.Collage) {
    val context = LocalContext.current.applicationContext
    val pictures = remember { mutableStateListOf<Bitmap?>().apply { repeat(screen.uris.size) { add(null) } } }
    val cells = remember { mutableStateListOf<CollageCell>().apply { repeat(CollageLayouts.MOST) { add(CollageCell()) } } }
    val layouts = remember { CollageLayouts.forCount(screen.uris.size) }
    var layout by remember { mutableIntStateOf(0) }
    var aspect by remember { mutableFloatStateOf(1f) }
    var gap by remember { mutableFloatStateOf(0.015f) }
    var corner by remember { mutableFloatStateOf(0.015f) }
    var paper by remember { mutableLongStateOf(0xFFFFFFFF) }
    var picked by remember { mutableIntStateOf(-1) }
    var swap by remember { mutableStateOf<android.net.Uri?>(null) }
    val replace = rememberPicker(1, PickVisualMedia.ImageOnly) { swap = it[0] }

    LaunchedEffect(Unit) {
        screen.uris.forEachIndexed { i, u ->
            pictures[i] = withContext(Dispatchers.IO) { runCatching { MediaProbe.loadBitmap(context, u, 1600) }.getOrNull() }
        }
        if (pictures.any { it == null }) app.message = "Some photos couldn't be opened."
    }
    LaunchedEffect(swap) {
        val u = swap ?: return@LaunchedEffect
        if (picked in pictures.indices) withContext(Dispatchers.IO) { runCatching { MediaProbe.loadBitmap(context, u, 1600) }.getOrNull() }?.let { pictures[picked] = it; cells[picked] = CollageCell() }
        swap = null
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar("Collage", { app.back() }) {
            Button({
                app.start("Saving the collage") {
                    val b = withContext(Dispatchers.Default) { CollageMaker.render(pictures.toList(), layouts[layout], cells.toList(), aspect, gap, corner, paper.toInt()) }
                    Finished(QuickTools.saveBitmap(context, b, "Collage"), Gallery.Kind.IMAGE)
                }
            }, Modifier.padding(horizontal = 8.dp), enabled = pictures.any { it != null }) { Text("Save") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            val wide = maxWidth / maxHeight > aspect
            val w = if (wide) maxHeight * aspect else maxWidth
            val h = if (wide) maxHeight else maxWidth / aspect
            Canvas(
                Modifier.size(w, h).semantics { contentDescription = "Collage. Tap a photo to select it, then drag or pinch." }
                    .pointerInput(layout) {
                        detectTapGestures { o ->
                            val i = layouts[layout].indexOfFirst { b -> o.x / size.width in b.left..b.right && o.y / size.height in b.top..b.bottom }
                            picked = if (i == picked) -1 else i
                        }
                    }
                    .pointerInput(layout) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            if (picked !in cells.indices) return@detectTransformGestures
                            val c = cells[picked]
                            cells[picked] = CollageCell(
                                (c.zoom * zoom).coerceIn(1f, 5f), (c.panX + pan.x * 3f / size.width / c.zoom).coerceIn(-1f, 1f), (c.panY + pan.y * 3f / size.height / c.zoom).coerceIn(-1f, 1f),
                            )
                        }
                    },
            ) {
                drawIntoCanvas { CollageMaker.draw(it.nativeCanvas, size.width, size.height, pictures, layouts[layout], cells, gap, corner, paper.toInt()) }
                layouts[layout].getOrNull(picked)?.let { b ->
                    drawRoundRect(Tone.pencil, Offset(b.left * size.width, b.top * size.height), Size(b.width * size.width, b.height * size.height), CornerRadius(corner * size.width), Stroke(3.dp.toPx()))
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(Tone.bench).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (picked >= 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Drag or pinch to reframe", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
                TextButton(replace) { Text("Swap photo") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                layouts.forEachIndexed { i, l ->
                    Canvas(
                        Modifier.size(48.dp).clip(MaterialTheme.shapes.small).clickable { layout = i; picked = -1 }
                            .border(if (i == layout) 2.dp else 1.dp, if (i == layout) Tone.pencil else Tone.line, MaterialTheme.shapes.small).padding(7.dp)
                            .semantics { contentDescription = "Layout ${i + 1}" },
                    ) {
                        l.forEach { b -> drawRect(Tone.paper, Offset(b.left * size.width + 1.5f, b.top * size.height + 1.5f), Size(b.width * size.width - 3f, b.height * size.height - 3f)) }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("1:1" to 1f, "4:5" to 0.8f, "9:16" to 9f / 16, "3:4" to 0.75f, "16:9" to 16f / 9, "4:3" to 4f / 3, "3:2" to 1.5f, "2:3" to 2f / 3, "2:1" to 2f).forEach { (n, a) -> Choice(n, aspect == a) { aspect = a } }
            }
            LabeledSlider("Spacing", gap, 0f..0.12f, "${(gap * 1000).toInt()}") { gap = it }
            LabeledSlider("Corners", corner, 0f..0.2f, "${(corner * 1000).toInt()}") { corner = it }
            Row(Modifier.horizontalScroll(rememberScrollState())) { PALETTE.forEach { (c, n) -> Swatch(c, paper == c, "Background: $n") { paper = c } } }
        }
    }
}
