package com.androedit.media

import kotlin.math.max
import kotlin.math.min

/** One area to clean, with enough surroundings for the engine to work from. */
class MaskRegion(val x: Int, val y: Int, val w: Int, val h: Int, val mask: ByteArray, val pixels: Int)

/** Splits a painted mask into separate areas, so two marks in opposite corners stay cheap to process. */
object MaskRegions {
    const val AVOID: Byte = 128.toByte()
    const val FILL: Byte = 255.toByte()

    /** Grows every marked pixel by [r] in each direction. */
    fun grow(mask: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        if (r <= 0) return mask.copyOf()
        val wide = BooleanArray(mask.size)
        for (y in 0 until h) {
            var last = -1_000_000
            for (x in 0 until w) { if (mask[y * w + x]) last = x; if (x - last <= r) wide[y * w + x] = true }
            last = 1_000_000
            for (x in w - 1 downTo 0) { if (mask[y * w + x]) last = x; if (last - x <= r) wide[y * w + x] = true }
        }
        val out = BooleanArray(mask.size)
        for (x in 0 until w) {
            var last = -1_000_000
            for (y in 0 until h) { if (wide[y * w + x]) last = y; if (y - last <= r) out[y * w + x] = true }
            last = 1_000_000
            for (y in h - 1 downTo 0) { if (wide[y * w + x]) last = y; if (last - y <= r) out[y * w + x] = true }
        }
        return out
    }

    /** Turns a mask drawn on the upright picture back to how the frames are stored. */
    fun unrotate(mask: BooleanArray, w: Int, h: Int, rotation: Int): BooleanArray {
        if (rotation == 0) return mask
        val (sw, sh) = if (rotation == 180) w to h else h to w
        return BooleanArray(mask.size) { i ->
            val x = i % sw
            val y = i / sw
            when (rotation) {
                90 -> mask[x * w + (sh - 1 - y)]
                180 -> mask[(h - 1 - y) * w + (w - 1 - x)]
                else -> mask[(sw - 1 - x) * w + y]
            }
        }
    }

    fun split(mask: BooleanArray, w: Int, h: Int): List<MaskRegion> {
        // Connected areas on a coarse grid; marks closer than a cell or two belong together.
        val cell = max(8, min(w, h) / 40)
        val gw = (w + cell - 1) / cell
        val gh = (h + cell - 1) / cell
        val used = BooleanArray(gw * gh)
        for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x]) used[(y / cell) * gw + x / cell] = true
        val seen = BooleanArray(gw * gh)
        val boxes = mutableListOf<IntArray>()
        for (s in used.indices) {
            if (!used[s] || seen[s]) continue
            val queue = ArrayDeque(listOf(s))
            seen[s] = true
            val b = intArrayOf(w, h, 0, 0)
            while (queue.isNotEmpty()) {
                val c = queue.removeFirst()
                val cx = c % gw
                val cy = c / gw
                for (y in cy * cell until min(h, (cy + 1) * cell)) for (x in cx * cell until min(w, (cx + 1) * cell)) {
                    if (mask[y * w + x]) { b[0] = min(b[0], x); b[1] = min(b[1], y); b[2] = max(b[2], x + 1); b[3] = max(b[3], y + 1) }
                }
                for (j in -2..2) for (i in -2..2) {
                    val nx = cx + i
                    val ny = cy + j
                    if (nx !in 0 until gw || ny !in 0 until gh) continue
                    val n = ny * gw + nx
                    if (used[n] && !seen[n]) { seen[n] = true; queue.addLast(n) }
                }
            }
            boxes += b
        }
        // Overlapping boxes would each fill part of the other, so they are joined.
        var merged = true
        while (merged) {
            merged = false
            loop@ for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                val a = boxes[i]
                val b = boxes[j]
                if (a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3]) {
                    boxes[i] = intArrayOf(min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3]))
                    boxes.removeAt(j)
                    merged = true
                    break@loop
                }
            }
        }
        return boxes.map { b ->
            val bw = b[2] - b[0]
            val bh = b[3] - b[1]
            val pad = max(72, (0.9f * max(bh, min(bw, bh * 2))).toInt())
            val x0 = max(0, b[0] - pad) and 1.inv()
            val y0 = max(0, b[1] - pad) and 1.inv()
            val x1 = min(w, b[2] + pad) and 1.inv()
            val y1 = min(h, b[3] + pad) and 1.inv()
            val rw = x1 - x0
            val rh = y1 - y0
            var n = 0
            val m = ByteArray(rw * rh)
            for (y in 0 until rh) for (x in 0 until rw) {
                val fx = x + x0
                val fy = y + y0
                if (!mask[fy * w + fx]) continue
                val own = fx in b[0] until b[2] && fy in b[1] until b[3]
                m[y * rw + x] = if (own) FILL else AVOID
                if (own) n++
            }
            MaskRegion(x0, y0, rw, rh, m, n)
        }
    }

    /** Frames to search each way, limited by memory. */
    fun window(regions: List<MaskRegion>, budgetBytes: Long = 210L * 1024 * 1024): Int {
        val perFrame = regions.sumOf { it.w.toLong() * it.h * 15 / 2 }
        return (budgetBytes / max(1, perFrame) / 2).toInt().coerceIn(6, 60)
    }
}
