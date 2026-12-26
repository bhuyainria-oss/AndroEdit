package com.androedit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Details
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.InvertColors
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Vignette
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androedit.model.Adjust
import com.androedit.model.Band
import com.androedit.model.CurveKnot
import com.androedit.model.Curves
import com.androedit.model.Grade
import com.androedit.model.within
import kotlin.math.hypot
import kotlin.math.roundToInt

private class Setting(val label: String, val icon: ImageVector, val oneWay: Boolean, val get: (Adjust) -> Float, val set: (Adjust, Float) -> Adjust)

private val SETTINGS = listOf(
    Setting("Brightness", Icons.Rounded.Brightness6, false, { it.brightness }, { a, v -> a.copy(brightness = v) }),
    Setting("Contrast", Icons.Rounded.Contrast, false, { it.contrast }, { a, v -> a.copy(contrast = v) }),
    Setting("Saturation", Icons.Rounded.Palette, false, { it.saturation }, { a, v -> a.copy(saturation = v) }),
    Setting("Exposure", Icons.Rounded.Exposure, false, { it.exposure }, { a, v -> a.copy(exposure = v) }),
    Setting("Highlights", Icons.Rounded.BrightnessHigh, false, { it.highlights }, { a, v -> a.copy(highlights = v) }),
    Setting("Shadows", Icons.Rounded.BrightnessLow, false, { it.shadows }, { a, v -> a.copy(shadows = v) }),
    Setting("Warmth", Icons.Rounded.Thermostat, false, { it.warmth }, { a, v -> a.copy(warmth = v) }),
    Setting("Tint", Icons.Rounded.InvertColors, false, { it.tint }, { a, v -> a.copy(tint = v) }),
    Setting("Vibrance", Icons.Rounded.WbSunny, false, { it.vibrance }, { a, v -> a.copy(vibrance = v) }),
    Setting("Sharpen", Icons.Rounded.Details, true, { it.sharpness }, { a, v -> a.copy(sharpness = v) }),
    Setting("Vignette", Icons.Rounded.Vignette, true, { it.vignette }, { a, v -> a.copy(vignette = v) }),
    Setting("Whites", Icons.Rounded.LightMode, false, { it.whites }, { a, v -> a.copy(whites = v) }),
    Setting("Blacks", Icons.Rounded.DarkMode, false, { it.blacks }, { a, v -> a.copy(blacks = v) }),
    Setting("Hue", Icons.Rounded.ColorLens, false, { it.hue }, { a, v -> a.copy(hue = v) }),
    Setting("Fade", Icons.Rounded.Opacity, true, { it.fade }, { a, v -> a.copy(fade = v) }),
)

