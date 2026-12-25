package com.androedit.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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

    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        StudioBar("Collage", { app.back() }) {
            MainButton("Save", Modifier.padding(end = 8.dp).height(40.dp), enabled = pictures.any { it != null }) {
                app.start("Saving the collage") {
                    val b = withContext(Dispatchers.Default) { CollageMaker.render(pictures.toList(), layouts[layout], cells.toList(), aspect, gap, corner, paper.toInt()) }
                    Finished(QuickTools.saveBitmap(context, b, "Collage"), Gallery.Kind.IMAGE)
                }
            }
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
        Desk {
            if (picked >= 0) Row(Modifier.fillMaxWidth().height(COLLAGE_DESK), verticalAlignment = Alignment.CenterVertically) {
                DockTool(Icons.Rounded.PhotoLibrary, "Swap photo") { replace() }
                DockTool(Icons.Rounded.ZoomIn, "Closer") { cells[picked] = cells[picked].let { it.copy(zoom = (it.zoom * 1.2f).coerceAtMost(5f)) } }
                DockTool(Icons.Rounded.ZoomOut, "Further") { cells[picked] = cells[picked].let { it.copy(zoom = (it.zoom / 1.2f).coerceAtLeast(1f)) } }
                DockTool(Icons.Rounded.Refresh, "Reset") { cells[picked] = CollageCell() }
                DockTool(Icons.Rounded.Check, "Done") { picked = -1 }
            } else {
                Segments(listOf("Layout", "Shape", "Style"), tab, Modifier.fillMaxWidth()) { tab = it }
                Box(Modifier.fillMaxWidth().height(COLLAGE_DESK - 48.dp), contentAlignment = Alignment.CenterStart) {
                    when (tab) {
                        0 -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            layouts.forEachIndexed { i, l ->
                                Canvas(
                                    Modifier.size(62.dp).clip(MaterialTheme.shapes.small).background(Tone.raised).clickable { layout = i; picked = -1 }
                                        .border(if (i == layout) 2.dp else 0.dp, if (i == layout) Tone.pencil else Color.Transparent, MaterialTheme.shapes.small).padding(10.dp)
                                        .semantics { contentDescription = "Layout ${i + 1}" },
                                ) {
                                    l.forEach { b -> drawRoundRect(if (i == layout) Tone.paper else Tone.muted, Offset(b.left * size.width + 2f, b.top * size.height + 2f), Size(b.width * size.width - 4f, b.height * size.height - 4f), CornerRadius(3.dp.toPx())) }
                                }
                            }
                        }
                        1 -> Row(Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("1:1" to 1f, "4:5" to 0.8f, "9:16" to 9f / 16, "3:4" to 0.75f, "16:9" to 16f / 9, "4:3" to 4f / 3, "3:2" to 1.5f, "2:3" to 2f / 3, "2:1" to 2f).forEach { (n, a) -> RatioTile(n, a, aspect == a) { aspect = a } }
                        }
                        else -> Column {
                            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                LabeledSlider("Spacing", gap, 0f..0.12f, "${(gap * 1000).toInt()}", Modifier.weight(1f)) { gap = it }
                                LabeledSlider("Corners", corner, 0f..0.2f, "${(corner * 1000).toInt()}", Modifier.weight(1f)) { corner = it }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) { PALETTE.forEach { (c, n) -> Swatch(c, paper == c, "Background: $n") { paper = c } } }
                        }
                    }
                }
            }
        }
    }
}

private val COLLAGE_DESK = 152.dp

/** The shape itself, with its name underneath. */
@Composable
fun RatioTile(name: String, aspect: Float?, selected: Boolean, onClick: () -> Unit) = Column(
    Modifier.width(60.dp).clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).semantics { this.selected = selected }.padding(vertical = 7.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    val tint = if (selected) Tone.pencil else Tone.muted
    if (aspect == null) Icon(Icons.Rounded.CropFree, null, Modifier.size(34.dp), tint = tint) else RatioMark(aspect, tint)
    Text(name, style = MaterialTheme.typography.labelSmall, color = if (selected) Tone.paper else Tone.muted, maxLines = 1)
}
