package com.androedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androedit.media.ExportOptions
import com.androedit.media.Exporter
import com.androedit.media.FrameReader
import com.androedit.media.FrameWriter
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import com.androedit.media.QuickTools
import com.androedit.media.RegionRemover
import com.androedit.media.Reverser
import com.androedit.model.Backdrop
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.LayerMotion
import com.androedit.model.Project
import com.androedit.model.Ratio
import com.androedit.model.Transition
import com.androedit.model.VideoFx
import com.androedit.ui.AppModel
import com.androedit.ui.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.log10
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val w = 640
    private val h = 360

    /** A textured scene that slides sideways, with or without a logo on top. */
    private fun luma(x: Int, y: Int, t: Int): Int {
        val u = x + 3.0 * t
        val v = 110 + 45 * sin(u * 0.043) * sin(y * 0.061) + 28 * sin(u * 0.19 + y * 0.11) + 18 * sin(u * 0.41 - y * 0.27)
        return v.toInt().coerceIn(16, 235)
    }
    private fun isLogo(x: Int, y: Int) = x in 440 until 590 && y in 290 until 330 && ((x - 440) / 14 % 2 == 0 || y in 306 until 314)

    private fun video(name: String, frames: Int, logo: Boolean): Uri {
        val out = File(context.cacheDir, name)
        val f = ByteBuffer.allocateDirect(w * h * 3 / 2)
        FrameWriter(context, out, w, h, 0, 6_000_000, 30f, null, null).use { writer ->
            for (t in 0 until frames) {
                f.clear()
                for (y in 0 until h) for (x in 0 until w) f.put((if (logo && isLogo(x, y)) 235 else luma(x, y, t)).toByte())
                for (y in 0 until h / 2) for (x in 0 until w / 2) f.put((128 + 20 * sin((x * 2 + 3.0 * t) * 0.02)).toInt().toByte())
                for (y in 0 until h / 2) for (x in 0 until w / 2) f.put((128 + 16 * sin(y * 0.05)).toInt().toByte())
                writer.write(f, t * 33_333L)
            }
            writer.finish()
        }
        return Uri.fromFile(out)
    }

    /** Saves a screenshot and reports any label that does not fit. */
    private fun shot(name: String): Bitmap? {
        ui.waitForIdle()
        Thread.sleep(900)
        val cut = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
            val r = mutableListOf<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(r)
            r.firstOrNull()?.takeIf { t ->
                t.didOverflowHeight || (0 until t.lineCount).any { t.isLineEllipsized(it) || t.getLineRight(it) - t.getLineLeft(it) > t.size.width + 1.5f }
            }?.layoutInput?.text?.text
        }
        if (cut.isNotEmpty()) println("AndroEdit: cut off on $name: $cut")
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return null
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    /** How much the picture varies in the middle of the preview; a blank preview scores about zero. */
    private fun detail(b: Bitmap): Double {
        val soft = b.copy(Bitmap.Config.ARGB_8888, false)
        val v = (0 until 400).map { i -> Color.green(soft.getPixel(soft.width / 4 + (i % 20) * soft.width / 40, soft.height * 22 / 100 + (i / 20) * soft.height / 100)) }
        val mean = v.average()
        return kotlin.math.sqrt(v.sumOf { (it - mean) * (it - mean) } / v.size)
    }

    @Test fun removesALogoFromAMovingShot() = runBlocking {
        val source = video("logo.mp4", 60, logo = true)
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawRect(434f, 284f, 596f, 336f, Paint().apply { color = Color.WHITE })
        val began = System.currentTimeMillis()
        val out = RegionRemover.video(context, source, mask, 0, 100_000) {}.file
        println("AndroEdit: cleaned 60 frames in ${System.currentTimeMillis() - began} ms")
        FrameReader(context, Uri.fromFile(out)).use { r ->
            assertEquals(w, r.width)
            assertEquals(h, r.height)
            val f = ByteBuffer.allocateDirect(r.frameBytes)
            var n = 0
            var err = 0.0
            var count = 0
            while (r.read(f) >= 0) {
                for (y in 286 until 334 step 2) for (x in 436 until 594 step 2) { val d = (f.get(y * w + x).toInt() and 255) - luma(x, y, n); err += d * d; count++ }
                n++
            }
            assertEquals(60, n)
            val psnr = 10 * log10(255.0 * 255 / (err / count))
            println("AndroEdit: region PSNR $psnr dB")
            assertTrue("the hidden background should come back, got $psnr dB", psnr > 27)
        }
    }

    /** A dancer: a body that sways and arms that swing, in front of a still wall. A logo sits right on top, in the middle. */
    private fun dancer(x: Int, y: Int, t: Int): Int {
        val a = t * 0.16
        val cx = 320 + 34 * sin(a)
        val lean = 0.12 * sin(a * 0.7)
        val bx = x - cx - (y - 190) * lean
        val by = y - 190.0
        val body = bx * bx / (46.0 * 46) + by * by / (120.0 * 120) < 1
        val arm = kotlin.math.abs(by + 20 - bx * sin(a * 1.3)) < 13 && kotlin.math.abs(bx) < 130
        val head = bx * bx + (by + 140) * (by + 140) < 26 * 26
        val v = when {
            head -> 196 + 8 * sin(bx * 0.3)
            body -> 92 + 30 * sin(bx * 0.22) + 14 * sin(by * 0.35)
            arm -> 186 + 10 * sin(bx * 0.18)
            else -> 142 + 16 * sin(x * 0.035) + 9 * sin(y * 0.05 + x * 0.11)
        }
        return v.toInt().coerceIn(16, 235)
    }
    private fun isMiddle(x: Int, y: Int) = x in 246 until 394 && y in 168 until 200 && ((x - 246) / 9 % 2 == 0 || y in 181 until 187)

    private fun dance(name: String, frames: Int, black: Int): Uri {
        val out = File(context.cacheDir, name)
        val f = ByteBuffer.allocateDirect(w * h * 3 / 2)
        FrameWriter(context, out, w, h, 0, 8_000_000, 30f, null, null).use { writer ->
            for (t in 0 until frames) {
                f.clear()
                for (y in 0 until h) for (x in 0 until w) f.put((if (t < black) 16 else if (isMiddle(x, y)) 235 else dancer(x, y, t)).toByte())
                while (f.hasRemaining()) f.put(128.toByte())
                writer.write(f, t * 33_333L)
            }
            writer.finish()
        }
        return Uri.fromFile(out)
    }

    /** Painted loosely by hand, over a mark that never leaves the dancer. Both speeds have to cope. */
    @Test fun removesALogoFromADancer() = runBlocking {
        val source = dance("dance.mp4", 90, 0)
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawRoundRect(228f, 150f, 412f, 218f, 20f, 20f, Paint().apply { color = Color.WHITE })
        var began = System.currentTimeMillis()
        RegionRemover.study(context, source, listOf(RegionRemover.Mark(mask))).use { study ->
            println("AndroEdit: studied in ${System.currentTimeMillis() - began} ms, exact ${study.exact}, see-through ${study.seeThrough}")
            assertEquals("the exact shape is found inside the loose paint", 1 to 1, study.exact)
            began = System.currentTimeMillis()
            val (_, after) = study.preview(1_500)!!
            println("AndroEdit: preview in ${System.currentTimeMillis() - began} ms")
            assertEquals(w, after.width)
            for (fast in listOf(false, true)) {
                began = System.currentTimeMillis()
                val out = RegionRemover.video(study, fast) {}.file
                val took = System.currentTimeMillis() - began
                FrameReader(context, Uri.fromFile(out)).use { r ->
                    val f = ByteBuffer.allocateDirect(r.frameBytes)
                    var n = 0; var err = 0.0; var count = 0; var left = 0
                    while (r.read(f) >= 0) {
                        for (y in 164 until 204) for (x in 242 until 398) {
                            val v = f.get(y * w + x).toInt() and 255
                            val d = v - dancer(x, y, n)
                            err += d * d; count++
                            if (isMiddle(x, y) && v > 222) left++
                        }
                        n++
                    }
                    val psnr = 10 * log10(255.0 * 255 / (err / count))
                    println("AndroEdit: dancer fast=$fast %.1f dB, $left bright pixels left, $took ms for $n frames".format(psnr))
                    assertEquals(90, n)
                    assertTrue("got $psnr dB", psnr > 24)
                    assertTrue("$left pixels of the logo are left", left < count / 500)
                }
            }
        }
    }

    /** A mark that travels is followed, and a video that starts in the dark opens on a frame you can see. */
    @Test fun movingMarksAndDarkStarts() = runBlocking {
        val dark = dance("dark.mp4", 75, 24)
        val (at, picture) = RegionRemover.firstPicture(context, dark, MediaProbe.video(context, dark).durationMs)!!
        println("AndroEdit: first useful frame at $at ms")
        assertTrue(at > 0 && !RegionRemover.isBlank(picture))

        // A bright disc crosses a still wall.
        fun cx(t: Int) = 150 + t * 5
        fun wall(x: Int, y: Int) = (120 + 26 * sin(x * 0.05) + 20 * sin(y * 0.07 + x * 0.02)).toInt()
        val out = File(context.cacheDir, "disc.mp4")
        val f = ByteBuffer.allocateDirect(w * h * 3 / 2)
        FrameWriter(context, out, w, h, 0, 8_000_000, 30f, null, null).use { writer ->
            for (t in 0 until 60) {
                f.clear()
                for (y in 0 until h) for (x in 0 until w) { val d = (x - cx(t)) * (x - cx(t)) + (y - 180) * (y - 180); f.put((if (d < 22 * 22) (if ((x - cx(t)) / 6 % 2 == 0) 225 else 60) else wall(x, y)).toByte()) }
                while (f.hasRemaining()) f.put(128.toByte())
                writer.write(f, t * 33_333L)
            }
            writer.finish()
        }
        val source = Uri.fromFile(out)
        val box = com.androedit.model.CoverKey(0, cx(0) / 640f, 0.5f, 52f / 640, 52f / 360)
        val path = com.androedit.media.MotionTools.followIn(context, source, box, 0, 0L..2_000L) {}
        println("AndroEdit: followed from %.2f to %.2f".format(path.first().x, path.last().x))
        assertEquals(cx(59) / 640f, path.last().x, 0.03f)
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawCircle(cx(0).toFloat(), 180f, 29f, Paint().apply { color = Color.WHITE })
        val cleaned = RegionRemover.study(context, source, listOf(RegionRemover.Mark(mask, whole = true, path = path))).use { RegionRemover.video(it, false) {}.file }
        FrameReader(context, Uri.fromFile(cleaned)).use { r ->
            val g = ByteBuffer.allocateDirect(r.frameBytes)
            var n = 0; var err = 0.0; var count = 0
            while (r.read(g) >= 0) {
                for (y in 156 until 204) for (x in cx(n) - 24 until cx(n) + 24) { val d = (g.get(y * w + x).toInt() and 255) - wall(x, y); err += d * d; count++ }
                n++
            }
            val psnr = 10 * log10(255.0 * 255 / (err / count))
            println("AndroEdit: moving object %.1f dB".format(psnr))
            assertTrue("got $psnr dB", psnr > 26)
        }
    }

    /** Every frame's time and brightness picture. */
    private fun frames(uri: Uri): List<Pair<Long, ByteArray>> = FrameReader(context, uri).use { r ->
        val f = ByteBuffer.allocateDirect(r.frameBytes)
        buildList { while (true) { val t = r.read(f); if (t < 0) break; val b = ByteArray(r.width * r.height); f.rewind(); f.get(b); add(t to b) } }
    }
    private fun differ(a: ByteArray, b: ByteArray): Double { var e = 0.0; for (i in a.indices) { val d = (a[i].toInt() and 255) - (b[i].toInt() and 255); e += d * d }; return e / a.size }

    /** Cuts must be on the right frames, and everything past the first complete picture must be the original, bit for bit. */
    @Test fun cutsAreCopiedWithoutLoss() = runBlocking {
        val source = video("splice.mp4", 150, false)
        val original = frames(source)
        val clip = MediaProbe.clip(context, source)
        suspend fun check(name: String, uri: Uri, before: List<Pair<Long, ByteArray>>, parts: List<LongRange>, sound: Boolean) {
            val c = MediaProbe.clip(context, uri)
            val done = Exporter.export(context, Project(clips = parts.mapIndexed { i, r -> c.copy(id = "$i", startMs = r.first, endMs = r.last) }), ExportOptions(0)) {}
            val out = frames(Uri.fromFile(done.file))
            val wanted = parts.flatMap { r -> before.filter { it.first / 1000 in r.first until r.last } }
            var same = 0
            var worst = 0.0
            for (i in 0 until minOf(out.size, wanted.size)) { val e = differ(out[i].second, wanted[i].second); if (e == 0.0) same++; worst = maxOf(worst, e) }
            val steps = out.zipWithNext { a, b -> b.first - a.first }
            val info = MediaProbe.video(context, Uri.fromFile(done.file))
            println("AndroEdit: $name: copied ${done.copied}, ${out.size} of ${wanted.size} frames, $same identical, worst %.1f dB, steps ${steps.min() / 1000} to ${steps.max() / 1000} ms, ${info.durationMs} ms, sound ${info.hasAudio}".format(if (worst == 0.0) 99.0 else 10 * log10(255.0 * 255 / worst)))
            assertTrue("$name was not copied", done.copied)
            assertEquals("$name: frames", wanted.size.toDouble(), out.size.toDouble(), 4.0)
            val rebuilt = com.androedit.media.Splice.plan(context, parts.map { com.androedit.media.Splice.Part(uri, it.first, it.last) }, sound).rebuiltMs
            println("AndroEdit: $name: $rebuilt ms rebuilt, ${done.note}")
            assertTrue("$name: $same of ${out.size} are identical though only $rebuilt ms were rebuilt", same >= out.size - rebuilt / 33 - 3)
            assertTrue("$name: worst error $worst", worst < 40)
            assertTrue("$name: uneven steps $steps", steps.min() > 0 && steps.max() < 80_000)
            assertEquals("$name: sound", sound, info.hasAudio)
            if (sound) assertEquals("$name: sound length", info.durationMs.toDouble(), com.androedit.media.Pcm.mono16k(context, Uri.fromFile(done.file)).size / 16.0, 120.0)
        }
        check("whole", source, original, listOf(0L..clip.sourceMs), false)
        check("trim", source, original, listOf(700L..4_200L), false)
        check("cut out", source, original, listOf(0L..1_300L, 2_500L..clip.sourceMs), false)
        check("rejoined", source, original, listOf(3_300L..4_600L, 400L..2_100L), false)
        val talk = asset("sound.mp4")
        val length = MediaProbe.video(context, talk).durationMs
        check("with sound", talk, frames(talk), listOf(length / 5..length * 3 / 5, length * 7 / 10..length), true)
        // Most videos from the web store their pictures out of order. Newer phones record HEVC.
        val web = asset("bframes.mp4")
        check("web", web, frames(web), listOf(1_000L..4_000L), true)
        check("web cut out", web, frames(web), listOf(0L..2_200L, 3_900L..6_000L), true)
        val hevc = asset("hevc.mp4")
        check("hevc", hevc, frames(hevc), listOf(0L..1_500L, 2_000L..4_000L), false)

        // Different sizes can't be copied. The larger one decides, and the smaller one is not cropped or squeezed.
        val small = File(context.cacheDir, "small.mp4")
        val f = ByteBuffer.allocateDirect(320 * 180 * 3 / 2)
        FrameWriter(context, small, 320, 180, 0, 1_000_000, 30f, null, null).use { w -> for (t in 0 until 20) { f.clear(); while (f.hasRemaining()) f.put(120.toByte()); w.write(f, t * 33_333L) }; w.finish() }
        val mixed = Exporter.export(context, Project(clips = listOf(MediaProbe.clip(context, Uri.fromFile(small)), clip.copy(endMs = 1_000))), ExportOptions(0)) {}
        val m = MediaProbe.video(context, Uri.fromFile(mixed.file))
        println("AndroEdit: mixed: copied ${mixed.copied}, ${m.width} x ${m.height}, ${m.bitrate / 1000} kbit/s, ${m.durationMs} ms, ${mixed.note}")
        assertTrue(!mixed.copied)
        assertEquals(w to h, m.width to m.height)
    }

    @Test fun exportsAFullProject() = runBlocking {
        val uri = video("a.mp4", 60, logo = false)
        val a = MediaProbe.clip(context, uri)
        // Every effect and transition is used once, so each branch of the shader has to work. Real projects use a few at a time.
        var out = File("")
        for ((round, some) in VideoFx.entries.chunked(8).withIndex()) {
            val clips = some.mapIndexed { i, fx ->
                a.copy(
                    id = "c$i", startMs = 200, endMs = 700, fx = fx, look = if (i % 2 == 0) "teal" else "original", speed = if (i == 3) 2f else 1f,
                    rotation = if (i == 4) 90 else 0, flipH = i == 5, transition = Transition.entries[(round * 7 + i) % Transition.entries.size], transitionMs = 300,
                )
            }
            val length = clips.sumOf { it.durationMs }
            val p = Project(
                clips = clips, ratio = Ratio.TALL, backdrop = Backdrop.BLUR,
                layers = listOf(
                    Layer(kind = LayerKind.TEXT, startMs = 0, endMs = length, text = "Hello", motion = LayerMotion.POP),
                    Layer(kind = LayerKind.STICKER, startMs = 300, endMs = 2_000, text = "🎬", y = 0.2f, size = 0.2f),
                    Layer(kind = LayerKind.COVER, startMs = 0, endMs = length, x = 0.5f, y = 0.5f, pixelate = true),
                    Layer(kind = LayerKind.COVER, startMs = 0, endMs = length, x = 0.2f, y = 0.5f, round = true),
                ),
            )
            val began = System.currentTimeMillis()
            out = Exporter.project(context, p, ExportOptions(shortSide = 360)) {}
            println("AndroEdit: effects ${some.first()} to ${some.last()} took ${System.currentTimeMillis() - began} ms")
            val v = MediaProbe.video(context, Uri.fromFile(out))
            assertEquals(360, v.width)
            assertEquals(640, v.height)
            assertEquals(length.toDouble(), v.durationMs.toDouble(), 250.0)
        }
        MediaProbe.frame(context, Uri.fromFile(out), 1_000)?.let { b ->
            val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
            File(dir, "export_frame.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        Unit
    }

    @Test fun quickToolsWork() = runBlocking {
        val uri = video("b.mp4", 60, logo = false)
        val trimmed = QuickTools.trim(context, uri, 500, 1_500, false) {}
        assertEquals(1_000.0, MediaProbe.video(context, Uri.fromFile(trimmed)).durationMs.toDouble(), 150.0)
        val gif = QuickTools.gif(context, uri, 0, 500, 160, 8) {}
        assertTrue(gif.length() > 1_000)
        val back = Reverser.run(context, uri, 0, 5_000) {}
        FrameReader(context, Uri.fromFile(back)).use { r ->
            val f = ByteBuffer.allocateDirect(r.frameBytes)
            r.read(f)
            var err = 0.0
            for (y in 0 until h step 8) for (x in 0 until w step 8) { val d = (f.get(y * w + x).toInt() and 255) - luma(x, y, 59); err += d * d }
            assertTrue("the last frame should now be first", err / (w * h / 64) < 60)
        }
    }

    @Test fun screens() {
        shot("1_home")
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        val a = video("logo2.mp4", 90, logo = true)
        val b = video("c.mp4", 60, logo = false)
        ui.runOnUiThread { app.newProject(listOf(a, b)) }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("Export").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(3_000)
        shot("2_editor")
        var still = 0.0
        val began = System.currentTimeMillis()
        while (still <= 8 && System.currentTimeMillis() - began < 15_000) {
            val b0 = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!.copy(Bitmap.Config.ARGB_8888, false)
            still = detail(b0)
            if (still <= 8) {
                val rows = (0 until 25).joinToString(" ") { r -> val y = r * b0.height / 25 + 5; Integer.toHexString(b0.getPixel(b0.width / 2, y) and 0xFFFFFF) }
                println("AndroEdit: blank after ${System.currentTimeMillis() - began} ms, middle column: $rows")
                Thread.sleep(3_000)
            }
        }
        println("AndroEdit: preview detail ${"%.1f".format(still)} after ${System.currentTimeMillis() - began} ms, message: ${app.message}")
        if (still <= 8) shot("2_editor_blank")
        assertTrue("the preview should show the video, detail was $still", still > 8)
        ui.onNode(hasContentDescription("Play")).performClick()
        var clock = "0:00.0"
        val pressed = System.currentTimeMillis()
        while (clock == "0:00.0" && System.currentTimeMillis() - pressed < 20_000) {
            Thread.sleep(300)
            clock = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
                .map { it.config[SemanticsProperties.Text].joinToString("") }.first { Regex("\\d+:\\d\\d\\.\\d").matches(it) }
        }
        println("AndroEdit: ${System.currentTimeMillis() - pressed} ms after pressing play, the clock shows $clock")
        assertTrue("playback should move, clock shows $clock", clock != "0:00.0")
        // The short video may reach its end at this very moment, and the button with it.
        runCatching { ui.onNode(hasContentDescription("Pause")).performClick() }
        ui.onNodeWithText("Text").performClick()
        ui.onNodeWithText("Add text").performClick()
        shot("3_text")
        ui.onNode(hasContentDescription("Done")).performClick()
        shot("4_layer")
        ui.runOnUiThread { app.back(); app.open(Screen.Clean(a)) }
        Thread.sleep(2_000)
        shot("5_clean")
        ui.runOnUiThread { app.back() }
        ui.waitForIdle()
        shot("6_home_draft")
        ui.onAllNodesWithText("Collage").onFirst().performScrollTo()
        shot("7_home_lower")
        assertTrue(app.drafts.isNotEmpty())
        ui.onNodeWithText("Files").performClick()
        shot("8_library")
    }

    private fun waitForSave(what: String) {
        val began = System.currentTimeMillis()
        ui.waitUntil(150_000) { ui.onAllNodesWithText("Saved to Movies/AndroEdit").fetchSemanticsNodes().isNotEmpty() || ui.onAllNodesWithText("That didn't work").fetchSemanticsNodes().isNotEmpty() }
        println("AndroEdit: $what took ${System.currentTimeMillis() - began} ms")
        ui.onNodeWithText("Saved to Movies/AndroEdit").assertExists()
    }

    /** Uses the app the way a person would: paint, remove, save; then edit, export, save. */
    @Test fun wholeJourney() {
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        val a = video("logo3.mp4", 45, logo = true)
        ui.runOnUiThread { app.open(Screen.Clean(a)) }
        val pad = hasContentDescription("Paint over what you want removed")
        ui.waitUntil(20_000) { ui.onAllNodes(pad).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Box").performClick()
        ui.onNode(pad).performTouchInput {
            val pictureW = minOf(width.toFloat(), height * 640f / 360)
            val pictureH = pictureW * 360 / 640
            fun at(x: Float, y: Float) = Offset((width - pictureW) / 2 + x / 640 * pictureW, (height - pictureH) / 2 + y / 360 * pictureH)
            swipe(at(430f, 282f), at(600f, 338f), 400)
        }
        shot("9_clean_painted")
        ui.onNodeWithText("Remove it").performClick()
        waitForSave("clean-up")
        shot("10_cleaned")
        ui.onNodeWithText("Done").performClick()
        val saved = runBlocking { Gallery.list(context) }
        assertEquals(Gallery.Kind.VIDEO, saved.first().kind)
        MediaProbe.frame(context, saved.first().uri, 700)!!.let { f ->
            var bright = 0
            for (y in 292 until 328 step 4) for (x in 442 until 588 step 4) if (Color.green(f.copy(Bitmap.Config.ARGB_8888, false).getPixel(x, y)) > 238) bright++
            assertTrue("the logo should be gone, $bright bright pixels left", bright < 12)
        }

        ui.runOnUiThread { app.back(); app.newProject(listOf(a, a)) }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("Export").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Text").performClick()
        ui.onNodeWithText("Add text").performClick()
        ui.onNode(hasContentDescription("Done")).performClick()
        ui.onNodeWithText("Export").performClick()
        ui.onNodeWithText("480p").performClick()
        shot("11_export_sheet")
        ui.onNodeWithText("Export video").performScrollTo().performClick()
        waitForSave("export")
        assertEquals(2, runBlocking { Gallery.list(context) }.size - (saved.size - 1))
    }

    private fun asset(name: String): Uri {
        val out = File(context.cacheDir, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { i -> out.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(out)
    }

    @Test fun soundIsMixedAndKept() = runBlocking {
        val clip = MediaProbe.clip(context, asset("sound.mp4"))
        assertTrue(clip.hasAudio)
        // The clip is muted, so only the music should be heard: silent for a second, then looping with a fade at the end.
        val music = MediaProbe.sound(context, asset("music.m4a"), atMs = 1_000).copy(loop = true, fadeOutMs = 500)
        val muted = Exporter.project(context, Project(clips = listOf(clip.copy(volume = 0f)), sounds = listOf(music)), ExportOptions(shortSide = 360)) {}
        val p = QuickTools.peaks(context, Uri.fromFile(muted), 30)
        println("AndroEdit: music levels ${p.joinToString(" ") { "%.2f".format(it) }}")
        assertTrue("silent before the music starts", p.slice(1..7).max() < 0.02f)
        assertTrue("music plays, and loops", p.slice(12..18).min() > 0.05f && p.slice(20..23).min() > 0.05f)
        assertTrue("fades out", p[29] < p[20] * 0.6f)

        val halfSpeed = Exporter.project(context, Project(clips = listOf(clip.copy(speed = 2f, volume = 2f))), ExportOptions(shortSide = 360)) {}
        val v = MediaProbe.video(context, Uri.fromFile(halfSpeed))
        assertTrue(v.hasAudio)
        assertEquals(1_500.0, v.durationMs.toDouble(), 200.0)

        val mask = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawRect(20f, 20f, 120f, 60f, Paint().apply { color = Color.WHITE })
        val r = RegionRemover.video(context, Uri.parse(clip.uri), mask, 0, 100_000) {}
        assertTrue("clean-up keeps the sound", !r.lostSound && MediaProbe.video(context, Uri.fromFile(r.file)).hasAudio)
        val m4a = QuickTools.extractSound(context, Uri.parse(clip.uri), 500, 2_000) {}
        assertEquals(1_500.0, MediaProbe.sound(context, Uri.fromFile(m4a), 0).sourceMs.toDouble(), 150.0)
    }

    @Test fun facesAreFound() = runBlocking {
        val clip = MediaProbe.clip(context, asset("face.jpg"))
        val covers = QuickTools.coverFaces(context, Project(clips = listOf(clip))) {}
        assertEquals(1, covers.size)
        val k = covers[0].coverAt(100)
        println("AndroEdit: face at %.2f, %.2f".format(k.x, k.y))
        assertEquals(0.43f, k.x, 0.08f)
        assertEquals(0.22f, k.y, 0.10f)
    }
}
