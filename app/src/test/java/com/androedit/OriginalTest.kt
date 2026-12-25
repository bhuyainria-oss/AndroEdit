package com.androedit

import com.androedit.model.Clip
import com.androedit.model.Clock
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Pose
import com.androedit.model.Project
import com.androedit.model.Ratio
import com.androedit.model.Sound
import com.androedit.model.Transition
import com.androedit.model.keptParts
import com.androedit.model.onlyCuts
import com.androedit.model.originalSide
import com.androedit.model.timed
import com.androedit.model.trimClip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginalTest {
    private val hd = Clip(id = "a", uri = "x", sourceMs = 10_000, width = 1920, height = 1080, hasAudio = true)
    private val uhd = hd.copy(id = "b", uri = "y", width = 3840, height = 2160)

    @Test fun onlyPlainCutsAreCopied() {
        assertTrue(Project(clips = listOf(hd, hd.copy(id = "c", startMs = 500, place = Pose(0)))).onlyCuts)
        assertTrue(Project(clips = listOf(hd.copy(volume = 0f))).onlyCuts)
        assertTrue(Project(clips = listOf(hd), ratio = Ratio.WIDE).onlyCuts)
        assertFalse(Project(clips = listOf(hd), ratio = Ratio.TALL).onlyCuts)
        assertFalse(Project(clips = listOf(hd, uhd)).onlyCuts)
        assertFalse(Project(clips = listOf(hd, hd.copy(volume = 0f))).onlyCuts)
        assertFalse(Project(clips = listOf(hd.copy(speed = 2f))).onlyCuts)
        assertFalse(Project(clips = listOf(hd.copy(look = "vivid"))).onlyCuts)
        assertFalse(Project(clips = listOf(hd.copy(transition = Transition.entries[1]), hd)).onlyCuts)
        assertFalse(Project(clips = listOf(hd), layers = listOf(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 500))).onlyCuts)
    }

    @Test fun theLargestVideoSetsTheSize() {
        assertEquals(1080, Project(clips = listOf(hd)).originalSide)
        assertEquals(2160, Project(clips = listOf(hd, uhd)).originalSide)
        for ((w, h) in listOf(1920 to 1080, 1080 to 1920, 1280 to 718, 3840 to 2160, 2160 to 3840, 720 to 1600, 854 to 480, 640 to 640)) {
            val p = Project(clips = listOf(hd.copy(width = w, height = h)))
            assertEquals(w to h, p.canvasSize(p.originalSide))
        }
    }

    @Test fun clipsAreTrimmedAndCut() {
        val p = Project(clips = listOf(hd.copy(startMs = 1_000, endMs = 9_000), uhd))
        assertEquals(500L..9_500L, p.trimClip("a", 500, 9_500, false).clips[0].let { it.startMs..it.endMs })
        val cut = p.trimClip("a", 3_000, 5_000, true)
        assertEquals(listOf(1_000L..3_000L, 5_000L..9_000L, 0L..10_000L), cut.clips.map { it.startMs..it.endMs })
        assertEquals("a", cut.clips[0].id)
        assertEquals(3, cut.clips.map { it.id }.toSet().size)
        assertEquals(listOf(5_000L..9_000L, 0L..10_000L), p.trimClip("a", 0, 5_000, true).clips.map { it.startMs..it.endMs })
        assertEquals(p, p.trimClip("a", 0, 10_000, true))
        assertEquals(listOf(0L..2_000L, 6_000L..8_000L), keptParts(8_000, 2_000, 6_000, true))
    }

    @Test fun timesAreTyped() {
        assertEquals(65_500L, Clock.parse("1", "05,5"))
        assertEquals(12_500L, Clock.parse("", "12.5"))
        assertEquals(90_000L, Clock.parse("0", "90"))
        assertNull(Clock.parse("0", "1.2.3"))
        for (ms in listOf(0L, 5_000L, 12_500L, 63_900L, 131_120L, 3_725_007L)) assertEquals(ms, Clock.parse(Clock.minutes(ms), Clock.seconds(ms)))
    }

    @Test fun layersAndSoundsGetTypedTimes() {
        val l = Layer(kind = LayerKind.FX, startMs = 0, endMs = 3_000)
        assertEquals(5_000L..12_500L, l.timed(5_000, 12_500).let { it.startMs..it.endMs })
        assertEquals(6_000L, l.copy(kind = LayerKind.VIDEO, sourceMs = 4_000).timed(2_000, 20_000).endMs)
        val s = Sound(uri = "x", name = "x", sourceMs = 8_000, startMs = 1_000)
        assertEquals(4_000L, s.timed(2_000, 6_000).let { assertEquals(2_000L, it.atMs); it.durationMs })
        assertFalse(s.timed(0, 60_000).loop)
        assertTrue(s.timed(0, 60_000, fill = true).loop)
    }
}
