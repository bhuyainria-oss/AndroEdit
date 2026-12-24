package com.androedit

import com.androedit.media.ClipGeometry
import com.androedit.media.FaceTracks
import com.androedit.media.GifEncoder
import com.androedit.media.LevelProcessor
import com.androedit.media.MaskRegions
import com.androedit.model.Box
import com.androedit.model.Clip
import com.androedit.model.ColorMatrix34
import com.androedit.model.CoverKey
import com.androedit.model.History
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Looks
import com.androedit.model.Adjust
import com.androedit.model.Project
import com.androedit.model.Ratio
import com.androedit.model.Transition
import com.androedit.ui.lanes
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.abs

class ModelTest {
    private fun clip(ms: Long, speed: Float = 1f) = Clip(uri = "x", sourceMs = ms, width = 1920, height = 1080, speed = speed)

    @Test fun splitKeepsLengthAndSource() {
        val p = Project(clips = listOf(clip(10_000), clip(4_000, speed = 2f)))
        assertEquals(12_000, p.durationMs)
        val s = p.splitAt(11_000)
        assertEquals(3, s.clips.size)
        assertEquals(12_000, s.durationMs)
        assertEquals(2_000, s.clips[1].endMs)
        assertEquals(2_000, s.clips[2].startMs)
        assertEquals("too close to an edge", p, p.splitAt(10_050))
    }

    @Test fun cutOutRemovesTheMiddle() {
        val p = Project(clips = listOf(clip(10_000)))
        val c = p.cutOut(3_000, 5_000)
        assertEquals(8_000, c.durationMs)
        assertEquals(listOf(0L to 3_000L, 5_000L to 10_000L), c.clips.map { it.startMs to it.endMs })
        assertEquals("never empties the project", p, p.cutOut(0, 10_000))
    }

    @Test fun cutOutAcrossClips() {
        val c = Project(clips = listOf(clip(2_000), clip(2_000), clip(2_000))).cutOut(1_000, 5_000)
        assertEquals(2_000, c.durationMs)
        assertEquals(2, c.clips.size)
    }

    @Test fun canvasSizesAreEvenAndKeepShape() {
        for (r in Ratio.entries) for (s in listOf(480, 720, 1080, 2160)) {
            val p = Project(clips = listOf(clip(1_000)), ratio = r)
            val (w, h) = p.canvasSize(s)
            assertTrue("$r $s", w % 2 == 0 && h % 2 == 0 && maxOf(w, h) <= 3840)
            assertEquals(p.aspect, w.toFloat() / h, 0.02f)
        }
    }

    @Test fun transitionsFitInsideShortClips() {
        val p = Project(clips = listOf(clip(300).copy(transition = Transition.FADE, transitionMs = 2_000), clip(5_000)))
        assertEquals(150, p.transitionHalfMs(0))
        assertEquals(0, p.transitionHalfMs(1))
    }

    @Test fun undoMergesOneDrag() {
        val h = History(Project(name = "a"))
        h.push(Project(id = h.current.id, name = "b"))
        h.push(h.current.copy(name = "c"), merge = true)
        h.undo()
        assertEquals("a", h.current.name)
        h.redo()
        assertEquals("c", h.current.name)
        assertFalse(h.canRedo)
    }

