package com.androedit

import com.androedit.media.ExportOptions
import com.androedit.media.Exporter
import com.androedit.media.PictureCutout
import com.androedit.media.ScreenColour
import com.androedit.model.CaptionStyle
import com.androedit.model.Captions
import com.androedit.model.Clip
import com.androedit.model.CurvePoint
import com.androedit.model.Cutout
import com.androedit.model.KeyMode
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Pose
import com.androedit.model.Poses
import com.androedit.model.Project
import com.androedit.model.Snap
import com.androedit.model.Sound
import com.androedit.model.SpeedShape
import com.androedit.model.Template
import com.androedit.model.TimeMap
import com.androedit.model.Word
import com.androedit.model.dropIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class UpgradeTest {
    private fun clip(ms: Long = 10_000, uri: String = "v") = Clip(uri = uri, sourceMs = ms, width = 1920, height = 1080, hasAudio = true)

    @Test fun speedCurvesConvertTimeBothWays() {
        for (shape in SpeedShape.entries) {
            val t = TimeMap(8_000, 1f, shape.points)
            assertEquals(0, t.toSource(0))
            assertEquals(8_000, t.toSource(t.totalMs))
            var last = -1L
            for (ms in 0..t.totalMs step 37) {
                val s = t.toSource(ms)
                assertTrue(s >= last); last = s
                assertTrue("${shape.name} at $ms", abs(t.toTimeline(s) - ms) <= 2 + 1 / shape.speeds.min())
            }
        }
        assertEquals(4_000, TimeMap(8_000, 2f, emptyList()).totalMs)
    }

    @Test fun splittingACurvedClipKeepsItsLengthAndSpeeds() {
        val p = Project(clips = listOf(clip().copy(curve = SpeedShape.MOMENT.points)))
        val cut = p.splitAt(p.durationMs / 3)
        assertEquals(2, cut.clips.size)
        assertEquals(p.durationMs.toDouble(), cut.durationMs.toDouble(), p.durationMs * 0.03)
        assertEquals(cut.clips[0].curve.last().speed, cut.clips[1].curve.first().speed, 0.01f)
        assertEquals(1f, cut.clips[1].curve.last().at, 0.001f)
    }

    @Test fun keyframesEaseAndHoldAtTheEnds() {
        val k = listOf(Pose(1000, x = 0.2f, size = 1f), Pose(3000, x = 0.8f, size = 4f))
        assertEquals(0.2f, Poses.at(k, 0)!!.x, 1e-4f)
        assertEquals(0.5f, Poses.at(k, 2000)!!.x, 1e-3f)
        assertEquals(2f, Poses.at(k, 2000)!!.size, 1e-3f)
        assertEquals(0.8f, Poses.at(k, 9000)!!.x, 1e-4f)
        assertEquals(2, Poses.put(k, Pose(1040, x = 0f)).size)
        assertEquals(3, Poses.put(k, Pose(1500)).size)
        assertNull(Poses.at(emptyList(), 0))
    }

    @Test fun movingAnAnimatedLayerChangesOnlyTheKeyframe() {
        val l = Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 4000, x = 0.5f)
        assertTrue(l.placed(1000) { it.copy(x = 0.9f) }.poses.isEmpty())
        val a = l.copy(poses = listOf(Pose(0, x = 0.1f, size = l.size))).placed(2000) { it.copy(x = 0.9f) }
        assertEquals(2, a.poses.size)
        assertEquals(0.1f, a.at(0).x, 1e-4f)
        assertEquals(0.9f, a.at(2000).x, 1e-4f)
        assertEquals(500L, a.shifted(500).poses.first().atMs)
    }

    @Test fun clipKeyframesStayOnTheirMomentWhenTheSpeedChanges() {
        val c = clip().copy(poses = listOf(Pose(2000, size = 1f), Pose(6000, size = 2f)))
        assertEquals(2f, c.poseAt(6000).size, 1e-3f)
        assertEquals(2f, c.copy(speed = 2f).poseAt(3000).size, 1e-3f)
    }

    @Test fun snappingPullsOnlyWhenClose() {
        val p = Project(clips = listOf(clip(3000), clip(4000)), sounds = listOf(Sound(id = "s", uri = "a", name = "a", sourceMs = 1000, atMs = 500)))
        val points = Snap.points(p, 1234, "s")
        assertEquals(3000L, Snap.to(3050, points, 80))
        assertNull(Snap.to(3200, points, 80))
        assertTrue(500L !in points)
        // The end is the closer edge here.
        assertEquals(-20L, Snap.shift(2020, 3020, points, 80))
        assertEquals(0, dropIndex(listOf(50f, 50f, 50f), -10f))
        assertEquals(1, dropIndex(listOf(50f, 50f, 50f), 60f))
        assertEquals(2, dropIndex(listOf(50f, 50f, 50f), 400f))
    }

    @Test fun freezeAddsAStillAndLengthensTheProject() {
        val p = Project(clips = listOf(clip(6000)))
        val f = p.freezeAt(2500, "still")
        assertEquals(3, f.clips.size)
        assertTrue(f.clips[1].isImage)
        assertEquals(p.durationMs + 2000, f.durationMs)
        assertEquals(2, p.freezeAt(0, "still").clips.size)
        assertTrue(p.freezeAt(5990, "still").clips.last().isImage)
    }

    private fun words(vararg w: Triple<String, Long, Long>) = w.map { Word(it.first, it.second, it.third) }

    @Test fun wordsBecomeShortLines() {
        val raw = words(
            Triple(" And", 300, 500), Triple(" so,", 500, 900), Triple(" my", 900, 1100), Triple(" fellow", 1100, 1500), Triple(" Americans", 1500, 2200), Triple(".", 2200, 2200),
            Triple(" [Music]", 2300, 2900), Triple(" Ask", 3400, 3700), Triple(" not", 3700, 4300),
        )
        val clean = Captions.clean(raw)
        assertEquals("Americans.", clean[4].text)
        assertTrue(clean.none { "Music" in it.text })
        val l = Captions.layers(raw, CaptionStyle.KARAOKE, 4000)
        assertTrue(l.size >= 2)
        assertEquals("Ask not", l.last().text)
        assertEquals(4000L, l.last().endMs)
        l.zipWithNext { a, b -> assertTrue(a.endMs <= b.startMs) }
        assertTrue(l.all { it.caption && it.highlight != 0L && it.text.length <= 26 })
        assertEquals(l.last().words.size, Captions.retext(l.last(), "Ask knot").words.size)
        assertTrue(Captions.retext(l.last(), "Ask").words.isEmpty())
    }

    @Test fun templatesTakeAnyNumberOfClips() {
        for (t in Template.builtIn) for (n in listOf(1, 3, 20)) {
            val media = List(n) { if (it % 2 == 0) clip(if (it == 0) 900 else 20_000, "v$it") else Clip(uri = "p$it", isImage = true, sourceMs = Project.MAX_PHOTO_MS, width = 800, height = 600, endMs = 3000) }
            val p = t.fill(media)
            assertEquals(t.slots, p.clips.size)
            assertEquals("${t.id} with $n", t.project.durationMs.toDouble(), p.durationMs.toDouble(), t.project.durationMs * 0.35)
            assertTrue(p.clips.all { it.uri.isNotEmpty() && it.startMs >= 0 && it.endMs <= it.sourceMs && it.endMs > it.startMs })
            assertTrue(p.clips.all { c -> c.poses.all { it.atMs in c.startMs - 1..c.endMs + 1 } })
            assertTrue(p.layers.all { it.endMs <= p.durationMs })
        }
        val mine = Template.from(Project(clips = listOf(clip()), layers = listOf(Layer(kind = LayerKind.IMAGE, startMs = 0, endMs = 1, uri = "x")), sounds = listOf(Sound(uri = "own", name = "", sourceMs = 9))), "Mine")
        assertTrue(mine.project.files.isEmpty())
    }

    @Test fun bitrateFollowsYouTubesAdvice() {
        val o = ExportOptions()
        assertEquals(8.0e6, Exporter.bitrate(1920, 1080, 30f, o).toDouble(), 1e5)
        assertEquals(12.0e6, Exporter.bitrate(1920, 1080, 60f, o).toDouble(), 1e5)
        assertEquals(60.0e6, Exporter.bitrate(3840, 2160, 60f, o).toDouble(), 1e6)
        assertEquals(5.0e6, Exporter.bitrate(1280, 720, 24f, o).toDouble(), 1e5)
        assertEquals(60, Project(clips = listOf(clip().copy(fps = 59.94f), clip())).fps)
        assertEquals(30, Project(clips = listOf(clip().copy(fps = 29.97f))).fps)
    }

    @Test fun greenScreensAreFoundAndRemoved() {
        val w = 160
        val h = 90
        val px = IntArray(w * h) { i -> val x = i % w; val y = i / w; if (x in 50..110 && y > 20) 0xFFC89678.toInt() else 0xFF14B43C.toInt() }
        val found = ScreenColour.guess(px, w, h)
        assertNotNull(found)
        PictureCutout.screen(px, Cutout(mode = KeyMode.SCREEN, color = found!!))
        assertEquals(0, px[5 * w + 5] ushr 24)
        assertEquals(255, px[60 * w + 80] ushr 24)
        assertNull(ScreenColour.guess(IntArray(w * h) { 0xFF808080.toInt() }, w, h))
    }

    @Test fun missingFilesCanBeSwapped() {
        val p = Project(clips = listOf(clip(uri = "a")), layers = listOf(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 9), Layer(kind = LayerKind.VIDEO, startMs = 0, endMs = 9, uri = "b")), sounds = listOf(Sound(uri = "c", name = "", sourceMs = 9)))
        assertEquals(setOf("a", "b", "c"), p.files)
        assertEquals(setOf("a2", "b2", "c2"), p.withFiles { it + "2" }.files)
    }

    @Test fun curvePartsRunFromZeroToOne() {
        val part = TimeMap.part(listOf(CurvePoint(0f, 1f), CurvePoint(0.5f, 4f), CurvePoint(1f, 1f)), 0.25f, 0.75f)
        assertEquals(0f, part.first().at, 1e-4f)
        assertEquals(0.5f, part[1].at, 1e-4f)
        assertEquals(1f, part.last().at, 1e-4f)
    }
}
