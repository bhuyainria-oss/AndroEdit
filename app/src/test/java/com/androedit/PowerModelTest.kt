package com.androedit

import com.androedit.media.CollageLayouts
import com.androedit.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class PowerModelTest {
    private val clip = Clip(uri = "a", sourceMs = 10_000, width = 1920, height = 1080, hasAudio = true)

    @Test fun trackedLayersMoveEvenly() {
        val l = Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 1000, poses = listOf(Pose(0, x = 0f), Pose(1000, x = 1f)))
        assertEquals(0.156f, l.at(250).x, 0.01f)
        assertEquals(0.25f, l.copy(tracked = true).at(250).x, 0.001f)
    }

    @Test fun masksHaveAnInsideAndAnOutside() {
        for (s in MaskShape.entries.drop(1) - MaskShape.LINE) {
            val m = Mask(s, size = 0.6f, feather = 0.01f)
            assertEquals("$s centre", 1f, m.at(0.5f, 0.5f, 1.5f), 0.01f)
            assertEquals("$s corner", 0f, m.at(0.99f, 0.99f, 1.5f), 0.01f)
            assertEquals("$s inverted", 0f, m.copy(invert = true).at(0.5f, 0.5f, 1.5f), 0.01f)
        }
    }

    @Test fun renderingCanBeTakenBack() {
        val c = clip.copy(startMs = 2_000, endMs = 6_000, speed = 0.5f, poses = listOf(Pose(3_000)))
        val steady = c.steadiedAs("b", 4_000, true)
        assertEquals(c.durationMs, steady.durationMs)
        assertEquals(1_000L, steady.poses[0].atMs)
        assertEquals(c, steady.unrendered())
        val smooth = c.smoothedAs("c", 8_000, 30f, true)
        assertEquals(1f, smooth.speed)
        assertEquals(c.durationMs, smooth.durationMs)
        val trimmed = smooth.copy(startMs = 2_000, endMs = 6_000).unrendered()
        assertEquals(3_000.0, trimmed.startMs.toDouble(), 2.0)
        assertEquals(5_000.0, trimmed.endMs.toDouble(), 2.0)
        assertEquals("a", steady.copy(uri = "x").unrendered().uri)
        assertEquals(setOf("a", "b"), Project(clips = listOf(steady)).files)
    }

    @Test fun cutsLandOnBeats() {
        val beats = (1..40).map { it * 500L }
        val p = Project(clips = listOf(clip.copy(endMs = 2_300), clip.copy(id = "2", endMs = 1_700), clip.copy(id = "3", endMs = 3_100)))
        val cut = p.cutToBeats(beats)
        for (i in 1..3) assertTrue("cut $i at ${cut.clipStart(i)}", beats.any { abs(it - cut.clipStart(i)) <= 2 })
    }

    @Test fun beatsAreFound() {
        val pcm = FloatArray(16_000 * 12) { i -> val t = i % 8_000; if (t < 900) (sin(i * 0.35) * (1 - t / 900.0) * 0.8).toFloat() else 0f }
        assertEquals(120.0, Beats.tempo(Beats.find(pcm)).toDouble(), 3.0)
    }

    @Test fun singingInTheMiddleIsSeparated() {
        val rate = 48_000
        fun left(keep: Boolean): Pair<Double, Double> {
            val s = VocalSplit(keep, rate)
            var voice = 0.0; var side = 0.0; var n = 0
            for (i in 0 until rate * 2) {
                val v = 0.4f * sin(2 * PI * 700 * i / rate).toFloat()
                val g = 0.4f * sin(2 * PI * 2_500 * i / rate).toFloat()
                s.push(v + g, v - g) { l, r -> if (++n > 20_000) { voice += abs(l + r) / 2.0; side += abs(l - r) / 2.0 } }
            }
            return voice to side
        }
        val (v1, s1) = left(true)
        val (v2, s2) = left(false)
        assertTrue("$v1 $s1 $v2 $s2", v1 > s1 * 4 && s2 > v2 * 4)
    }

    @Test fun voicesStayInBounds() {
        for (fx in VoiceFx.entries) { val d = VoiceDsp(fx, 48_000); for (i in 0 until 48_000) { val y = d.run(0.8f * sin(i * 0.03f)); assertTrue("$fx", y.isFinite() && abs(y) < 4f) } }
    }

    @Test fun gradesAndTables() {
        val c = floatArrayOf(0.2f, 0.5f, 0.8f)
        Grade(Looks.matrixFor(Looks.ORIGINAL, 1f, Adjust()), Adjust()).also { assertTrue(it.isIdentity); it.apply(c) }
        assertEquals(0.5f, c[1], 0.002f)
        val t = Curves.table(listOf(CurveKnot(0f, 0f), CurveKnot(0.3f, 0.1f), CurveKnot(0.6f, 0.9f), CurveKnot(1f, 1f)))
        assertTrue(t.toList().zipWithNext().all { (a, b) -> b >= a - 1e-5f })
        val cube = Cube.parse("TITLE \"x\"\nLUT_3D_SIZE 2\n" + (0..7).joinToString("\n") { "${1 - (it and 1)} ${it shr 1 and 1} ${it shr 2}" })
        val q = floatArrayOf(0.25f, 0.5f, 1f).also(cube::sample)
        assertEquals(0.75f, q[0], 0.001f)
        assertEquals(1f, q[2], 0.001f)
    }

    @Test fun subtitlesGoOutAndComeBack() {
        val l = listOf(Layer(kind = LayerKind.TEXT, startMs = 1_250, endMs = 3_004, text = "Hello, you", caption = true))
        val back = Captions.fromSrt(Captions.toSrt(l), CaptionStyle.CLEAN, 60_000).single()
        assertEquals(Triple(1_250L, 3_004L, "Hello, you"), Triple(back.startMs, back.endMs, back.text))
        assertEquals(1, Captions.fromSrt("WEBVTT\n\n00:01.000 --> 00:02.500 line:90%\n<b>Hi</b>", CaptionStyle.CLEAN, 60_000).size)
    }

    @Test fun collagesFillTheirPage() {
        for (n in 1..CollageLayouts.MOST) CollageLayouts.forCount(n).forEachIndexed { i, l ->
            assertEquals("$n pictures, layout $i", n, l.size)
            assertEquals("$n pictures, layout $i", 1f, l.sumOf { (it.width * it.height).toDouble() }.toFloat(), 0.001f)
        }
    }

    @Test fun textStylesTitlesAndTemplates() {
        val l = Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 2_000, text = "x", x = 0.2f, size = 0.3f)
        for (p in TextStyles.presets) { val o = p.on(l); assertEquals(listOf(l.id, l.x, l.size, l.text), listOf(o.id, o.x, o.size, o.text)) }
        for (t in TextStyles.titles) for (long in listOf(600L, 3_000L, 9_000L)) assertTrue(t.label, TextStyles.title(t, 100, 100 + long).all { it.startMs >= 100 && it.endMs <= 100 + long && it.endMs > it.startMs })
        assertEquals(44, Template.builtIn.size)
        assertEquals(Template.builtIn.map { it.id }.sorted(), Template.shelves.flatMap { it.second }.sorted())
        assertEquals(44, Template.builtIn.map { it.id }.toSet().size)
        for (t in Template.builtIn) { val p = t.fill(listOf(clip)); assertTrue(t.id, p.durationMs > 3_000 && p.layers.all { it.startMs < p.durationMs }) }
    }
}
