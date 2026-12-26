package com.androedit.model

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

@Serializable
data class CurveKnot(val x: Float, val y: Float)

/** Tone curves. An empty list leaves its channel alone. */
@Serializable
data class Curves(val all: List<CurveKnot> = emptyList(), val red: List<CurveKnot> = emptyList(), val green: List<CurveKnot> = emptyList(), val blue: List<CurveKnot> = emptyList()) {
    val isFlat get() = listOf(all, red, green, blue).all { c -> c.all { abs(it.x - it.y) < 1e-3f } }

    companion object {
        val START = listOf(CurveKnot(0f, 0f), CurveKnot(0.25f, 0.25f), CurveKnot(0.5f, 0.5f), CurveKnot(0.75f, 0.75f), CurveKnot(1f, 1f))

        /** A smooth curve through the knots that never overshoots them (Fritsch and Carlson). */
        fun table(knots: List<CurveKnot>, size: Int = 256): FloatArray {
            if (knots.size < 2) return FloatArray(size) { it / (size - 1f) }
            val k = knots.sortedBy { it.x }
            val n = k.size
            val d = FloatArray(n - 1) { (k[it + 1].y - k[it].y) / max(1e-4f, k[it + 1].x - k[it].x) }
            val m = FloatArray(n) { i -> if (i == 0) d[0] else if (i == n - 1) d[n - 2] else if (d[i - 1] * d[i] <= 0) 0f else (d[i - 1] + d[i]) / 2 }
            for (i in 0 until n - 1) {
                if (abs(d[i]) < 1e-6f) { m[i] = 0f; m[i + 1] = 0f; continue }
                val a = m[i] / d[i]
                val b = m[i + 1] / d[i]
                val s = a * a + b * b
                if (s > 9) { val t = 3 / kotlin.math.sqrt(s); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i] }
            }
            return FloatArray(size) { p ->
                val x = p / (size - 1f)
                val i = k.indexOfLast { it.x <= x }.coerceIn(0, n - 2)
                if (x <= k[0].x) return@FloatArray k[0].y
                if (x >= k[n - 1].x) return@FloatArray k[n - 1].y
                val h = k[i + 1].x - k[i].x
                val t = (x - k[i].x) / h
                val t2 = t * t
                val t3 = t2 * t
                ((2 * t3 - 3 * t2 + 1) * k[i].y + (t3 - 2 * t2 + t) * h * m[i] + (-2 * t3 + 3 * t2) * k[i + 1].y + (t3 - t2) * h * m[i + 1]).coerceIn(0f, 1f)
            }
        }
    }
}

/** Changes to one range of colours. Each value runs from -1 to 1. */
@Serializable
data class Band(val hue: Float = 0f, val sat: Float = 0f, val light: Float = 0f)

/** A three-dimensional colour table, as found in .cube files. Red changes fastest. */
class Cube(val n: Int, val v: FloatArray) {
    fun sample(c: FloatArray) {
        val x = c[0].coerceIn(0f, 1f) * (n - 1)
        val y = c[1].coerceIn(0f, 1f) * (n - 1)
        val z = c[2].coerceIn(0f, 1f) * (n - 1)
        val i = min(n - 2, x.toInt())
        val j = min(n - 2, y.toInt())
        val k = min(n - 2, z.toInt())
        val fx = x - i
        val fy = y - j
        val fz = z - k
        for (ch in 0..2) {
            fun at(a: Int, b: Int, d: Int) = v[((k + d) * n * n + (j + b) * n + i + a) * 3 + ch]
            fun row(b: Int, d: Int) = at(0, b, d) * (1 - fx) + at(1, b, d) * fx
            c[ch] = (row(0, 0) * (1 - fy) + row(1, 0) * fy) * (1 - fz) + (row(0, 1) * (1 - fy) + row(1, 1) * fy) * fz
        }
    }

    companion object {
        fun parse(text: String): Cube {
            var n = 0
            var low = floatArrayOf(0f, 0f, 0f)
            var high = floatArrayOf(1f, 1f, 1f)
            val out = ArrayList<Float>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("TITLE")) continue
                val p = line.split(Regex("\\s+"))
                when {
                    p[0] == "LUT_3D_SIZE" -> n = p[1].toInt()
                    p[0] == "LUT_1D_SIZE" -> throw IllegalArgumentException("This file holds curves, not a 3D colour table.")
                    p[0] == "DOMAIN_MIN" -> low = FloatArray(3) { p[it + 1].toFloat() }
                    p[0] == "DOMAIN_MAX" -> high = FloatArray(3) { p[it + 1].toFloat() }
                    p[0][0].isLetter() -> Unit
                    p.size >= 3 -> for (i in 0..2) out += p[i].toFloat()
                }
            }
            require(n in 2..65 && out.size == n * n * n * 3) { "This isn't a complete .cube colour table." }
            require(low.all { it == 0f } && high.all { it == 1f }) { "This colour table uses a range that isn't supported." }
            return Cube(n, out.toFloatArray())
        }
    }
}

