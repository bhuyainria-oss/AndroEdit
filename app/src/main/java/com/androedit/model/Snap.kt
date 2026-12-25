package com.androedit.model

import kotlin.math.abs

/** Pulls times to nearby edges. */
object Snap {
    /** Places worth snapping to, leaving out the item being moved. */
    fun points(p: Project, playheadMs: Long, except: String? = null): List<Long> = buildList {
        add(0L)
        add(playheadMs)
        var t = 0L
        p.clips.forEach { t += it.durationMs; add(t) }
        p.sounds.forEach { addAll(it.beatsAt(p.durationMs)) }
        p.layers.forEach { if (it.id != except) { add(it.startMs); add(it.endMs) } }
        p.sounds.forEach { if (it.id != except) { add(it.atMs); if (!it.loop) add(it.atMs + it.durationMs) } }
    }

    /** The nearest point within [reach], or null. */
    fun to(ms: Long, points: List<Long>, reach: Long): Long? = points.minByOrNull { abs(it - ms) }?.takeIf { abs(it - ms) <= reach }

    /** For something with a start and an end: how far to shift it so that one of them lands on a point. */
    fun shift(startMs: Long, endMs: Long, points: List<Long>, reach: Long): Long? {
        val a = to(startMs, points, reach)?.minus(startMs)
        val b = to(endMs, points, reach)?.minus(endMs)
        return listOfNotNull(a, b).minByOrNull { abs(it) }
    }
}

/** Where a dragged item lands among items of these widths. [centre] is the middle of the dragged item. */
fun dropIndex(widths: List<Float>, centre: Float): Int {
    var x = 0f
    widths.forEachIndexed { i, w -> x += w; if (centre < x) return i }
    return widths.lastIndex
}
