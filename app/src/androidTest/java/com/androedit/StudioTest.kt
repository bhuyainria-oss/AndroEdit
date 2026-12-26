package com.androedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androedit.media.CaptionMaker
import com.androedit.media.ExportOptions
import com.androedit.media.Exporter
import com.androedit.media.FrameWriter
import com.androedit.media.MediaProbe
import com.androedit.media.MediaVault
import com.androedit.media.Pcm
import com.androedit.media.ScreenColour
import com.androedit.media.Sounds
import com.androedit.model.CaptionStyle
import com.androedit.model.Captions
import com.androedit.model.Clip
import com.androedit.model.Cutout
import com.androedit.model.KeyBack
import com.androedit.model.KeyMode
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Pose
import com.androedit.model.Project
import com.androedit.model.Sound
import com.androedit.model.SpeedShape
import com.androedit.model.Template
import com.androedit.model.Word
import com.androedit.ui.AppModel
import com.androedit.ui.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

/** Checks the studio tools on real frames and real sound. */
@RunWith(AndroidJUnit4::class)
class StudioTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val w = 640
    private val h = 360

    private class Yuv(val y: Int, val u: Int, val v: Int)
    private val blue = Yuv(70, 190, 100)
    private val white = Yuv(235, 128, 128)
    private val green = Yuv(145, 60, 50)
    private val red = Yuv(90, 100, 220)

    private fun video(name: String, frames: Int, fps: Int = 30, paint: (x: Int, y: Int, t: Int) -> Yuv): Uri {
        val out = File(context.cacheDir, name)
        val f = ByteBuffer.allocateDirect(w * h * 3 / 2)
        FrameWriter(context, out, w, h, 0, 4_000_000, fps.toFloat(), null, null).use { writer ->
            for (t in 0 until frames) {
                f.clear()
                for (y in 0 until h) for (x in 0 until w) f.put(paint(x, y, t).y.toByte())
                for (y in 0 until h / 2) for (x in 0 until w / 2) f.put(paint(x * 2, y * 2, t).u.toByte())
                for (y in 0 until h / 2) for (x in 0 until w / 2) f.put(paint(x * 2, y * 2, t).v.toByte())
                writer.write(f, t * 1_000_000L / fps)
            }
            writer.finish()
        }
        return Uri.fromFile(out)
    }

    private fun asset(name: String): Uri {
        val out = File(context.cacheDir, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { i -> out.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(out)
    }

    private fun say(text: String) = println("AndroEdit: $text")
    private suspend fun export(p: Project, side: Int = 360, fps: Int = 0) = Uri.fromFile(Exporter.project(context, p, ExportOptions(shortSide = side, fps = fps)) {})
    private fun frame(uri: Uri, ms: Long) = MediaProbe.frame(context, uri, ms)!!.copy(Bitmap.Config.ARGB_8888, false)
    private fun Bitmap.near(x: Float, y: Float) = getPixel((x * (width - 1)).toInt(), (y * (height - 1)).toInt())
    private fun name(c: Int): String {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return when { minOf(r, g, b) > 190 -> "white"; maxOf(r, g, b) < 40 -> "black"; g > r + 40 && g > b + 40 -> "green"; r > g + 40 && r > b + 25 -> "red"; b > r + 40 && b > g + 20 -> "blue"; else -> "%06x".format(c and 0xFFFFFF) }
    }

    @Test fun overlayFollowsItsKeyframes() = runBlocking {
        val main = MediaProbe.clip(context, video("main.mp4", 90) { _, _, _ -> blue })
        // The overlay turns from red to white after one second, which shows whether its frames are in step.
        val top = video("top.mp4", 90) { _, _, t -> if (t < 30) red else white }
        val l = MediaProbe.overlay(context, top, 500, 2_500).copy(corner = 0f, size = 0.3f, y = 0.5f, poses = listOf(Pose(500, x = 0.2f, y = 0.5f, size = 0.3f), Pose(2_500, x = 0.8f, y = 0.5f, size = 0.3f)))
        val out = export(Project(clips = listOf(main), layers = listOf(l)))
        val seen = listOf(200L to 0.2f, 510L to 0.2f, 700L to 0.2f, 700L to 0.8f, 1_350L to 0.45f, 2_700L to 0.8f, 2_700L to 0.2f).map { (ms, x) -> name(frame(out, ms).near(x, 0.5f)) }
        say("overlay colours $seen")
        assertEquals(listOf("blue", "red", "red", "blue", "red", "white", "blue"), seen)
        assertEquals(3_000.0, MediaProbe.video(context, out).durationMs.toDouble(), 100.0)
    }

    @Test fun greenScreenDisappears() = runBlocking {
        val main = MediaProbe.clip(context, video("main2.mp4", 45) { _, _, _ -> blue })
        val shot = video("green.mp4", 45) { x, y, _ -> if (x in 240..400 && y in 100..300) red else green }
        val still = frame(shot, 300)
        val px = IntArray(still.width * still.height).also { still.getPixels(it, 0, still.width, 0, 0, still.width, still.height) }
        val key = ScreenColour.guess(px, still.width, still.height)
        assertNotNull(key)
        val cut = Cutout(mode = KeyMode.SCREEN, color = key!!)
        val l = MediaProbe.overlay(context, shot, 0, 1_500).copy(corner = 0f, size = 1f, x = 0.5f, y = 0.5f, cutout = cut)
        val over = frame(export(Project(clips = listOf(main), layers = listOf(l))), 700)
        assertEquals(listOf("blue", "red", "blue"), listOf(0.1f, 0.5f, 0.9f).map { name(over.near(it, 0.55f)) })
        val alone = MediaProbe.clip(context, shot).copy(cutout = cut.copy(back = KeyBack.COLOUR, backColor = 0xFFFFFFFF))
        val swapped = frame(export(Project(clips = listOf(alone))), 700)
        assertEquals(listOf("white", "red", "white"), listOf(0.1f, 0.5f, 0.9f).map { name(swapped.near(it, 0.55f)) })
    }

    @Test fun peopleAreCutOut() = runBlocking {
        val c = MediaProbe.clip(context, asset("face.jpg")).copy(endMs = 1_000, cutout = Cutout(mode = KeyMode.PERSON, back = KeyBack.COLOUR, backColor = 0xFF00FF00))
        val b = frame(export(Project(clips = listOf(c))), 400)
        val face = name(b.near(0.43f, 0.22f))
        var gone = 0
        for (y in 0 until 40) for (x in 0 until 40) if (name(b.near(x / 39f, y / 39f)) == "green") gone++
        say("face is $face, background share ${gone / 16}%")
        assertTrue("the face stays", face != "green")
        assertTrue("some background goes", gone in 80..1_500)
    }

    @Test fun curvesFreezesAndZooms() = runBlocking {
        val moving = MediaProbe.clip(context, video("stripe.mp4", 120) { x, _, t -> if (x < (t + 1) * w / 120) white else blue })
        val curved = moving.copy(curve = SpeedShape.BUILD.points)
        val out = export(Project(clips = listOf(curved)))
        val d = MediaProbe.video(context, out).durationMs
        say("curve: ${curved.sourceSpanMs} ms became $d ms, expected ${curved.durationMs}")
        assertEquals(curved.durationMs.toDouble(), d.toDouble(), 120.0)
        // The stripe's edge shows which source moment is on screen.
        for (part in listOf(0.25f, 0.5f, 0.75f)) {
            val ms = (curved.durationMs * part).toLong()
            val b = frame(out, ms)
            val edge = (0 until b.width).count { name(b.getPixel(it, b.height / 2)) == "white" } / b.width.toFloat()
            val expected = curved.sourceAt(ms) / 4_000f
            say("curve at $part: edge %.3f, expected %.3f".format(edge, expected))
            assertEquals(expected, edge, 0.06f)
        }
        val zoomed = moving.copy(endMs = 1_000, poses = listOf(Pose(0), Pose(1_000, x = 0.5f, size = 0.5f)))
        val z = export(Project(clips = listOf(zoomed)))
        assertEquals("black", name(frame(z, 950).near(0.1f, 0.5f)))
        assertTrue("black" != name(frame(z, 40).near(0.1f, 0.5f)))
    }

    @Test fun sixtyFramesStaySixty() = runBlocking {
        val c = MediaProbe.clip(context, video("sixty.mp4", 90, 60) { x, _, t -> if ((x / 40 + t) % 2 == 0) blue else red })
        assertEquals(60f, c.fps, 1.5f)
        val p = Project(clips = listOf(c))
        val same = MediaProbe.video(context, export(p))
        val half = MediaProbe.video(context, export(p, fps = 30))
        say("60 fps export runs at ${same.frameRate}, capped export at ${half.frameRate}")
        assertEquals(60f, same.frameRate, 2f)
        assertEquals(30f, half.frameRate, 2f)
    }

    private fun rms(a: FloatArray, fromMs: Int, toMs: Int): Double = sqrt(a.slice(fromMs * 16 until minOf(a.size, toMs * 16)).sumOf { it * it.toDouble() } / ((toMs - fromMs) * 16))

    @Test fun noiseIsReduced() = runBlocking {
        val still = MediaProbe.clip(context, asset("face.jpg")).copy(endMs = 11_000)
        val s = MediaProbe.sound(context, asset("noisy.m4a"), 0)
        val before = Pcm.mono16k(context, export(Project(clips = listOf(still), sounds = listOf(s))))
        val after = Pcm.mono16k(context, export(Project(clips = listOf(still), sounds = listOf(s.copy(denoise = 1f)))))
        // The recording pauses between about 2.4 and 3.2 seconds.
        val pause = 2_500 to 3_100
        val quieter = 20 * kotlin.math.log10(rms(before, pause.first, pause.second) / rms(after, pause.first, pause.second))
        val speech = 20 * kotlin.math.log10(rms(before, 3_300, 5_000) / rms(after, 3_300, 5_000))
        say("noise fell by %.1f dB in the pause, speech by %.1f dB, lengths ${before.size} and ${after.size}".format(quieter, speech))
        assertTrue(quieter > 8)
        assertTrue(speech < 4)
        assertTrue(abs(before.size - after.size) < 3_000)
    }

    @Test fun captionsAreWritten() = runBlocking {
        val began = System.currentTimeMillis()
        CaptionMaker.download(context) {}
        val got = System.currentTimeMillis()
        val still = MediaProbe.clip(context, asset("face.jpg")).copy(endMs = 11_000)
        val voice = MediaProbe.sound(context, asset("speech.m4a"), 0, voice = true)
        val layers = CaptionMaker.make(context, Project(clips = listOf(still), sounds = listOf(voice)), "auto", CaptionStyle.KARAOKE) {}
        say("model in ${got - began} ms, captions in ${System.currentTimeMillis() - got} ms: ${layers.joinToString(" | ") { "${it.startMs}-${it.endMs} ${it.text}" }}")
        val text = layers.joinToString(" ") { it.text }.lowercase()
        assertTrue(text, "ask not what your country can do for you" in text.replace(",", ""))
        assertTrue(layers.all { it.words.isNotEmpty() && it.endMs > it.startMs })
        val country = layers.flatMap { it.words }.first { "country" in it.text.lowercase() }
        assertTrue("timing of country is ${country.startMs}", country.startMs in 3_800..6_200)
    }

    @Test fun templatesRender() = runBlocking {
        val v = MediaProbe.clip(context, video("t.mp4", 60) { x, _, t -> if (x < t * 10) red else blue })
        val photo = MediaProbe.clip(context, asset("face.jpg"))
        for (id in listOf("hero-shot", "before-after", "product")) {
            val p = Template.builtIn.first { it.id == id }.fill(listOf(v, photo))
            val out = MediaProbe.video(context, export(p, 240))
            say("template $id: ${out.durationMs} ms, expected ${p.durationMs}")
            assertEquals(p.durationMs.toDouble(), out.durationMs.toDouble(), 250.0)
            assertTrue(out.hasAudio)
        }
        assertEquals(76, Sounds.list(context).size)
    }

    /** Every template has a preview, with real pictures in it that change as it plays. */
    @Test fun templatePreviewsMove() = runBlocking {
        val there = context.assets.list("scenes")!!.map { it.removeSuffix(".webp") }.toSet()
        assertEquals("sample pictures that are missing", emptySet<String>(), com.androedit.model.Samples.all - there)
        val mine = Template.from(Project(clips = List(3) { MediaProbe.clip(context, asset("face.jpg")) }), "Mine")
        val times = mutableListOf<Long>()
        for (t in Template.builtIn + mine) {
            val p = com.androedit.media.SampleFiles.project(context, t)
            val a = p.aspect
            val w = if (a > 1) 320 else 180
            val reel = com.androedit.media.TemplateReel(context, p, w, (w / a).toInt() and 1.inv())
            reel.open()
            val looks = (1..6).map { i ->
                val began = System.nanoTime()
                val b = reel.draw(p.durationMs * i / 7)
                times += (System.nanoTime() - began) / 1_000_000
                IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }.map { it shr 8 and 255 }
            }
            reel.close()
            for ((i, l) in looks.withIndex()) {
                val mean = l.average()
                val spread = kotlin.math.sqrt(l.sumOf { (it - mean) * (it - mean) } / l.size)
                assertTrue("${t.id} is blank at step $i: mean $mean, spread $spread", spread > 6)
            }
            val change = looks.zipWithNext { x, y -> x.indices.sumOf { kotlin.math.abs(x[it] - y[it]).toDouble() } / x.size }
            assertTrue("${t.id} stands still: $change", change.max() > 3)
        }
        say("previews drawn in ${times.average().toInt()} ms on average, ${times.max()} at most")
    }

    @Test fun draftsSurviveDeletedOriginals() = runBlocking {
        val file = File(context.getExternalFilesDir(null), "original.mp4")
        File(video("o.mp4", 30) { _, _, _ -> red }.path!!).copyTo(file, overwrite = true)
        val p = Project(clips = listOf(MediaProbe.clip(context, Uri.fromFile(file))))
        assertEquals(0, MediaVault.protect(context, p))
        assertTrue(file.delete())
        val o = MediaVault.open(context, p)
        assertEquals(1, o.rescued)
        assertTrue(o.missing.isEmpty())
        MediaVault.tidy(context, listOf(o.project))
        assertEquals("red", name(frame(export(o.project), 300).near(0.5f, 0.5f)))
        val lost = Project(clips = listOf(p.clips[0].copy(uri = "file:///nowhere.mp4")))
        assertEquals(1, MediaVault.open(context, lost).missing.size)
        val error = runCatching { export(lost) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty(), "File missing" in error?.message.orEmpty())
    }

    // ---- The editor itself ----------------------------------------------------------------

    private fun shot(name: String): Bitmap {
        ui.waitForIdle()
        Thread.sleep(700)
        val cut = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
            val r = mutableListOf<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(r)
            r.firstOrNull()?.takeIf { t -> t.didOverflowHeight || (0 until t.lineCount).any { t.isLineEllipsized(it) } }?.layoutInput?.text?.text
        }
        if (cut.isNotEmpty()) say("cut off on $name: $cut")
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** Long rows only hold what can be seen, so what is further along has to be scrolled to first. */
    private fun reveal(text: String) {
        val wanted = hasText(text) or hasContentDescription(text)
        if (ui.onAllNodes(wanted).fetchSemanticsNodes().isNotEmpty()) return
        val rows = ui.onAllNodes(hasScrollToNodeAction())
        for (i in rows.fetchSemanticsNodes().indices) if (runCatching { rows[i].performScrollToNode(wanted) }.isSuccess) return
    }

    private fun tap(text: String) {
        ui.waitForIdle()
        reveal(text)
        val byText = ui.onAllNodesWithText(text)
        val node = (if (byText.fetchSemanticsNodes().isNotEmpty()) byText else ui.onAllNodes(hasContentDescription(text))).onFirst()
        runCatching { node.performScrollTo() }  // some buttons sit outside any scrolling row
        node.performClick()
    }

    @Test fun editorTools() {
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        val a = runBlocking { MediaProbe.clip(context, video("ea.mp4", 90) { _, _, _ -> blue }) }
        val b = runBlocking { MediaProbe.clip(context, video("eb.mp4", 90) { _, _, _ -> green }) }
        val top = runBlocking { MediaProbe.overlay(context, video("et.mp4", 90) { _, _, _ -> white }, 0, 3_000) }.copy(x = 0.5f, y = 0.5f, size = 0.5f)
        val line = Captions.styled(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 2_000, text = "hello there", caption = true, words = listOf(Word("hello", 0, 800), Word("there", 800, 1_600)), y = 0.85f), CaptionStyle.KARAOKE)
        val p = Project(name = "Tools", clips = listOf(a, b), layers = listOf(top, line), sounds = listOf(Sound(uri = Template.BUILT_IN + "whoosh", name = "Whoosh", sourceMs = 700, atMs = 500)))
        ui.runOnUiThread { app.open(Screen.Editor(p)) }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("Export").fetchSemanticsNodes().isNotEmpty() }

        // The preview is letterboxed in the upper part of the screen; count its colours.
        fun colours(): Map<String, Int> {
            val s = shot("s1_editor")
            return (0 until 1600).map { i -> name(s.getPixel(s.width * (i % 40 + 1) / 42, s.height * (i / 40 + 6) / 100)) }.groupingBy { it }.eachCount()
        }
        var seen = colours()
        val began = System.currentTimeMillis()
        while (((seen["blue"] ?: 0) < 20 || (seen["white"] ?: 0) < 20) && System.currentTimeMillis() - began < 20_000) { Thread.sleep(1_500); seen = colours() }
        say("preview colours $seen after ${System.currentTimeMillis() - began} ms")
        assertTrue("main video shows", (seen["blue"] ?: 0) >= 20)
        assertTrue("the whole overlay shows from the first frame", (seen["white"] ?: 0) >= 200)

        // Keyframes
        ui.onNodeWithText("Video").performClick()
        ui.onNode(hasContentDescription("Add keyframe")).performClick()
        ui.waitForIdle()
        ui.onNode(hasContentDescription("Remove keyframe")).assertExists()
        shot("s2_overlay")
        tap("Options"); shot("s3_overlay_options"); tap("Done")
        tap("Background"); tap("Green screen"); shot("s4_green_screen"); tap("Off"); tap("Done")
        ui.onNodeWithText("Video").performClick()

        tap("Audio"); tap("Sounds"); shot("s5_sounds"); tap("Done"); tap("Back to all tools")
        for ((tool, name) in listOf("Captions" to "s6_captions", "Template" to "s7_template")) { tap(tool); shot(name); tap("Done") }

        // Press and hold the first clip, then carry it past the second.
        val y = ui.onNode(hasContentDescription("Transition: None")).fetchSemanticsNode().boundsInRoot.center.y
        ui.onRoot().performTouchInput {
            down(Offset(centerX + 60f, y))
            advanceEventTime(900)
            moveBy(Offset(10f, 0f)); advanceEventTime(60)
            repeat(8) { moveBy(Offset(45f, 0f)); advanceEventTime(40) }
            up()
        }
        ui.waitForIdle()
        shot("s8_reordered")

        // The moved clip is still chosen, so its tools are on screen.
        tap("Speed"); tap("Curve"); shot("s9_curve")
        ui.onNode(hasContentDescription("Speed curve")).performTouchInput { down(Offset(width / 2f, height / 2f)); moveTo(Offset(width / 2f, height * 0.2f)); up() }
        tap("Done")
        tap("Zoom"); tap("Slow zoom in"); shot("s10_zoom"); tap("Done")
        tap("Freeze")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Split").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(2_500)
        shot("s11_frozen")
        ui.runOnUiThread { app.back() }
        ui.waitForIdle()
        shot("s12_home")
        val saved = app.drafts.first { it.id == p.id }
        say("after editing: ${saved.clips.map { c: Clip -> "${c.uri.takeLast(6)} image=${c.isImage} curve=${c.curve.map { it.speed }} keys=${c.poses.size}" }}, overlay keys ${saved.layers.first { it.kind == LayerKind.VIDEO }.poses.size}")
        assertEquals(1, saved.layers.first { it.kind == LayerKind.VIDEO }.poses.size)
        assertEquals(a.uri, saved.clips.last { !it.isImage }.uri)
        assertTrue(saved.clips.any { it.isImage })
        assertTrue("the curve's middle point was raised", saved.clips.any { it.curve.size >= 3 && it.curve.maxOf { p -> p.speed } > 3f })

        ui.runOnUiThread { app.open(Screen.UseTemplate(Template.builtIn.first())) }
        shot("s13_template")
        ui.onNodeWithText("Choose clips").assertExists()
    }
}
