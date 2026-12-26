package com.androedit

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.androedit.media.MediaProbe
import com.androedit.model.Project
import com.androedit.ui.AppModel
import com.androedit.ui.Screen
import com.androedit.ui.Thumbs
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** How long somebody waits to see what they did. Written to run on earlier versions as well, for comparing. */
class SpeedTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val phone get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private fun say(t: String) = println("AndroEdit: speed $t")

    private fun tap(text: String) {
        ui.waitForIdle()
        if (ui.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().isEmpty()) {
            val rows = ui.onAllNodes(hasScrollToNodeAction())
            for (i in rows.fetchSemanticsNodes().indices) if (runCatching { rows[i].performScrollToNode(hasText(text)) }.isSuccess) break
        }
        val named = ui.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        val n = ui.onAllNodes(if (named) hasText(text) else hasContentDescription(text)).onFirst()
        runCatching { n.performScrollTo() }
        n.performClick()
    }

    private fun wait(text: String) = ui.waitUntil(30_000) { ui.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun colours(b: Bitmap): IntArray {
        val s = b.copy(Bitmap.Config.ARGB_8888, false)
        val out = IntArray(3)
        var n = 0
        // The middle of the picture, well above the panel.
        for (y in s.height * 22 / 100..s.height * 34 / 100 step 12) for (x in s.width * 4 / 10..s.width * 6 / 10 step 12) {
            val p = s.getPixel(x, y); out[0] += p shr 16 and 255; out[1] += p shr 8 and 255; out[2] += p and 255; n++
        }
        return IntArray(3) { out[it] / n }
    }

    /** Drags the strength of a filter from one end to the other for three seconds, and counts how often the picture changed meanwhile. */
    private fun drag(name: String) {
        ui.waitForIdle()
        Thread.sleep(2_500)
        runCatching { ui.onAllNodes(hasContentDescription("Strength")).onFirst().performScrollTo() }
        ui.waitForIdle()
        val r = ui.onAllNodes(hasContentDescription("Strength")).onFirst().fetchSemanticsNode().boundsInWindow
        val y = r.center.y.toInt()
        say(". $name slider at $r, texts ${ui.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().size}")
        fun texts() = ui.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString() }
        say(". before ${texts().take(30)}")
        phone.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)?.let { b ->
            say(". $name grid " + (1..23).joinToString(" | ") { j -> (1..5).joinToString(" ") { i -> "%06x".format(b.getPixel(b.width * i / 6, b.height * j / 24) and 0xFFFFFF) } })
        }
        val seen = mutableListOf<Pair<Long, IntArray>>()
        val began = System.nanoTime()
        val fd = phone.executeShellCommand("input swipe ${(r.right - r.width * 0.06f).toInt()} $y ${(r.left + r.width * 0.06f).toInt()} $y 3000")
        while (System.nanoTime() - began < 7_000_000_000) {
            val b = phone.takeScreenshot() ?: continue
            seen += (System.nanoTime() - began) / 1_000_000 to colours(b)
            Thread.sleep(20)
        }
        fd.close()
        say(". after ${texts().take(30)}")
        say(". now ${System.currentTimeMillis() % 100000}, picture ${seen.last().second.toList()} was ${seen.first().second.toList()}")
        val end = seen.last().second
        fun far(a: IntArray, b: IntArray) = a.indices.maxOf { abs(a[it] - b[it]) }
        val changes = seen.zipWithNext().filter { (a, b) -> far(a.second, b.second) >= 2 }.map { it.second.first }
        val settled = seen.indexOfLast { far(it.second, end) >= 3 }.let { if (it + 1 < seen.size) seen[it + 1].first else -1 }
        say("$name: the picture changed ${changes.count { it < 3_300 }} times during the drag of ${seen.count { it.first < 3_300 }} looks, first after ${changes.firstOrNull() ?: -1} ms, settled at $settled ms, moved by ${far(seen.first().second, end)}")
    }

    @Test fun waiting() {
        val app = ViewModelProvider(ui.activity)[AppModel::class.java]
        val video = File("/data/local/tmp/perf.mp4").let { f -> File(context.filesDir, "perf.mp4").also { o -> f.inputStream().use { i -> o.outputStream().use { i.copyTo(it) } } } }
        val uri = Uri.fromFile(video)
        runBlocking { MediaProbe.frame(context, uri, 100) }
        // A filmstrip, as when a video is opened or the timeline is zoomed.
        for (round in 0..2) {
            val began = System.nanoTime()
            val got = runBlocking { (0 until 20).map { i -> async { Thumbs.load(context, uri.toString(), i * 1_900L + round * 40, false) } }.awaitAll() }
            say("filmstrip of 20 frames: ${(System.nanoTime() - began) / 1_000_000} ms, ${got.count { it != null }} read")
        }
        val clip = runBlocking { MediaProbe.clip(context, uri) }.copy(look = "sepia")
        ui.runOnUiThread { app.open(Screen.Editor(Project(name = "Speed", clips = listOf(clip)))) }
        wait("Export"); Thread.sleep(3_000)
        tap("Edit"); tap("Filters"); wait("Strength"); drag("video filter")
        ui.runOnUiThread { while (app.stack.size > 1) app.back() }
        val photo = File(context.filesDir, "perf.jpg").also { o -> runBlocking { MediaProbe.frame(context, uri, 5_000)!! }.let { b -> o.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) } } }
        ui.runOnUiThread { app.open(Screen.Photo(Uri.fromFile(photo))) }
        wait("Filters"); Thread.sleep(2_000); tap("Filters"); Thread.sleep(800)
        tap("Sepia"); wait("Strength"); drag("photo filter")
    }
}