/** Everything that changes a pixel's colour by itself, in one place. The GPU, the thumbnails and the photo editor all use it. */
class Grade(private val matrix: ColorMatrix34, private val a: Adjust, private val curves: Curves = Curves(), private val bands: List<Band> = emptyList(), private val cube: Cube? = null) {
    private val hasBands = bands.any { it != Band() }
    private val hasCurves = !curves.isFlat

    /** True when [matrix] says it all, so no table is needed. */
    val isLinear = !hasBands && !hasCurves && cube == null && a.exposure == 0f && a.highlights == 0f && a.shadows == 0f && a.vibrance == 0f &&
        a.whites == 0f && a.blacks == 0f && a.hue == 0f && a.darkTint == 0f && a.lightTint == 0f
    private val turn = turned(a.hue)
    private val darkCast = cast(a.darkHue)
    private val lightCast = cast(a.lightHue)
    val isIdentity = isLinear && matrix.isIdentity
    val linear get() = matrix
    private val all = Curves.table(curves.all)
    private val each = listOf(curves.red, curves.green, curves.blue).map { Curves.table(it) }

    /** Changes [c], three values from 0 to 1, in place. */
    fun apply(c: FloatArray) {
        cube?.sample(c)
        val m = matrix.apply(c[0], c[1], c[2])
        for (i in 0..2) c[i] = m[i].coerceIn(0f, 1f)
        if (a.exposure != 0f) { val g = 2f.pow(a.exposure * 1.6f); for (i in 0..2) c[i] = 1 - (1 - (c[i].pow(2.2f) * g).let { if (it < 0.8f) it else 0.8f + 0.2f * (1 - 1 / (1 + (it - 0.8f) * 5)) }.pow(1 / 2.2f)).coerceIn(0f, 1f) }
        if (a.highlights != 0f || a.shadows != 0f) {
            val y = luma(c)
            val s = (1 - y).pow(2) * y * 3.2f * a.shadows * 0.55f
            val h = y * y * (1 - y) * 3.2f * a.highlights * 0.55f
            val to = (y + s + h).coerceIn(0f, 1f)
            val k = if (y > 1e-4f) to / y else 1f
            // Half scaling, half shifting: scaling alone oversaturates shadows.
            for (i in 0..2) c[i] = (0.5f * c[i] * k + 0.5f * (c[i] + to - y)).coerceIn(0f, 1f)
        }
        if (a.whites != 0f || a.blacks != 0f) {
            // Only the ends move; the middle stays where it is.
            val y = luma(c)
            val up = y * y * y * a.whites * 0.24f
            val down = (1 - y).pow(3) * a.blacks * 0.20f
            for (i in 0..2) c[i] = (c[i] + up * (0.4f + 0.6f * c[i]) + down).coerceIn(0f, 1f)
        }
        if (a.hue != 0f) {
            val r = c[0]; val g = c[1]; val b = c[2]
            for (i in 0..2) c[i] = (turn[i * 3] * r + turn[i * 3 + 1] * g + turn[i * 3 + 2] * b).coerceIn(0f, 1f)
        }
        if (a.darkTint != 0f || a.lightTint != 0f) {
            val y = luma(c)
            val d = (1 - y) * (1 - y) * a.darkTint * 0.42f
            val l = y * y * a.lightTint * 0.42f
            for (i in 0..2) c[i] = (c[i] + d * darkCast[i] + l * lightCast[i]).coerceIn(0f, 1f)
        }
        if (a.vibrance != 0f) {
            val top = max(c[0], max(c[1], c[2]))
            val sat = if (top <= 0) 0f else (top - min(c[0], min(c[1], c[2]))) / top
            val y = luma(c)
            val k = 1 + a.vibrance * (1 - sat) * 0.9f
            for (i in 0..2) c[i] = (y + (c[i] - y) * k).coerceIn(0f, 1f)
        }
        if (hasCurves) for (i in 0..2) c[i] = look(each[i], look(all, c[i]))
        if (hasBands) band(c)
    }