/** One slider for the chosen setting, above a row of all of them. */
@Composable
fun AdjustDials(a: Adjust, onAuto: () -> Unit, onChange: (Adjust) -> Unit) {
    var at by rememberSaveable { mutableIntStateOf(0) }
    val s = SETTINGS[at]
    val v = s.get(a)
    LabeledSlider(s.label, v, (if (s.oneWay) 0f else -1f)..1f, (v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" }) { x ->
        // The middle is easy to hit.
        onChange(s.set(a, if (!s.oneWay && x in -0.03f..0.03f) 0f else x))
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Dial(Icons.Rounded.AutoAwesome, "Auto", 0f, false, onAuto)
        SETTINGS.forEachIndexed { i, x -> Dial(x.icon, x.label, x.get(a), i == at) { at = i } }
    }
}

private val CHANNELS = listOf("All" to Tone.paper, "Red" to Color(0xFFFF6B6B), "Green" to Color(0xFF7BD88F), "Blue" to Color(0xFF6AA8FF))

@Composable
fun CurveEditor(c: Curves, onChange: (Curves) -> Unit) {
    var at by rememberSaveable { mutableIntStateOf(0) }
    val lists = listOf(c.all, c.red, c.green, c.blue)
    val knots by rememberUpdatedState(lists[at].ifEmpty { Curves.START })
    val send by rememberUpdatedState<(List<CurveKnot>) -> Unit> { k ->
        onChange(when (at) { 0 -> c.copy(all = k); 1 -> c.copy(red = k); 2 -> c.copy(green = k); else -> c.copy(blue = k) })
    }
    Chips {
        CHANNELS.forEachIndexed { i, (n, _) -> Choice(n, at == i) { at = i } }
        Choice("Reset", false) { send(emptyList()) }
        Choice("Contrast", false) { send(listOf(0f to 0f, 0.25f to 0.19f, 0.5f to 0.5f, 0.75f to 0.81f, 1f to 1f).map { CurveKnot(it.first, it.second) }) }
        Choice("Matte", false) { send(listOf(0f to 0.1f, 0.25f to 0.27f, 0.5f to 0.5f, 0.75f to 0.73f, 1f to 0.92f).map { CurveKnot(it.first, it.second) }) }
    }
    val ink = CHANNELS[at].second
    Canvas(
        Modifier.fillMaxWidth().padding(top = 8.dp).height(168.dp).clip(MaterialTheme.shapes.small).background(Tone.ink).semantics { contentDescription = "Tone curve" }
            .pointerInput(at) {
                val inset = 14.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun x(p: Float) = ((p - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f)
                    fun y(p: Float) = (1 - (p - inset) / (size.height - 2 * inset)).coerceIn(0f, 1f)
                    val i = knots.indices.minBy { hypot(knots[it].x - x(down.position.x), (knots[it].y - y(down.position.y)) * 0.5f) }
                    down.consume()
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!e.pressed) break
                        e.consume()
                        val k = knots
                        // The ends only move up and down, and the others stay in order.
                        val nx = if (i == 0) 0f else if (i == k.lastIndex) 1f else x(e.position.x).within(k[i - 1].x + 0.05f, k[i + 1].x - 0.05f)
                        send(k.mapIndexed { n, q -> if (n == i) CurveKnot(nx, y(e.position.y)) else q })
                    }
                }
            },
    ) {
        val inset = 14.dp.toPx()
        val w = size.width - 2 * inset
        val h = size.height - 2 * inset
        for (g in 0..4) {
            drawLine(Tone.line, Offset(inset + g * w / 4, inset), Offset(inset + g * w / 4, inset + h), 1f)
            drawLine(Tone.line, Offset(inset, inset + g * h / 4), Offset(inset + w, inset + g * h / 4), 1f)
        }
        lists.forEachIndexed { i, l ->
            if (i != at && l.isEmpty()) return@forEachIndexed
            val t = Curves.table(l.ifEmpty { Curves.START }, 65)
            val p = Path()
            t.forEachIndexed { n, v -> val o = Offset(inset + n / 64f * w, inset + (1 - v) * h); if (n == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
            drawPath(p, CHANNELS[i].second.copy(alpha = if (i == at) 1f else 0.4f), style = Stroke((if (i == at) 2.5f else 1.5f).dp.toPx()))
        }
        knots.forEach { k -> val o = Offset(inset + k.x * w, inset + (1 - k.y) * h); drawCircle(ink, 7.dp.toPx(), o); drawCircle(Tone.ink, 3.5.dp.toPx(), o) }
    }
}

/** Hue, strength and lightness of one range of colours at a time. */
@Composable
fun BandEditor(bands: List<Band>, onChange: (List<Band>) -> Unit) {
    var at by rememberSaveable { mutableIntStateOf(0) }
    val all = bands.ifEmpty { List(Grade.HUES.size) { Band() } }
    val b = all[at]
    fun set(n: Band) = onChange(all.mapIndexed { i, o -> if (i == at) n else o }.let { l -> if (l.all { it == Band() }) emptyList() else l })
    fun show(v: Float) = (v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Grade.BAND_NAMES.forEachIndexed { i, n ->
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable { at = i }.border(2.dp, if (i == at) Tone.paper else Color.Transparent, CircleShape).padding(5.dp)
                    .clip(CircleShape).background(Color(Grade.BAND_COLOURS[i])).semantics { contentDescription = n },
            )
        }
    }
    LabeledSlider("Hue", b.hue, -1f..1f, show(b.hue)) { set(b.copy(hue = it)) }
    LabeledSlider("Strength", b.sat, -1f..1f, show(b.sat)) { set(b.copy(sat = it)) }
    LabeledSlider("Lightness", b.light, -1f..1f, show(b.light)) { set(b.copy(light = it)) }
}

