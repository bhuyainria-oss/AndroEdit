package com.androedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androedit.media.Behind
import com.androedit.media.Background
import com.androedit.media.Detail
import com.androedit.media.Edge
import com.androedit.media.Film
import com.androedit.media.Focus
import com.androedit.media.FocusMode
import com.androedit.media.Pen
import com.androedit.media.PhotoEdit
import com.androedit.media.PhotoEngine
import com.androedit.media.PhotoFile
import com.androedit.media.Portrait
import com.androedit.media.QuickTools
import com.androedit.media.Recipe
import com.androedit.media.Retouch
import com.androedit.media.Scribble
import com.androedit.media.Surround
import com.androedit.media.Touch
import com.androedit.model.Adjust
import com.androedit.media.ExportOptions
import com.androedit.media.Exporter
import com.androedit.media.Fonts
import com.androedit.media.FrameReader
import com.androedit.media.FrameWriter
import com.androedit.media.FxThumbs
import com.androedit.media.LayerPainter
import com.androedit.media.MediaProbe
import com.androedit.media.MotionTools
import com.androedit.media.Pcm
import com.androedit.media.ProjectFile
import com.androedit.media.Sounds
import com.androedit.media.Speaker
import com.androedit.media.Steadiness
import com.androedit.model.Backdrop
import com.androedit.model.Band
import com.androedit.model.Beats
import com.androedit.model.CoverKey
import com.androedit.model.CurveKnot
import com.androedit.model.Curves
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Mask
import com.androedit.model.MaskShape
import com.androedit.model.Project
import com.androedit.model.Ratio
import com.androedit.model.Sound
import com.androedit.model.Template
import com.androedit.model.Transition
import com.androedit.model.VideoFx
import com.androedit.model.Vocals
import com.androedit.model.VoiceFx
import com.androedit.ui.AppModel
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.androedit.ui.Screen
import com.androedit.ui.Task
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** Checks the third version's tools on real frames, real sound and the real screen. */
@RunWith(AndroidJUnit4::class)
class PowerTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val w = 640
    private val h = 360

    private class Yuv(val y: Int, val u: Int, val v: Int)
    private val blue = Yuv(70, 190, 100)
    private val red = Yuv(90, 100, 220)
    private val white = Yuv(235, 128, 128)

    private fun video(name: String, frames: Int, fps: Int = 30, paint: (Int, Int, Int) -> Yuv): Uri {
        val out = File(context.cacheDir, name)
        val f = ByteBuffer.allocateDirect(w * h * 3 / 2)
        FrameWriter(context, out, w, h, 0, 8_000_000, fps.toFloat(), null, null).use { writer ->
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

    /** A picture with detail everywhere, so movement can be measured. */
    private fun texture(x: Float, y: Float) =
        (118 + 42 * sin(x * 0.071f) * sin(y * 0.083f) + 30 * sin(x * 0.19f + y * 0.13f) + 22 * sin(x * 0.037f - y * 0.21f)).toInt().coerceIn(16, 235)
    private fun grey(v: Int) = Yuv(v, 128, 128)

    private fun asset(name: String): Uri {
        val out = File(context.cacheDir, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { i -> out.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(out)
    }
    private fun say(text: String) = println("AndroEdit: $text")
    private suspend fun export(p: Project) = Uri.fromFile(Exporter.project(context, p, ExportOptions(shortSide = 360)) {})
    private fun at(uri: Uri, ms: Long, x: Float = 0.5f, y: Float = 0.5f): Int = MediaProbe.frame(context, uri, ms)!!.copy(Bitmap.Config.ARGB_8888, false).let { it.getPixel((x * (it.width - 1)).toInt(), (y * (it.height - 1)).toInt()) }
    private fun name(c: Int): String {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return when { r > b + 60 && g > b + 60 -> "yellow"; minOf(r, g, b) > 190 -> "white"; maxOf(r, g, b) < 40 -> "black"; r > g + 40 && r > b + 25 -> "red"; b > r + 40 && b > g + 20 -> "blue"; maxOf(r, g, b) - minOf(r, g, b) < 24 -> "grey"; else -> "%06x".format(c and 0xFFFFFF) }
    }

    /** The average change from one frame to the next, away from the edges. */
    private fun movement(uri: Uri): Double {
        FrameReader(context, uri).use { r ->
            var a = ByteBuffer.allocateDirect(r.frameBytes)
            var b = ByteBuffer.allocateDirect(r.frameBytes)
            r.read(a)
            var sum = 0.0
            var n = 0
            while (r.read(b) >= 0) {
                for (y in 60 until 300 step 6) for (x in 80 until 560 step 6) { sum += abs((a.get(y * r.width + x).toInt() and 255) - (b.get(y * r.width + x).toInt() and 255)); n++ }
                val t = a; a = b; b = t
            }
            return sum / n
        }
    }

    @Test fun shakeIsTakenOut() = runBlocking {
        val dx = FloatArray(60) { 7 * sin(it * 1.9f) + 4 * sin(it * 0.83f + 1) }
        val dy = FloatArray(60) { 6 * sin(it * 1.4f + 2) + 3 * sin(it * 2.3f) }
        val clip = MediaProbe.clip(context, video("shaky.mp4", 60) { x, y, t -> grey(texture(x + dx[t], y + dy[t])) })
        val began = System.currentTimeMillis()
        val r = MotionTools.steady(context, clip, Steadiness.STRONG) {}
        val before = movement(Uri.parse(clip.uri))
        val after = movement(Uri.fromFile(r.file))
        say("steady: change between frames %.1f to %.1f, zoom %.2f, ${System.currentTimeMillis() - began} ms".format(before, after, r.zoom))
        assertTrue(after < before * 0.35)
        assertEquals(clip.durationMs.toDouble(), MediaProbe.video(context, Uri.fromFile(r.file)).durationMs.toDouble(), 120.0)
    }

    @Test fun slowMotionGetsNewFrames() = runBlocking {
        val clip = MediaProbe.clip(context, video("fast.mp4", 30) { x, y, t -> grey(texture(x - 6f * t, y.toFloat())) }).copy(speed = 0.25f)
        val r = MotionTools.smooth(context, clip) {}
        val v = MediaProbe.video(context, Uri.fromFile(r.file))
        FrameReader(context, Uri.fromFile(r.file)).use { reader ->
            val f = ByteBuffer.allocateDirect(reader.frameBytes)
            var n = 0
            var err = 0.0
            var count = 0
            while (reader.read(f) >= 0) {
                // Every frame should show the scene as it would have been at that exact moment.
                val t = n * 0.25f * 30 / r.fps
                if (n in 8..90) for (y in 80 until 280 step 8) for (x in 200 until 600 step 8) { val d = (f.get(y * reader.width + x).toInt() and 255) - texture(x - 6f * t, y.toFloat()); err += d * d; count++ }
                n++
            }
            val psnr = 10 * kotlin.math.log10(255.0 * 255 / (err / count))
            say("smooth: $n frames, ${v.durationMs} ms, %.1f dB".format(psnr))
            assertTrue("got $psnr", psnr > 27)
            assertEquals(4_000.0, v.durationMs.toDouble(), 150.0)
        }
    }

    @Test fun somethingIsFollowed() = runBlocking {
        fun cx(t: Int) = 150 + t * 5
        fun cy(t: Int) = 120 + (60 * sin(t * 0.08f)).toInt()
        val clip = MediaProbe.clip(context, video("target.mp4", 60) { x, y, t ->
            val u = x - cx(t); val v = y - cy(t)
            if (abs(u) < 34 && abs(v) < 34) (if ((u + 40) / 12 % 2 == (v + 40) / 12 % 2) red else white) else grey(texture(x.toFloat(), y.toFloat()))
        })
        val p = Project(clips = listOf(clip))
        val path = MotionTools.follow(context, p, CoverKey(0, cx(30) / 640f, cy(30) / 360f, 76f / 640, 76f / 360), 1_000, 0L..2_000L) {}
        val worst = path.maxOf { k -> val t = k.atMs * 30 / 1000f; val i = t.toInt().coerceIn(0, 59); maxOf(abs(k.x - (150 + t * 5) / 640f), abs(k.y - cy(i) / 360f)) }
        say("follow: ${path.size} positions from ${path.first().atMs} to ${path.last().atMs} ms, worst error %.3f".format(worst))
        assertTrue(path.first().atMs < 150 && path.last().atMs > 1_800)
        assertTrue("worst error $worst", worst < 0.03f)
        val moved = MotionTools.attach(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 2_000, text = "hi", x = path[path.size / 2].x), path, 1_000, false)
        assertTrue(moved.tracked && moved.at(1_900).x > moved.at(100).x + 0.3f)
    }

    @Test fun newColoursMasksAndCuts() = runBlocking {
        val b = MediaProbe.clip(context, video("blue3.mp4", 60) { _, _, _ -> blue })
        val r = MediaProbe.clip(context, video("red3.mp4", 60) { _, _, _ -> red })
        val seen = LinkedHashMap<String, String>()
        val masked = export(Project(clips = listOf(b.copy(mask = Mask(MaskShape.OVAL, size = 0.6f)))))
        seen["mask middle"] = name(at(masked, 500)); seen["mask corner"] = name(at(masked, 500, 0.05f, 0.08f))
        seen["red without colour"] = name(at(export(Project(clips = listOf(r.copy(bands = List(8) { Band(sat = if (it == 0 || it == 7) -1f else 0f) })))), 500))
        seen["curve to black"] = name(at(export(Project(clips = listOf(r.copy(curves = Curves(all = listOf(CurveKnot(0f, 0f), CurveKnot(1f, 0f))))))), 500))
        val joined = export(Project(clips = listOf(b.copy(transition = Transition.DISSOLVE, transitionMs = 1000), r)))
        seen["before the dissolve"] = name(at(joined, 1_000)); seen["after it"] = name(at(joined, 3_000))
        val mix = at(joined, 2_000)
        say("dissolve middle %06x".format(mix and 0xFFFFFF))
        val wiped = export(Project(clips = listOf(b.copy(transition = Transition.WIPE, transitionMs = 1000), r)))
        seen["wipe shows both"] = listOf(0.05f, 0.95f).map { name(at(wiped, 2_000, it)) }.sorted().joinToString("+")
        val fx = export(Project(clips = listOf(b), layers = listOf(Layer(kind = LayerKind.FX, startMs = 500, endMs = 1_200, fx = VideoFx.INVERT, fxStrength = 1f))))
        seen["before the effect"] = name(at(fx, 200)); seen["during"] = name(at(fx, 800)); seen["after"] = name(at(fx, 1_600))
        val look = export(Project(clips = listOf(r), layers = listOf(Layer(kind = LayerKind.FX, startMs = 0, endMs = 2_000, look = "noir"))))
        seen["filter layer"] = name(at(look, 800))
        val cover = export(Project(clips = listOf(b), layers = listOf(Layer(kind = LayerKind.COVER, startMs = 0, endMs = 2_000, solid = 0xFFFFFFFF, coverW = 0.4f, coverH = 0.4f))))
        seen["solid cover"] = name(at(cover, 800)); seen["beside it"] = name(at(cover, 800, 0.1f))
        val framed = export(Project(clips = listOf(b), ratio = Ratio.SQUARE, backdrop = Backdrop.COLOUR, backColor = 0xFFFFFFFF))
        seen["canvas colour"] = name(at(framed, 500, 0.5f, 0.05f))
        say("new picture tools: $seen")
        assertTrue(Color.red(mix) > 50 && Color.blue(mix) > 50)
        assertEquals(
            listOf("blue", "black", "grey", "black", "blue", "red", "blue+red", "blue", "yellow", "blue", "grey", "white", "blue", "white"), seen.values.toList(),
        )
    }

    private fun level(a: FloatArray) = sqrt(a.sumOf { it * it.toDouble() } / a.size)

    @Test fun voicesSingingAndBeats() = runBlocking {
        val still = MediaProbe.clip(context, asset("face.jpg")).copy(endMs = 5_000)
        val voice = MediaProbe.sound(context, asset("speech.m4a"), 0, voice = true)
        suspend fun heard(s: Sound): FloatArray {
            val began = System.currentTimeMillis()
            var last = 0f
            val f = kotlinx.coroutines.withTimeoutOrNull(60_000) { Exporter.project(context, Project(clips = listOf(still), sounds = listOf(s)), ExportOptions(shortSide = 360)) { last = it } }
            say("${s.voice} ${s.vocals} reached $last in ${System.currentTimeMillis() - began} ms")
            return Pcm.mono16k(context, Uri.fromFile(f ?: error("${s.voice} ${s.vocals} never finished")))
        }
        /** How often the sound crosses zero says roughly how high it is. */
        fun height(a: FloatArray): Double { var n = 0; for (i in 1 until a.size) if ((a[i] > 0.004f) != (a[i - 1] > 0.004f)) n++; return n * 8_000.0 / a.size }
        val plain = heard(voice)
        val pitches = listOf(VoiceFx.DEEP, VoiceFx.HIGH, VoiceFx.PHONE, VoiceFx.HALL).associateWith { heard(voice.copy(voice = it)) }
        say("voice height ${height(plain).toInt()} Hz, " + pitches.map { (k, v) -> "${k.label} ${height(v).toInt()} Hz at level %.3f".format(level(v)) })
        assertTrue(height(pitches.getValue(VoiceFx.HIGH)) > height(plain) * 1.1 && height(pitches.getValue(VoiceFx.DEEP)) < height(plain) * 0.93)
        assertTrue(pitches.values.all { level(it) > level(plain) * 0.25 && abs(it.size - plain.size) < 4_000 })
        // Speech in both channels alike counts as singing in the middle.
        val file = Sounds.file(context, "street_light")
        val music = Sound(uri = Uri.fromFile(file).toString(), name = "", sourceMs = 13_714)
        val less = heard(music.copy(vocals = Vocals.WITHOUT))
        say("music level %.3f, with less singing %.3f".format(level(heard(music)), level(less)))
        assertTrue(level(less) > 0.005)
        val tempo = Beats.tempo(Beats.find(Pcm.mono16k(context, Uri.fromFile(file))))
        say("street light runs at $tempo, really 140")
        assertTrue(tempo in 137..143 || tempo in 68..72)
    }

    @Test fun textIsReadAloud() = runBlocking {
        val speaker = try { Speaker.open(context) } catch (e: Exception) { say("no voice on this device: ${e.message}"); return@runBlocking }
        try {
            say("voices: ${speaker.people.size}, first ${speaker.people.firstOrNull()}")
            val f = try { speaker.say(context, "Hello from the editor", speaker.people.firstOrNull()?.id, 1f, 1f) } catch (e: Exception) { say("the voice didn't answer: ${e.message}"); return@runBlocking }
            val s = MediaProbe.sound(context, Uri.fromFile(f), 0)
            say("speech is ${s.sourceMs} ms")
            assertTrue(s.sourceMs in 500..6_000)
        } finally { speaker.close() }
    }

    @Test fun fontsTilesAndBackups() = runBlocking {
        val painter = LayerPainter(context)
        val widths = Fonts.bundled.map { f ->
            assertTrue("${f.label} loads", Fonts.typeface(context, f.id) !== Typeface.DEFAULT_BOLD)
            painter.halfExtent(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 1, text = "Sample", font = f.id)).first
        }
        assertTrue("fonts differ", widths.map { (it * 10_000).toInt() }.toSet().size > 14)

        val face = MediaProbe.loadBitmap(context, asset("face.jpg"), 400)
        val tiles = HashMap<String, Bitmap>()
        FxThumbs.effects(face) { f, b -> tiles[f.name] = b }
        FxThumbs.transitions(face, Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.BLUE) }) { t, b -> tiles["t" + t.name] = b }
        fun print(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val base = print(tiles.getValue("NONE"))
        val same = tiles.filter { (k, v) -> k != "NONE" && print(v).let { p -> p.indices.count { i -> abs(Color.green(p[i]) - Color.green(base[i])) > 6 } < p.size / 100 } }.keys
        say("${tiles.size} tiles drawn, too close to the plain picture: $same")
        assertEquals(VideoFx.entries.size + Transition.entries.size - 1, tiles.size)
        assertTrue("$same", same.size <= 2)

        val clip = MediaProbe.clip(context, video("backup.mp4", 20) { _, _, _ -> blue })
        val p = Project(name = "Trip", clips = listOf(clip), layers = listOf(Layer(kind = LayerKind.TEXT, startMs = 0, endMs = 500, text = "hi")), sounds = listOf(Sound(uri = Template.BUILT_IN + "pop", name = "Pop", sourceMs = 90)))
        val zip = File(context.cacheDir, "trip.zip")
        ProjectFile.save(context, p, Uri.fromFile(zip)) {}
        File(Uri.parse(clip.uri).path!!).delete()
        val back = ProjectFile.open(context, Uri.fromFile(zip))
        assertEquals("Trip", back.name)
        assertEquals("hi", back.layers.single().text)
        assertEquals("blue", name(at(Uri.parse(back.clips.single().uri), 200)))
    }

    // ---- The screen -----------------------------------------------------------------------

    /** Reports labels that don't fit, and buttons that are tiny or lie on top of each other. */
    private fun audit(name: String) {
        val cut = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
            val r = mutableListOf<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(r)
            r.firstOrNull()?.takeIf { t -> t.didOverflowHeight || (0 until t.lineCount).any { t.isLineEllipsized(it) || t.getLineRight(it) - t.getLineLeft(it) > t.size.width + 1.5f } }?.layoutInput?.text?.text
        }.distinct()
        val density = context.resources.displayMetrics.density
        val buttons = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }
        fun label(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("") ?: "?").take(18)
        val tiny = buttons.filter { minOf(it.size.width, it.size.height) < 30 * density }.map { "${label(it)} ${(it.size.width / density).toInt()}x${(it.size.height / density).toInt()}" }.distinct()
        val over = mutableListOf<String>()
        for (i in buttons.indices) for (j in 0 until i) {
            val a = buttons[i].boundsInRoot; val b = buttons[j].boundsInRoot
            val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
            val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
            val inside = (w >= a.width - 1 && h >= a.height - 1) || (w >= b.width - 1 && h >= b.height - 1)
            if (w > 6 * density && h > 6 * density && !inside) (label(buttons[i]) to label(buttons[j])).let { (p, q) -> if (listOf("Add a clip", "Transition: ").none { k -> p.startsWith(k) || q.startsWith(k) }) over += "$p over $q" }  // these float above the timeline on purpose
        }
        if (cut.isNotEmpty() || tiny.isNotEmpty() || over.isNotEmpty()) say("look at $name: cut $cut, tiny $tiny, overlapping ${over.distinct().take(8)}")
    }

    private fun shot(name: String): Bitmap {
        ui.waitForIdle()
        Thread.sleep(700)
        audit(name)
        val b = (1..5).firstNotNullOf { InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: null.also { Thread.sleep(1_000) } }
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b.copy(Bitmap.Config.ARGB_8888, false)
    }

    @Volatile private var step = ""
    @Volatile private var since = 0L

    /** Says where the app is when one step takes far too long, which a timeout alone wouldn't. */
    private fun watch() = kotlin.concurrent.thread(isDaemon = true) {
        since = System.currentTimeMillis()
        var told = ""
        while (true) {
            Thread.sleep(1_000)
            if (System.currentTimeMillis() - since > 25_000 && told != step) {
                told = step
                val main = android.os.Looper.getMainLooper().thread
                say("1 stuck at '$step', main ${main.state}: " + main.stackTrace.take(45).filter { "androedit" in it.className || "compose" in it.className || it === main.stackTrace.firstOrNull() }.take(14).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber })
            }
        }
    }

    /** Long rows only hold what can be seen, so what is further along has to be scrolled to first. */
    private fun reveal(text: String) {
        val wanted = hasText(text) or hasContentDescription(text)
        if (ui.onAllNodes(wanted).fetchSemanticsNodes().isNotEmpty()) return
        val rows = ui.onAllNodes(hasScrollToNodeAction())
        for (i in rows.fetchSemanticsNodes().indices) if (runCatching { rows[i].performScrollToNode(wanted) }.isSuccess) return
    }

    private fun tap(text: String) {
        step = text
        since = System.currentTimeMillis()
        ui.waitForIdle()
        reveal(text)
        val byText = ui.onAllNodesWithText(text)
        val node = (if (byText.fetchSemanticsNodes().isNotEmpty()) byText else ui.onAllNodes(hasContentDescription(text))).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
    }

    @Test fun everyPanelOpens() {
        watch()
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        val a = runBlocking { MediaProbe.clip(context, asset("sound.mp4")) }
        val b = runBlocking { MediaProbe.clip(context, asset("face.jpg")) }
        val p = Project(name = "Panels", clips = listOf(a, b), sounds = listOf(Sound(uri = Template.BUILT_IN + "night_drive", name = "Night drive", sourceMs = 16_000, loop = true)))
        ui.runOnUiThread { app.open(Screen.Editor(p)) }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("Export").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(2_500)
        shot("p01_editor")
        tap("Effects"); Thread.sleep(3_000); shot("p02_effects"); tap("Glitch"); shot("p03_effect_added"); tap("Filters"); tap("Vivid"); shot("p04_filter"); tap("Done"); tap("Back to all tools")
        tap("Text"); shot("p05_text_menu"); tap("Title templates"); shot("p06_titles"); tap("Lower third"); shot("p07_title_added")
        for (t in listOf("Styles", "Font", "Colour", "Layout", "Motion")) { tap(t); shot("p08_text_$t"); tap("Done") }
        tap("Follow"); shot("p09_follow"); tap("Done"); tap("Back to all tools"); tap("Back to all tools")
        tap("Audio"); shot("p10_audio_menu"); tap("Text to speech"); Thread.sleep(2_000); shot("p11_speak"); tap("Done"); tap("Back to all tools")
        tap("Night drive"); tap("Level"); tap("Voice"); shot("p12_voice"); tap("Beats"); tap("Find the beats")
        ui.waitUntil(30_000) { ui.onAllNodesWithText("Every 2nd").fetchSemanticsNodes().isNotEmpty() }
        shot("p13_beats"); tap("Done"); tap("Back to all tools")
        tap("Edit"); shot("p14_clip_tools")
        for (t in listOf("Speed", "Volume", "Zoom", "Filters", "Effects", "Transition", "Mask", "Steady", "Turn")) { tap(t); Thread.sleep(600); shot("p15_$t"); if (t == "Mask") { tap("Heart"); shot("p16_heart") }; tap("Done") }
        tap("Adjust"); shot("p17_adjust"); tap("Auto"); Thread.sleep(1_500); tap("Curves"); shot("p18_curves"); tap("Contrast"); tap("Colours"); shot("p19_colours"); tap("Done")
        tap("Crop"); shot("p20_crop"); tap("Apply crop")
        tap("Back to all tools"); tap("Canvas"); shot("p21_canvas"); tap("Done"); tap("Full screen"); shot("p22_full"); tap("Leave full screen")
        // Not with tap(): it would try to scroll to a button that already sits before the start of the timeline.
        ui.onAllNodesWithText("Mute clips").onFirst().performClick(); ui.waitForIdle()
        ui.onAllNodesWithText("Unmute").onFirst().performClick()
        ui.runOnUiThread { app.back() }
        shot("p23_home")
        val saved = app.drafts.first { it.id == p.id }
        say("panels left: fx ${saved.layers.filter { it.kind == LayerKind.FX }.map { "${it.fx} ${it.look}" }}, text ${saved.layers.count { it.kind == LayerKind.TEXT }}, beats ${saved.sounds.first().beats.size}, mask ${saved.clips[0].mask.shape}, adjust ${saved.clips[0].adjust}, curves flat ${saved.clips[0].curves.isFlat}")
        assertTrue(saved.layers.any { it.kind == LayerKind.FX && it.fx == VideoFx.GLITCH && it.look == "vivid" })
        assertEquals(2, saved.layers.count { it.kind == LayerKind.TEXT })
        assertTrue(saved.sounds.first().beats.size > 10)
        assertTrue(saved.clips.any { it.mask.shape == MaskShape.HEART } && saved.clips.any { !it.curves.isFlat } && saved.clips.any { it.adjust.sharpness > 0 })
        tap("Templates"); shot("p24_templates"); tap("Files"); shot("p25_files"); tap("Edit"); tap("All tools"); shot("p26_all_tools")
        ui.runOnUiThread { app.open(Screen.Photo(Uri.parse(b.uri))) }
        Thread.sleep(2_500)
        tap("Straighten"); shot("p27_straighten"); tap("Done"); tap("Adjust"); shot("p28_photo_adjust"); tap("Done"); tap("Text"); tap("Styles"); shot("p29_photo_text")
    }

    /** The average change between two pictures of one size, from 0 to 255. */
    private fun change(a: Bitmap, b: Bitmap): Double {
        assertEquals(a.width to a.height, b.width to b.height)
        var sum = 0L
        var n = 0
        for (y in 0 until a.height step 5) for (x in 0 until a.width step 5) { val p = a.getPixel(x, y); val q = b.getPixel(x, y); sum += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q)); n += 3 }
        return sum.toDouble() / n
    }

    /** Every setting of the photo editor does something, and what is saved looks like what was shown. */
    @Test fun photoTools() = runBlocking {
        val small = MediaProbe.loadBitmap(context, asset("face.jpg"), 3000)
        val base = Bitmap.createScaledBitmap(small, 2600, 2600, true).copy(Bitmap.Config.ARGB_8888, true)
        val engine = PhotoEngine(context)
        val painter = LayerPainter(context)
        val plain = PhotoEdit(base)
        val start = engine.preview(plain)
        assertEquals(1400, start.width)
        fun recipe(f: (Recipe) -> Recipe) = plain.copy(recipe = f(plain.recipe))
        val edits = linkedMapOf(
            "clarity" to recipe { it.copy(detail = Detail(clarity = 0.8f)) }, "texture" to recipe { it.copy(detail = Detail(texture = 0.9f)) }, "dehaze" to recipe { it.copy(detail = Detail(dehaze = 0.7f)) },
            "hdr" to recipe { it.copy(detail = Detail(hdr = 0.8f)) }, "noise" to recipe { it.copy(detail = Detail(smooth = 0.9f)) },
            "grain" to recipe { it.copy(film = Film(grain = 0.7f)) }, "glow" to recipe { it.copy(film = Film(glow = 0.8f)) }, "halo" to recipe { it.copy(film = Film(halation = 1f)) },
            "whites" to recipe { it.copy(adjust = Adjust(whites = 0.8f)) }, "blacks" to recipe { it.copy(adjust = Adjust(blacks = -0.8f)) }, "hue" to recipe { it.copy(adjust = Adjust(hue = 0.3f)) }, "tints" to recipe { it.copy(adjust = Adjust(darkTint = 0.7f, lightTint = 0.7f)) },
            "filter" to recipe { it.copy(look = "gold200") }, "curves" to recipe { it.copy(curves = Curves(all = listOf(CurveKnot(0f, 0f), CurveKnot(0.5f, 0.7f), CurveKnot(1f, 1f)))) }, "effect" to recipe { it.copy(fx = VideoFx.HALFTONE) },
            "people sharp" to plain.copy(focus = Focus(FocusMode.PERSON, blur = 0.8f)), "circle" to plain.copy(focus = Focus(FocusMode.CIRCLE, size = 0.3f, blur = 0.8f)), "band" to plain.copy(focus = Focus(FocusMode.BAND, size = 0.3f, turn = 20f)),
            "new background" to plain.copy(background = Background(Behind.COLOUR, 0xFF00C2FF)), "tilt" to plain.copy(tiltV = 0.6f, tiltH = -0.4f),
        )
        for ((name, e) in edits) {
            var began = System.nanoTime()
            val seen = engine.preview(e)
            val quick = (System.nanoTime() - began) / 1_000_000
            began = System.nanoTime()
            val saved = engine.full(e, painter)
            val whole = (System.nanoTime() - began) / 1_000_000
            assertEquals(base.width, saved.width)
            val d = change(start, seen)
            val off = change(seen, Bitmap.createScaledBitmap(saved, seen.width, seen.height, true))
            say("photo %-14s changes %5.1f, preview against saved %4.1f, %d ms and %d ms".format(name, d, off, quick, whole))
            assertTrue("$name does nothing", d > if (name == "halo") 0.02 else 0.25)
            assertTrue("$name looks different when saved: $off", off < 6)
        }
        // The space around a photo, in every style, never grows the picture.
        for (k in Edge.entries.drop(1)) {
            val f = engine.full(recipe { it.copy(surround = Surround(edge = k, colour = 0xFF336699)) }, painter)
            assertTrue("$k is ${f.width}x${f.height}", maxOf(f.width, f.height) in 2590..2601)
            if (k != Edge.FILM) assertEquals("$k", 0xFF336699.toInt(), f.getPixel(2, 2))
        }
        val tall = engine.full(recipe { it.copy(surround = Surround(ratio = 9f / 16, blurred = true)) }, painter)
        assertEquals(9.0 / 16, tall.width.toDouble() / tall.height, 0.01)
        // See-through stays see-through, also in the file.
        val clear = engine.full(plain.copy(background = Background(Behind.NOTHING)), painter)
        val file = QuickTools.saveBitmap(context, clear, "Test", PhotoFile.PNG)
        val again = MediaProbe.loadBitmap(context, file, 4000)
        say("see-through: corner alpha ${Color.alpha(again.getPixel(4, 4))}, middle ${Color.alpha(again.getPixel(again.width / 2, again.height / 2))}, type ${context.contentResolver.getType(file)}")
        assertTrue(Color.alpha(again.getPixel(4, 4)) < 30 && Color.alpha(again.getPixel(again.width / 2, again.height / 2)) > 220)
        assertEquals("image/png", context.contentResolver.getType(file))
        context.contentResolver.delete(file, null, null)
        // Lines, and an eraser that spares the photo.
        val line = Scribble(Pen.PEN, 0xFFFF0000, 0.03f, floatArrayOf(0.1f, 0.5f, 0.5f, 0.5f, 0.9f, 0.5f))
        val drawn = engine.full(plain.copy(scribbles = listOf(line, Scribble(Pen.ERASER, 0, 0.05f, floatArrayOf(0.7f, 0.4f, 0.7f, 0.6f)))), painter)
        assertEquals(0xFFFF0000.toInt(), drawn.getPixel(520, 1300))
        assertEquals(base.getPixel(1820, 1300), drawn.getPixel(1820, 1300))
        // Faces
        val faces = Retouch.faces(base)
        say("faces ${faces.size}, outline ${faces.firstOrNull()?.outline?.size}, eyes ${faces.firstOrNull()?.eyes?.size}, lips ${faces.firstOrNull()?.lips?.size}")
        assertTrue(faces.isNotEmpty() && faces[0].eyes.size == 2 && faces[0].lips != null)
        for ((name, p) in linkedMapOf("smooth" to Portrait(smooth = 1f), "light" to Portrait(light = 1f), "eyes" to Portrait(eyes = 1f), "teeth" to Portrait(teeth = 1f), "lips" to Portrait(lips = 1f), "slim" to Portrait(slim = 1f), "big" to Portrait(big = 1f))) {
            val began = System.nanoTime()
            val d = change(base, Retouch.portrait(base, faces, p))
            say("portrait $name changes %.3f, %d ms".format(d, (System.nanoTime() - began) / 1_000_000))
            assertTrue("portrait $name does nothing", d > if (name == "teeth") 0.0 else 0.002)
        }
        val spot = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).drawCircle(1300f, 1300f, 300f, android.graphics.Paint().apply { color = Color.WHITE }) }
        for (t in Touch.entries) {
            val d = Retouch.touch(base, spot, t, 0.8f, 0.05f)
            say("brush $t changes %.2f".format(change(base, d)))
            assertTrue("$t does nothing", change(base, d) > 0.01)
            assertEquals("$t reaches too far", base.getPixel(20, 20), d.getPixel(20, 20))
        }
        val grid = FloatArray(Retouch.GRID * Retouch.GRID * 2)
        Retouch.push(grid, android.graphics.PointF(0.5f, 0.5f), android.graphics.PointF(0.05f, 0f), 0.15f, base.width, base.height)
        assertTrue(change(base, Retouch.reshape(base, grid)) > 0.05)
    }

    /** The quick filmstrip shows the same pictures as Android's own thumbnails, whichever way up the video was filmed. */
    @Test fun filmstripsMatch() = runBlocking {
        for (turn in listOf(0, 90, 270)) {
            val out = File(context.cacheDir, "film$turn.mp4")
            val f = ByteBuffer.allocateDirect(w * h * 3 / 2)
            FrameWriter(context, out, w, h, turn, 6_000_000, 30f, null, null).use { writer ->
                for (t in 0 until 180) {
                    f.clear()
                    for (y in 0 until h) for (x in 0 until w) f.put((40 + x * 120 / w + (t / 30) * 14).toByte())
                    for (y in 0 until h / 2) for (x in 0 until w / 2) f.put((90 + y * 70 / (h / 2)).toByte())
                    for (y in 0 until h / 2) for (x in 0 until w / 2) f.put((170 - x * 60 / (w / 2)).toByte())
                    writer.write(f, t * 1_000_000L / 30)
                }
                writer.finish()
            }
            val uri = Uri.fromFile(out).toString()
            var apart = 0.0
            for (ms in listOf(0L, 1_000L, 2_400L, 4_900L)) {
                val quick = com.androedit.media.FilmFrames.get(context, uri, ms) ?: throw AssertionError("no quick picture at $ms, turned $turn")
                val r = android.media.MediaMetadataRetriever().apply { setDataSource(context, Uri.parse(uri)) }
                val slow = r.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)!!.copy(Bitmap.Config.ARGB_8888, false)
                r.release()
                assertEquals("shape, turned $turn", slow.width > slow.height, quick.width > quick.height)
                var sum = 0.0
                for (i in 1..9) for (j in 1..9) {
                    val a = quick.getPixel(quick.width * i / 10, quick.height * j / 10)
                    val b = slow.getPixel(slow.width * i / 10, slow.height * j / 10)
                    sum += listOf(16, 8, 0).sumOf { kotlin.math.abs((a shr it and 255) - (b shr it and 255)) } / 3.0
                }
                apart = maxOf(apart, sum / 81)
            }
            say("filmstrip turned $turn: at most %.1f of 255 apart from Android's".format(apart))
            assertTrue("turned $turn, the quick picture is $apart apart", apart < 7)
        }
    }

    /** The shortest sounds are shorter than the shortest length anything can be dragged to. */
    @Test fun shortThingsCanBeDragged() {
        val clip = runBlocking { MediaProbe.clip(context, asset("face.jpg")) }
        val p = Project(
            clips = listOf(clip, clip.copy(id = "b", endMs = 100)),
            sounds = listOf(Sound(id = "s", uri = Template.BUILT_IN + "pop", name = "Pop", sourceMs = 90, atMs = 40), Sound(id = "k", uri = Template.BUILT_IN + "click", name = "Click", sourceMs = 30)),
            layers = listOf(com.androedit.model.Layer(id = "l", kind = com.androedit.model.LayerKind.TEXT, startMs = 0, endMs = 100, text = "a")),
        )
        ui.runOnUiThread {
            val m = com.androedit.ui.EditorModel(context.applicationContext as android.app.Application, p) {}
            for (edge in com.androedit.ui.EditorModel.Edge.entries) for (by in listOf(-900L, -50L, 0L, 50L, 900L)) {
                m.grab()
                m.dragSound("s", edge, by, 20); m.dragSound("k", edge, by, 20); m.dragLayer("l", edge, by, 20)
                if (edge != com.androedit.ui.EditorModel.Edge.BODY) m.dragClip("b", edge, by, 20)
                m.letGo()
                val now = m.project
                assertTrue("a sound has no length after $edge $by: ${now.sounds}", now.sounds.all { it.durationMs > 0 && it.atMs >= 0 && it.startMs >= 0 })
                assertTrue("a layer has no length after $edge $by", now.layers.all { it.endMs > it.startMs })
            }
            m.release()
        }
    }

    /** A colour changed after the preview was put together shows in it, exactly as it will be saved. */
    @Test fun coloursFollowLive() = runBlocking {
        val clip = MediaProbe.clip(context, video("live.mp4", 30) { x, _, _ -> if (x < w / 2) red else blue }).copy(look = "vivid")
        val p = Project(clips = listOf(clip))
        val changes = mapOf(
            "filter" to clip.copy(look = "noir"), "slider" to clip.copy(look = "vivid", adjust = com.androedit.model.Adjust(exposure = 0.3f, warmth = 0.4f, vignette = 0.5f)),
            "nothing" to clip,
        )
        for ((name, changed) in changes) {
            val stage = com.androedit.media.Stage(p)
            val composition = com.androedit.media.Compositor.build(context, p, 640, 360, forPreview = true, stage = stage)
            stage.project = p.copy(clips = listOf(changed))
            val out = File(context.cacheDir, "live_$name.mp4")
            Exporter.run(context, composition, out, 6_000_000, onProgress = {})
            val saved = export(stage.project)
            for (x in listOf(0.25f, 0.75f)) {
                val a = at(Uri.fromFile(out), 500, x)
                val b = at(saved, 500, x)
                val apart = listOf(16, 8, 0).maxOf { kotlin.math.abs((a shr it and 255) - (b shr it and 255)) }
                say("live $name at $x: preview %06x, saved %06x".format(a and 0xFFFFFF, b and 0xFFFFFF))
                assertTrue("$name: preview and saved are $apart apart", apart <= 10)
            }
        }
    }

    /** Opens every tool of the photo editor and uses it once. */
    @Test fun photoScreens() {
        watch()
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        ui.runOnUiThread { app.open(Screen.Photo(asset("face.jpg"))) }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("Crop").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(800); shot("s01_photo")
        fun wait(name: String, ms: Long = 60_000) = ui.waitUntil(ms) { ui.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty() }
        fun drag(name: String, x0: Float = 0.35f, x1: Float = 0.6f, y: Float = 0.5f) = ui.onNode(hasContentDescription(name)).performTouchInput { swipe(Offset(width * x0, height * y), Offset(width * x1, height * (y + 0.03f)), 400) }
        tap("Straighten"); tap("Mirror"); shot("s02_turn"); tap("Done")
        tap("Filters"); tap("Gold film"); shot("s03_filters"); tap("Done")
        tap("Adjust"); for (t in listOf("Detail", "Film", "Curves", "Colours", "Tints")) { tap(t); shot("s04_$t") }; tap("Teal and orange"); tap("Reset"); tap("Done")
        tap("Effects"); Thread.sleep(3_000); tap("Vignette"); shot("s05_effects"); tap("Done")
        tap("Blur"); tap("Circle"); drag("Photo"); shot("s06_blur"); tap("Off"); tap("Done")
        tap("Background"); tap("Colour"); Thread.sleep(1_500); shot("s07_background"); tap("Keep"); tap("Done")
        tap("Frame"); tap("Instant"); shot("s08_frame"); tap("Shape"); tap("9:16"); shot("s09_shape"); tap("Done")
        tap("Portrait"); wait("Hold to see the original"); shot("s10_portrait"); tap("Apply")
        ui.waitUntil(60_000) { ui.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() }
        tap("Brush"); drag("Paint where you want the change"); tap("Warmer"); shot("s11_brush"); tap("Apply here"); wait("Hold to see the original"); tap("Done")
        tap("Heal"); ui.onNode(hasContentDescription("Tap what you want healed")).performTouchInput { click(Offset(width * 0.3f, height * 0.3f)) }; wait("Hold to see the original"); shot("s12_heal"); tap("Done")
        tap("Reshape"); drag("Drag to reshape"); Thread.sleep(500); shot("s13_reshape"); tap("Apply")
        ui.waitUntil(60_000) { ui.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() }
        tap("Draw"); drag("Draw on the photo"); tap("Neon"); drag("Draw on the photo", y = 0.3f); shot("s14_draw"); tap("Done")
        tap("Text"); shot("s15_text"); tap("Done"); tap("Options"); shot("s16_options"); tap("Duplicate"); tap("Done")
        tap("Undo"); tap("Redo"); shot("s17_all")
        ui.onNode(hasContentDescription("Photo")).performTouchInput { click(Offset(width * 0.03f, height * 0.03f)) }
        tap("More"); tap("Copy this look"); tap("Paste the look"); tap("PNG"); shot("s18_more"); tap("Done")
        val began = System.currentTimeMillis()
        tap("Save")
        ui.waitUntil(60_000) { app.render?.let { it.finished != null || it.error != null } == true }
        say("photo saved in ${System.currentTimeMillis() - began} ms, ${app.render?.error}")
        assertEquals(null, app.render?.error)
        shot("s19_saved")
    }

    /** Opens every tool that has a screen of its own and uses it, so the layout checks see each state. */
    @Test fun toolScreensOpen() {
        watch()
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        val clip = asset("sound.mp4")
        val face = asset("face.jpg")
        val pad = hasContentDescription("Paint over what you want removed")
        fun paint(fx: Float = 0.3f, tx: Float = 0.6f) = ui.onNode(pad).performTouchInput { swipe(Offset(width * fx, height * 0.5f), Offset(width * tx, height * 0.52f), 500) }
        fun share(name: String) { val r = ui.onNode(pad).fetchSemanticsNode().boundsInRoot; say("picture area on $name is ${(r.height * 100 / ui.activity.window.decorView.height).toInt()}% of the height") }

        ui.runOnUiThread { app.open(Screen.Clean(clip)) }
        ui.waitUntil(20_000) { ui.onAllNodes(pad).fetchSemanticsNodes().isNotEmpty() }
        shot("q01_clean"); share("Clean up")
        paint(); shot("q02_painted")
        for (t in listOf("Lasso", "Box", "Eraser", "Brush")) tap(t)
        tap("Undo last stroke"); tap("Redo stroke"); tap("Another mark"); shot("q03_two_marks"); tap("Remove mark 2")
        tap("Faster"); tap("Preview")
        ui.waitUntil(120_000) { ui.onAllNodesWithText("Keep painting").fetchSemanticsNodes().isNotEmpty() }
        shot("q04_preview"); tap("Keep painting"); tap("Moving object"); tap("Object"); shot("q05_object")
        ui.runOnUiThread { app.back() }

        for (t in Task.entries) {
            ui.runOnUiThread { app.open(Screen.Convert(clip, t)) }
            ui.waitUntil(20_000) { ui.onAllNodesWithText(t.action).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(1_200); shot("q10_$t")
            ui.runOnUiThread { app.back() }
        }
        ui.runOnUiThread { app.open(Screen.Collage(listOf(face, face, face))) }
        Thread.sleep(2_000)
        shot("q20_collage"); tap("Shape"); shot("q21_shape"); tap("4:5"); tap("Style"); shot("q22_style")
        ui.onNode(hasContentDescription("Collage. Tap a photo to select it, then drag or pinch.")).performTouchInput { click(Offset(width * 0.2f, height * 0.2f)) }
        Thread.sleep(500); shot("q23_picked"); tap("Closer"); tap("Done")
        ui.runOnUiThread { app.back(); app.open(Screen.Photo(face)) }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("Crop").fetchSemanticsNodes().isNotEmpty() }
        shot("q30_photo"); tap("Crop"); shot("q31_crop"); tap("1:1"); tap("Apply crop")
        tap("Clean up"); paint(0.45f, 0.55f); shot("q32_photo_clean"); share("photo Clean up"); tap("Remove it")
        ui.waitUntil(60_000) { ui.onAllNodes(hasContentDescription("Hold to see the original")).fetchSemanticsNodes().isNotEmpty() }
        shot("q33_photo_cleaned"); tap("Done"); shot("q34_photo_after")
        ui.runOnUiThread { app.back(); app.open(Screen.UseTemplate(app.templates.first())) }
        Thread.sleep(500); shot("q40_template")
        // It plays by itself, and stops and goes on with a tap.
        fun picture() = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)
        fun moving(): Boolean {
            // In a test the screen's own clock stands still unless it is moved on.
            repeat(10) { ui.mainClock.advanceTimeByFrame() }
            val i = picture() ?: return false
            repeat(14) { ui.mainClock.advanceTimeByFrame(); Thread.sleep(50) }
            val j = picture() ?: return false
            return (0 until 900).count { k -> val u = i.width * (3 + k % 30) / 36; val v = i.height * (15 + k / 30) / 90; i.getPixel(u, v) != j.getPixel(u, v) } > 60
        }
        val until = System.currentTimeMillis() + 45_000
        // Several times in a row: the screen opening is movement too.
        var row = 0
        while (row < 3 && System.currentTimeMillis() < until) { if (moving()) row++ else { row = 0; Thread.sleep(300) } }
        say("the template preview moved $row times in a row, ${(System.currentTimeMillis() - until + 45_000) / 1000} s after opening")
        assertTrue("the template should play by itself", row >= 3)
        shot("q41_template_playing"); tap("Turn the sound off"); tap("Turn the sound on"); tap("Template preview"); Thread.sleep(600); shot("q42_template_paused")
        ui.runOnUiThread { app.back(); app.homeTab = com.androedit.ui.HomeTab.TEMPLATES }
        Thread.sleep(2_500); shot("q43_templates")
    }

    /** Uses the trim screen the way a finger would, on its own and inside a project, and types times for everything that has them. */
    @Test fun trimAndDuration() {
        watch()
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        val video = asset("sound.mp4")
        val length = MediaProbe.video(context, video).durationMs
        fun wheel(name: String, ms: Long) = ui.onNode(hasContentDescription(name)).performSemanticsAction(SemanticsActions.SetProgress) { it(ms.toFloat()) }
        fun type(name: String, text: String) { step = name; ui.onNode(hasContentDescription(name)).performClick(); Thread.sleep(300); ui.onNode(hasContentDescription(name)).performTextReplacement(text); ui.waitForIdle() }
        fun saved() { ui.waitUntil(120_000) { ui.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty() || app.render?.error != null }; assertEquals(null, app.render?.error) }

        ui.runOnUiThread { app.open(Screen.Convert(video, Task.TRIM)) }
        ui.waitUntil(20_000) { ui.onAllNodes(hasContentDescription("Fine-tune the start")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(1_500); shot("r01_trim")
        val before = clocks()
        ui.onNode(hasContentDescription("Fine-tune the start")).performTouchInput { swipe(Offset(width * 0.2f, height / 2f), Offset(width * 0.8f, height / 2f), 400) }
        ui.waitForIdle()
        assertTrue("the wheel should move the start: $before", clocks() != before)
        tap("Zoom in"); tap("Zoom in"); shot("r02_zoomed")
        ui.onNode(hasContentDescription("Video strip")).performTouchInput { swipe(Offset(width * 0.6f, height / 2f), Offset(width * 0.4f, height / 2f), 400) }
        tap("Set the start here"); tap("Zoom out"); tap("Zoom out"); tap("To the end"); tap("To the start")
        tap("Cut out"); wheel("Fine-tune the start", 1_000); wheel("Fine-tune the end", 2_500); shot("r03_cut_out")
        ui.onAllNodesWithText("Cut out")[1].performClick()
        saved(); shot("r04_saved")
        val out = MediaProbe.video(context, app.render!!.finished!!.uri).durationMs
        say("cut 1.5 s out of $length ms: $out ms, ${app.render!!.finished!!.note}")
        assertEquals((length - 1_500).toDouble(), out.toDouble(), 250.0)
        ui.runOnUiThread { app.dismissRender(); app.back() }

        val a = runBlocking { MediaProbe.clip(context, video) }
        val b = runBlocking { MediaProbe.clip(context, asset("face.jpg")) }
        val p = Project(name = "Times", clips = listOf(a, b), sounds = listOf(Sound(uri = Template.BUILT_IN + "night_drive", name = "Night drive", sourceMs = 16_000, loop = true)))
        ui.runOnUiThread { app.open(Screen.Editor(p)) }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("Export").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(2_000)
        tap("Edit"); tap("Trim"); Thread.sleep(1_500); shot("r10_project_trim")
        wheel("Fine-tune the start", 500); wheel("Fine-tune the end", 2_500); tap("Apply trim"); Thread.sleep(1_500); shot("r11_trimmed")
        tap("Back to all tools"); tap("Effects"); tap("Glitch"); tap("Done"); tap("Duration"); shot("r12_duration")
        // An end before the start is waited out until the other end is typed as well.
        type("From seconds", "1.5"); type("To seconds", "2,75"); shot("r13_typed")
        tap("Done"); tap("Back to all tools")
        tap("Night drive"); tap("Duration"); type("From seconds", "1"); type("To seconds", "3"); shot("r14_sound"); tap("Done")
        tap("Export"); ui.waitUntil(30_000) { ui.onAllNodesWithText("Rebuilt at very high quality").fetchSemanticsNodes().isNotEmpty() }; shot("r15_export")
        ui.onAllNodesWithText("Rebuilt at very high quality").onFirst().assertExists()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.runOnUiThread { app.back() }
        Thread.sleep(1_000)
        val d = app.drafts.first { it.id == p.id }
        val fx = d.layers.first { it.kind == LayerKind.FX }
        say("clip ${d.clips[0].startMs}..${d.clips[0].endMs}, effect ${fx.startMs}..${fx.endMs}, sound ${d.sounds[0].atMs} for ${d.sounds[0].durationMs}")
        assertEquals(500L to 2_500L, d.clips[0].startMs to d.clips[0].endMs)
        assertEquals(1_500L to 2_750L, fx.startMs to fx.endMs)
        assertEquals(1_000L to 2_000L, d.sounds[0].atMs to d.sounds[0].durationMs)
    }
    private fun clocks() = ui.onAllNodes(SemanticsMatcher("a start time") { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Start ") } == true }).fetchSemanticsNodes().map { it.config[SemanticsProperties.ContentDescription] }.toString()
}
