package com.androedit.media

import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min

/** A small animated GIF writer with one shared palette and ordered dithering. */
class GifEncoder(private val out: OutputStream, private val width: Int, private val height: Int) {
    private lateinit var palette: IntArray
    private val nearest = ByteArray(32 * 32 * 32)

    /** Picks the 256 colours from sample frames. Call this before [frame]. */
    fun start(samples: List<IntArray>) {
        palette = medianCut(samples, 256)
        for (i in nearest.indices) {
            val r = ((i shr 10) and 31) * 255 / 31
            val g = ((i shr 5) and 31) * 255 / 31
            val b = (i and 31) * 255 / 31
            var best = Int.MAX_VALUE
            for (p in palette.indices) {
                val dr = r - (palette[p] shr 16 and 255)
                val dg = g - (palette[p] shr 8 and 255)
                val db = b - (palette[p] and 255)
                val d = 2 * dr * dr + 4 * dg * dg + db * db
                if (d < best) { best = d; nearest[i] = p.toByte() }
            }
        }
        out.write("GIF89a".toByteArray())
        short(width); short(height)
        out.write(0xF7); out.write(0); out.write(0)
        for (i in 0 until 256) { val c = palette.getOrElse(i) { 0 }; out.write(c shr 16 and 255); out.write(c shr 8 and 255); out.write(c and 255) }
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11)); out.write("NETSCAPE2.0".toByteArray())
        out.write(byteArrayOf(3, 1, 0, 0, 0))
    }

    fun frame(argb: IntArray, delayMs: Int) {
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0)); short(max(2, delayMs / 10)); out.write(0); out.write(0)
        out.write(0x2C); short(0); short(0); short(width); short(height); out.write(0)
        val index = ByteArray(argb.size)
        for (i in argb.indices) {
            val d = BAYER[(i / width and 3) * 4 + (i % width and 3)] - 7
            fun ch(v: Int) = min(31, max(0, (v and 255) + d) * 31 / 255)
            index[i] = nearest[(ch(argb[i] shr 16) shl 10) or (ch(argb[i] shr 8) shl 5) or ch(argb[i])]
        }
        lzw(index)
    }

    fun finish() { out.write(0x3B); out.flush() }

    private fun short(v: Int) { out.write(v and 255); out.write(v shr 8 and 255) }

    private fun lzw(data: ByteArray) {
        out.write(8)
        val block = ByteArray(255)
        var fill = 0
        var acc = 0
        var bits = 0
        fun flushBlock() { if (fill > 0) { out.write(fill); out.write(block, 0, fill); fill = 0 } }
        fun emit(code: Int, size: Int) {
            acc = acc or (code shl bits)
            bits += size
            while (bits >= 8) {
                block[fill++] = acc.toByte()
                if (fill == 255) flushBlock()
                acc = acc ushr 8
                bits -= 8
            }
        }
        val clear = 256
        val keys = IntArray(HASH) { -1 }
        val codes = IntArray(HASH)
        var next = 258
        var size = 9
        emit(clear, size)
        var prefix = data[0].toInt() and 255
        for (i in 1 until data.size) {
            val c = data[i].toInt() and 255
            val key = (prefix shl 8) or c
            var slot = (key * 40503 ushr 4) % HASH
            if (slot < 0) slot += HASH
            while (keys[slot] != -1 && keys[slot] != key) slot = (slot + 1) % HASH
            if (keys[slot] == key) { prefix = codes[slot]; continue }
            emit(prefix, size)
            if (next < 4096) {
                keys[slot] = key
                codes[slot] = next
                if (next == (1 shl size) && size < 12) size++
                next++
            } else {
                emit(clear, size)
                keys.fill(-1)
                next = 258
                size = 9
            }
            prefix = c
        }
        emit(prefix, size)
        if (next == (1 shl size) && size < 12) size++
        emit(257, size)
        if (bits > 0) { block[fill++] = acc.toByte() }
        flushBlock()
        out.write(0)
    }

    companion object {
        private const val HASH = 9973
        private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

        fun medianCut(samples: List<IntArray>, count: Int): IntArray {
            val hist = HashMap<Int, Int>()
            for (s in samples) for (i in s.indices step 3) {
                val c = s[i] and 0xF8FCF8
                hist[c] = (hist[c] ?: 0) + 1
            }
            class Bin(val colours: List<Map.Entry<Int, Int>>) {
                val weight = colours.sumOf { it.value }
                val spread = IntArray(3) { k -> val sh = 16 - 8 * k; colours.maxOf { it.key shr sh and 255 } - colours.minOf { it.key shr sh and 255 } }
                val axis = spread.indices.maxBy { spread[it] }
                val score = if (colours.size < 2) -1.0 else spread[axis].toDouble() * Math.sqrt(weight.toDouble())
            }
            if (hist.isEmpty()) return intArrayOf(0)
            val bins = mutableListOf(Bin(hist.entries.toList()))
            while (bins.size < count) {
                val b = bins.maxBy { it.score }
                if (b.score < 0) break
                bins.remove(b)
                val sorted = b.colours.sortedBy { it.key shr (16 - 8 * b.axis) and 255 }
                var acc = 0
                var cut = 1
                for (i in sorted.indices) { acc += sorted[i].value; if (acc >= b.weight / 2) { cut = (i + 1).coerceIn(1, sorted.size - 1); break } }
                bins += Bin(sorted.subList(0, cut))
                bins += Bin(sorted.subList(cut, sorted.size))
            }
            return bins.map { b ->
                fun avg(sh: Int) = (b.colours.sumOf { (it.key shr sh and 255).toLong() * it.value } / b.weight).toInt()
                (avg(16) shl 16) or (avg(8) shl 8) or avg(0)
            }.toIntArray()
        }
    }
}