private val HUE_STOPS = (0..12).map { Color.hsv(it * 30f % 360, 0.75f, 0.95f) }

/** A colour from the whole circle, picked on a strip. */
@Composable
fun HueTrack(label: String, hue: Float, modifier: Modifier = Modifier, onChange: (Float) -> Unit) {
    val send by rememberUpdatedState(onChange)
    Canvas(
        modifier.fillMaxWidth().padding(vertical = 6.dp).height(30.dp).semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(hue, 0f..360f)
            setProgress { v -> send(v.coerceIn(0f, 360f)); true }
        }.pointerInput(Unit) {
            val inset = 11.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                fun put(x: Float) = send(((x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f) * 360)
                down.consume()
                put(down.position.x)
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!e.pressed) break
                    e.consume()
                    put(e.position.x)
                }
            }
        },
    ) {
        val inset = 11.dp.toPx()
        drawRoundRect(Brush.horizontalGradient(HUE_STOPS, inset, size.width - inset), Offset(inset, size.height / 2 - 6.dp.toPx()), Size(size.width - 2 * inset, 12.dp.toPx()), CornerRadius(6.dp.toPx()))
        val at = Offset(inset + hue / 360 * (size.width - 2 * inset), size.height / 2)
        drawCircle(Tone.paper, 11.dp.toPx(), at)
        drawCircle(Color.hsv(hue.coerceIn(0f, 360f) % 360, 0.75f, 0.95f), 8.dp.toPx(), at)
    }
}

/** One colour for the dark parts of the picture and one for the bright parts, as films and cinema grades have. */
@Composable
fun ToneTints(a: Adjust, onChange: (Adjust) -> Unit) {
    Chips {
        listOf("None" to Adjust(), "Teal and orange" to Adjust(darkHue = 195f, darkTint = 0.6f, lightHue = 32f, lightTint = 0.55f), "Golden" to Adjust(darkHue = 18f, darkTint = 0.35f, lightHue = 45f, lightTint = 0.7f),
            "Moonlight" to Adjust(darkHue = 232f, darkTint = 0.7f, lightHue = 200f, lightTint = 0.3f), "Rose" to Adjust(darkHue = 280f, darkTint = 0.4f, lightHue = 345f, lightTint = 0.45f), "Matcha" to Adjust(darkHue = 150f, darkTint = 0.45f, lightHue = 75f, lightTint = 0.4f),
        ).forEach { (n, t) -> Choice(n, a.darkTint == t.darkTint && a.lightTint == t.lightTint && (t.darkTint == 0f || a.darkHue == t.darkHue)) { onChange(a.copy(darkHue = t.darkHue, darkTint = t.darkTint, lightHue = t.lightHue, lightTint = t.lightTint)) } }
    }
    LabeledSlider("Dark parts", a.darkTint, 0f..1f, percent(a.darkTint)) { onChange(a.copy(darkTint = it)) }
    HueTrack("Colour of the dark parts", a.darkHue) { onChange(a.copy(darkHue = it, darkTint = if (a.darkTint == 0f) 0.4f else a.darkTint)) }
    LabeledSlider("Bright parts", a.lightTint, 0f..1f, percent(a.lightTint)) { onChange(a.copy(lightTint = it)) }
    HueTrack("Colour of the bright parts", a.lightHue) { onChange(a.copy(lightHue = it, lightTint = if (a.lightTint == 0f) 0.4f else a.lightTint)) }
}