    private fun luma(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
    private fun look(t: FloatArray, v: Float): Float {
        val p = v.coerceIn(0f, 1f) * (t.size - 1)
        val i = min(t.size - 2, p.toInt())
        return t[i] + (t[i + 1] - t[i]) * (p - i)
    }

    private fun band(c: FloatArray) {
        val top = max(c[0], max(c[1], c[2]))
        val low = min(c[0], min(c[1], c[2]))
        val d = top - low
        if (d < 0.004f) return
        var h = when (top) { c[0] -> ((c[1] - c[2]) / d + 6) % 6; c[1] -> (c[2] - c[0]) / d + 2; else -> (c[0] - c[1]) / d + 4 } * 60
        var l = (top + low) / 2
        var s = d / (1 - abs(2 * l - 1)).coerceAtLeast(1e-4f)
        // The two nearest colour ranges share each hue, so there are no visible steps between them.
        val i = HUES.indexOfLast { it <= h }.let { if (it < 0) HUES.lastIndex else it }
        val next = (i + 1) % HUES.size
        val span = (HUES[next] - HUES[i] + 360) % 360
        val t = ((h - HUES[i] + 360) % 360) / span
        val w = t * t * (3 - 2 * t)
        val p = bands.getOrElse(i) { Band() }
        val q = bands.getOrElse(next) { Band() }
        // Greys have no real hue, so they are left alone.
        val sure = min(1f, d * 5)
        h = (h + (p.hue * (1 - w) + q.hue * w) * 45 * sure + 360) % 360
        val more = (p.sat * (1 - w) + q.sat * w) * sure
        s = if (more < 0) s * (1 + more) else s + (1 - s) * s * more * 1.2f
        val lift = (p.light * (1 - w) + q.light * w) * sure * min(1f, s * 1.5f) * 0.5f
        l = if (lift < 0) l * (1 + lift) else l + (1 - l) * lift
        s = s.coerceIn(0f, 1f)
        val ch = (1 - abs(2 * l - 1)) * s
        val x = ch * (1 - abs((h / 60) % 2 - 1))
        val m = l - ch / 2
        val (r, g, b) = when ((h / 60).toInt()) { 0 -> Triple(ch, x, 0f); 1 -> Triple(x, ch, 0f); 2 -> Triple(0f, ch, x); 3 -> Triple(0f, x, ch); 4 -> Triple(x, 0f, ch); else -> Triple(ch, 0f, x) }
        c[0] = r + m; c[1] = g + m; c[2] = b + m
    }

    /** The whole grade as an [n] x [n] x [n] table in bytes (RGBA), blue planes side by side: x is red plus blue times n, y is green. */
    fun tiles(n: Int = SIZE): ByteArray {
        val out = ByteArray(n * n * n * 4)
        val c = FloatArray(3)
        for (g in 0 until n) for (b in 0 until n) for (r in 0 until n) {
            c[0] = r / (n - 1f); c[1] = g / (n - 1f); c[2] = b / (n - 1f)
            apply(c)
            val o = (g * n * n + b * n + r) * 4
            for (i in 0..2) out[o + i] = (c[i] * 255 + 0.5f).toInt().coerceIn(0, 255).toByte()
            out[o + 3] = -1
        }
        return out
    }

    companion object {
        /** A turn around the grey axis that keeps brightness about the same. */
        private fun turned(hue: Float): FloatArray {
            val t = hue * Math.PI.toFloat()
            val c = kotlin.math.cos(t)
            val s = kotlin.math.sin(t)
            val r = 0.213f
            val g = 0.715f
            val b = 0.072f
            return floatArrayOf(
                r + c * (1 - r) - s * r, g - c * g - s * g, b - c * b + s * (1 - b),
                r - c * r + s * 0.143f, g + c * (1 - g) + s * 0.14f, b - c * b - s * 0.283f,
                r - c * r - s * (1 - r), g - c * g + s * g, b + c * (1 - b) + s * b,
            )
        }

        /** A pure colour with its brightness taken out, so tinting doesn't lighten or darken. */
        private fun cast(hue: Float): FloatArray {
            fun ch(n: Float): Float { val k = (n + hue / 60) % 6; return 1 - max(0f, min(1f, min(k, 4 - k))) }
            val c = floatArrayOf(ch(5f), ch(3f), ch(1f))
            val y = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
            return FloatArray(3) { c[it] - y }
        }

        const val SIZE = 33
        val HUES = floatArrayOf(0f, 30f, 60f, 120f, 180f, 230f, 275f, 320f)
        val BAND_NAMES = listOf("Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Pink")
        val BAND_COLOURS = listOf(0xFFE5484D, 0xFFF08A3C, 0xFFF2CB46, 0xFF4FB866, 0xFF3FC1C0, 0xFF4B7BEC, 0xFF9A66E0, 0xFFE562B0)
    }
}