    @Test fun projectsSurviveSaving() {
        val p = Project(clips = listOf(clip(1_000)), layers = listOf(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 5, text = "Grüße 🎬")))
        assertEquals(p, Json.decodeFromString<Project>(Json.encodeToString(Project.serializer(), p)))
    }

    @Test fun neutralColourChangesNothing() {
        assertTrue(Looks.matrixFor(Looks.ORIGINAL, 1f, Adjust()).isIdentity)
        assertArrayEquals(floatArrayOf(0.2f, 0.5f, 0.8f), ColorMatrix34.saturation(1f).apply(0.2f, 0.5f, 0.8f), 1e-4f)
        val grey = ColorMatrix34.saturation(0f).apply(0.9f, 0.1f, 0.3f)
        assertEquals(grey[0], grey[2], 1e-4f)
        val order = ColorMatrix34.gain(2f, 2f, 2f).then(ColorMatrix34.gain(1f, 1f, 1f, 0.1f)).apply(0.2f, 0.2f, 0.2f)
        assertEquals("gain first, then lift", 0.5f, order[0], 1e-4f)
    }

    @Test fun maskTurnsBackToStoredOrientation() {
        // Stored 4x3, shown 3x4 after a 90 degree clockwise turn: stored (0,0) is shown at the top right.
        val shown = BooleanArray(12).also { it[2] = true }
        assertEquals(0, MaskRegions.unrotate(shown, 3, 4, 90).indexOf(true))
        // After 270 degrees, stored (0,0) is shown at the bottom left.
        val other = BooleanArray(12).also { it[9] = true }
        assertEquals(0, MaskRegions.unrotate(other, 3, 4, 270).indexOf(true))
        val half = BooleanArray(12).also { it[11] = true }
        assertEquals(0, MaskRegions.unrotate(half, 4, 3, 180).indexOf(true))
    }

    @Test fun separateMarksBecomeSeparateRegions() {
        val w = 1280
        val h = 720
        val m = BooleanArray(w * h)
        fun mark(x0: Int, y0: Int, x1: Int, y1: Int) { for (y in y0 until y1) for (x in x0 until x1) m[y * w + x] = true }
        mark(20, 20, 160, 60)
        mark(1100, 640, 1260, 700)
        mark(1100, 610, 1180, 630)  // close to the second mark, so it joins it
        val r = MaskRegions.split(m, w, h)
        assertEquals(2, r.size)
        assertEquals(m.count { it }, r.sumOf { it.pixels })
        r.forEach { assertTrue(it.x % 2 == 0 && it.y % 2 == 0 && it.w % 2 == 0 && it.h % 2 == 0 && it.x + it.w <= w && it.y + it.h <= h) }
        assertTrue(MaskRegions.window(r) in 6..45)
    }

    @Test fun growReachesDiagonally() {
        val m = BooleanArray(49).also { it[24] = true }
        assertEquals(25, MaskRegions.grow(m, 7, 7, 2).count { it })
    }

    @Test fun soundFades() {
        assertEquals(0f, LevelProcessor.gainAt(0, 1f, 1000, 0, 10_000), 0f)
        assertEquals(1f, LevelProcessor.gainAt(5_000, 1f, 1000, 1000, 10_000), 0f)
        assertEquals(0.5f, LevelProcessor.gainAt(9_500, 1f, 1000, 1000, 10_000), 1e-4f)
    }

    @Test fun gifReadsBack() {
        val w = 120
        val h = 80
        fun frame(k: Int) = IntArray(w * h) { i -> val x = i % w; val y = i / w; (0xFF shl 24) or ((x * 2 + k * 20).coerceAtMost(255) shl 16) or (y * 3 shl 8) or ((x + y) and 255) }
        val out = ByteArrayOutputStream()
        GifEncoder(out, w, h).apply { start(listOf(frame(0), frame(3))); repeat(4) { frame(frame(it), 100) }; finish() }
        val decoded = decodeGif(out.toByteArray(), w, h)
        assertEquals(4, decoded.size)
        decoded.forEachIndexed { k, got ->
            val want = frame(k)
            var err = 0L
            for (i in got.indices) for (s in listOf(16, 8, 0)) err += abs((got[i] shr s and 255) - (want[i] shr s and 255))
            assertTrue("frame $k off by ${err / (3.0 * w * h)}", err / (3.0 * w * h) < 14)
        }
    }

    /** A minimal reader for the files the encoder writes, following the GIF89a specification. */
    private fun decodeGif(d: ByteArray, w: Int, h: Int): List<IntArray> {
        fun u(i: Int) = d[i].toInt() and 255
        assertEquals("GIF89a", String(d, 0, 6))
        val palette = IntArray(256) { (u(13 + it * 3) shl 16) or (u(14 + it * 3) shl 8) or u(15 + it * 3) }
        var at = 13 + 768
        val frames = mutableListOf<IntArray>()
        while (u(at) != 0x3B) {
            if (u(at) == 0x21) { at += 2; while (u(at) != 0) at += u(at) + 1; at++; continue }
            assertEquals(0x2C, u(at))
            at += 10
            assertEquals(8, u(at++))
            val data = ByteArrayOutputStream()
            while (u(at) != 0) { data.write(d, at + 1, u(at)); at += u(at) + 1 }
            at++
            val bytes = data.toByteArray()
            var bit = 0
            fun code(size: Int): Int { var v = 0; for (k in 0 until size) { v = v or ((bytes[bit shr 3].toInt() shr (bit and 7) and 1) shl k); bit++ }; return v }
            val px = ArrayList<Int>(w * h)
            var size = 9
            val table = ArrayList<IntArray>()
            fun reset() { table.clear(); repeat(258) { table += intArrayOf(it) }; size = 9 }
            reset()
            var prev: IntArray? = null
            while (true) {
                val c = code(size)
                if (c == 256) { reset(); prev = null; continue }
                if (c == 257) break
                val p = prev
                val entry = if (c < table.size) table[c] else p!! + p[0]
                if (p != null && table.size < 4096) table += p + entry[0]
                if (table.size == (1 shl size) && size < 12) size++
                entry.forEach { px += palette[it] }
                prev = entry
            }
            assertEquals(w * h, px.size)
            frames += px.toIntArray()
        }
        return frames
    }

    @Test fun faceCoversFollowOneFaceEach() {
        fun k(t: Long, x: Float) = CoverKey(t, x, 0.5f, 0.1f, 0.1f)
        val seen = (0..10).map { i -> val t = i * 160L; t to if (i == 4) listOf(k(t, 0.8f)) else listOf(k(t, 0.2f + i * 0.01f), k(t, 0.8f)) }
        val layers = FaceTracks.link(seen, 0, 2_000, 160)
        assertEquals(2, layers.size)
        val moving = layers.minBy { it.keys.first().x }
        assertEquals("the missed frame is bridged", 0.24f, moving.coverAt(640).x, 0.002f)
    }

    @Test fun positionsFollowCropAndTurn() {
        val c = clip(1_000).copy(rotation = 90)
        val p = Project(clips = listOf(c))
        val k = ClipGeometry.toCanvas(c, p, 0f, 0f, 0.1f, 0.2f, 0)
        assertEquals(1f, k.x, 1e-3f)
        assertEquals(0f, k.y, 1e-3f)
        assertEquals(0.2f, k.w, 1e-3f)
        val cropped = clip(1_000).copy(crop = Box(0.5f, 0f, 1f, 1f))
        assertEquals(0.5f, ClipGeometry.toCanvas(cropped, Project(clips = listOf(cropped)), 0.75f, 0.5f, 0.1f, 0.1f, 0).x, 1e-3f)
    }

    @Test fun overlappingItemsGetTheirOwnRow() {
        val rows = lanes(listOf(0L to 5L, 3L to 8L, 5L to 9L), { it.first }, { it.second })
        assertEquals(listOf(2, 1), rows.map { it.size })
    }
}
