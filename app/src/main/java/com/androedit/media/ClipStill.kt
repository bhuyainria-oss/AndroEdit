package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.media3.common.util.GlUtil
import com.androedit.model.Adjust
import com.androedit.model.Backdrop
import com.androedit.model.Clip
import com.androedit.model.Cube
import com.androedit.model.Grade
import com.androedit.model.KeyBack
import com.androedit.model.KeyMode
import com.androedit.model.Looks
import com.androedit.model.Project
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.stream.IntStream
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Colour grading outside the GPU, for photos and stills. */
object Grades {
    private val cubes = java.util.concurrent.ConcurrentHashMap<String, Cube>()

    fun cube(context: Context, uri: String): Cube? = if (uri.isEmpty()) null else cubes[uri] ?: runCatching {
        Cube.parse(context.contentResolver.openInputStream(Uri.parse(uri))!!.use { it.readBytes().decodeToString() })
    }.getOrNull()?.also { cubes[uri] = it }

    fun of(context: Context, c: Clip) = Grade(Looks.matrixFor(c.look, c.lookStrength, c.adjust), c.adjust, c.curves, c.bands, cube(context, c.lut))

    /** The result of the grade, sharpness and vignette, as a new picture. */
    fun apply(source: Bitmap, g: Grade, a: Adjust): Bitmap {
        val w = source.width
        val h = source.height
        if (g.isLinear && a.sharpness <= 0f && a.vignette <= 0f) {
            if (g.isIdentity) return source
            // Android's own colour filter is much faster when it can do the job.
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val m = g.linear.toAndroid()
            Canvas(out).drawBitmap(source, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
            return out
        }
        val px = IntArray(w * h)
        (if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)).getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val table = Cube(Grade.SIZE, table(g))
        val shape = w.toFloat() / h
        val sharp = a.sharpness * 1.6f
        IntStream.range(0, h).parallel().forEach { y ->
            val c = FloatArray(3)
            for (x in 0 until w) {
                val i = y * w + x
                val p = px[i]
                for (k in 0..2) {
                    val s = 16 - 8 * k
                    var v = (p shr s and 255) / 255f
                    if (sharp > 0f) {
                        val n = ((px[y * w + max(0, x - 1)] shr s and 255) + (px[y * w + min(w - 1, x + 1)] shr s and 255) + (px[max(0, y - 1) * w + x] shr s and 255) + (px[min(h - 1, y + 1) * w + x] shr s and 255)) / 1020f
                        v = (v + (v - n) * sharp).coerceIn(0f, 1f)
                    }
                    c[k] = v
                }
                table.sample(c)
                if (a.vignette > 0f) {
                    val dx = ((x + 0.5f) / w - 0.5f) * min(shape, 1f)
                    val dy = ((y + 0.5f) / h - 0.5f) * min(1 / shape, 1f)
                    val t = ((hypot(dx, dy) * 1.25f - 0.18f) / 0.57f).coerceIn(0f, 1f)
                    val k = 1 - a.vignette * t * t * (3 - 2 * t)
                    c[0] *= k; c[1] *= k; c[2] *= k
                }
                out[i] = (p and 0xFF000000.toInt()) or ((c[0] * 255 + 0.5f).toInt() shl 16) or ((c[1] * 255 + 0.5f).toInt() shl 8) or (c[2] * 255 + 0.5f).toInt()
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** A correction worked out from the picture: its exposure, contrast, colour cast and dullness. */
    fun auto(picture: Bitmap): Adjust {
        val s = Bitmap.createScaledBitmap(picture, 96, 96, true).let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
        val px = IntArray(96 * 96).also { s.getPixels(it, 0, 96, 0, 0, 96, 96) }
        val luma = FloatArray(px.size)
        var r = 0f; var g = 0f; var b = 0f; var colour = 0f
        px.forEachIndexed { i, p ->
            val x = Color.red(p) / 255f; val y = Color.green(p) / 255f; val z = Color.blue(p) / 255f
            luma[i] = 0.2126f * x + 0.7152f * y + 0.0722f * z
            r += x; g += y; b += z
            colour += maxOf(x, y, z) - minOf(x, y, z)
        }
        luma.sort()
        val low = luma[luma.size / 50]
        val high = luma[luma.size - 1 - luma.size / 50]
        val middle = luma[luma.size / 2]
        val n = px.size
        colour /= n
        fun near(v: Float, most: Float) = (v.coerceIn(-most, most) * 100).toInt() / 100f
        return Adjust(
            exposure = near((0.46f - middle) * 0.9f, 0.35f), contrast = near((0.86f - (high - low)) * 0.5f, 0.25f).coerceAtLeast(0f),
            shadows = near((0.1f - low) * 1.6f, 0.3f).coerceAtLeast(0f), highlights = near((0.93f - high) * 1.5f, 0.3f).coerceAtMost(0f),
            warmth = near((b - r) / n * 0.9f, 0.2f), tint = 0f, vibrance = near((0.34f - colour) * 0.9f, 0.3f).coerceAtLeast(0f), sharpness = 0.15f,
        )
    }

    private fun table(g: Grade): FloatArray {
        val n = Grade.SIZE
        val v = FloatArray(n * n * n * 3)
        val c = FloatArray(3)
        for (b in 0 until n) for (y in 0 until n) for (r in 0 until n) {
            c[0] = r / (n - 1f); c[1] = y / (n - 1f); c[2] = b / (n - 1f)
            g.apply(c)
            c.copyInto(v, (b * n * n + y * n + r) * 3)
        }
        return v
    }
}

/** One frame of a clip, finished the way the player would show it, apart from effects and zoom, which the shader adds. */
object ClipStill {
    /** Blocks, so call it from a worker thread. */
    fun render(context: Context, project: Project, c: Clip, intoMs: Long, w: Int, h: Int): Bitmap? {
        val side = min(4096, (max(w, h) / min(1f, min(c.crop.width, c.crop.height).coerceAtLeast(0.2f))).toInt())
        val uri = Uri.parse(c.uri)
        var b = (if (c.isImage) runCatching { MediaProbe.loadBitmap(context, uri, side) }.getOrNull() else MediaProbe.frame(context, uri, c.sourceAt(intoMs), maxSide = side)) ?: return null
        if (!c.crop.isFull) {
            val x = (c.crop.left * b.width).toInt().coerceIn(0, b.width - 1)
            val y = (c.crop.top * b.height).toInt().coerceIn(0, b.height - 1)
            b = Bitmap.createBitmap(b, x, y, (c.crop.width * b.width).toInt().coerceIn(1, b.width - x), (c.crop.height * b.height).toInt().coerceIn(1, b.height - y))
        }
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        fun tiny(s: Bitmap, across: Int) = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(s, max(1, s.width / 4), max(1, s.height / 4), true), across, max(1, across * s.height / s.width), true)
        if (c.cutout.mode != KeyMode.NONE) {
            val front = PictureCutout.apply(b, c.cutout)
            val back = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(back)
            val picture = if (c.cutout.back == KeyBack.PICTURE) runCatching { MediaProbe.loadBitmap(context, Uri.parse(c.cutout.backUri), side) }.getOrNull() else null
            when {
                c.cutout.back == KeyBack.BLUR -> canvas.drawBitmap(tiny(b, 28), null, RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), smooth)
                picture != null -> cover(canvas, picture, b.width.toFloat(), b.height.toFloat(), 1f, smooth)
                else -> canvas.drawColor(c.cutout.backColor.toInt())
            }
            canvas.drawBitmap(front, 0f, 0f, smooth)
            b = back
        }
        if (c.flipH || c.flipV || c.rotation != 0) {
            val m = Matrix().apply { postScale(if (c.flipH) -1f else 1f, if (c.flipV) -1f else 1f); postRotate(c.rotation.toFloat()) }
            b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        }
        b = Grades.apply(b, Grades.of(context, c), c.adjust)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        when (project.backdrop) {
            Backdrop.FILL -> { cover(canvas, b, w.toFloat(), h.toFloat(), 1f, smooth); return out }
            Backdrop.BLUR, Backdrop.DEEP_BLUR -> {
                val deep = project.backdrop == Backdrop.DEEP_BLUR
                cover(canvas, tiny(b, if (deep) 10 else 22), w.toFloat(), h.toFloat(), 1.12f, smooth)
                canvas.drawColor(Color.argb(if (deep) 158 else 115, 0, 0, 0))
            }
            Backdrop.WHITE -> canvas.drawColor(Color.WHITE)
            Backdrop.COLOUR -> canvas.drawColor(project.backColor.toInt())
            Backdrop.BLACK -> canvas.drawColor(Color.BLACK)
        }
        val k = min(w.toFloat() / b.width, h.toFloat() / b.height)
        canvas.drawBitmap(b, null, RectF((w - b.width * k) / 2, (h - b.height * k) / 2, (w + b.width * k) / 2, (h + b.height * k) / 2), smooth)
        return out
    }

    private fun cover(canvas: Canvas, b: Bitmap, w: Float, h: Float, zoom: Float, paint: Paint) {
        val k = max(w / b.width, h / b.height) * zoom
        canvas.drawBitmap(b, null, RectF((w - b.width * k) / 2, (h - b.height * k) / 2, (w + b.width * k) / 2, (h + b.height * k) / 2), paint)
    }
}

/** The last frame before each cut and the first one after it, made ahead of time so that both clips can be on screen together. */
class JointStills(private val context: Context, private val project: Project, private val w: Int, private val h: Int) {
    private val worker = Executors.newSingleThreadExecutor()
    private val waiting = HashMap<Pair<Int, Boolean>, Future<Bitmap?>>()
    private val textures = LinkedHashMap<Pair<Int, Boolean>, Int>()

    private fun ask(key: Pair<Int, Boolean>) = waiting.getOrPut(key) {
        worker.submit<Bitmap?> {
            val c = project.clips[if (key.second) key.first else key.first + 1]
            runCatching { ClipStill.render(context, project, c, if (key.second) max(0, c.durationMs - 40) else 0, w, h) }
                .onFailure { android.util.Log.e("AndroEdit", "Transition picture failed", it) }.getOrNull()
        }
    }

    fun prepare(joint: Int) { for (k in listOf(joint to true, joint to false)) if (k !in textures) ask(k) }

    /** The picture from the clip before the cut when [first], otherwise from the one after. 0 when it couldn't be made. */
    fun texture(joint: Int, first: Boolean): Int {
        val key = joint to first
        textures[key]?.let { return it }
        prepare(joint)
        val b = ask(key).get()
        waiting.remove(key)
        // Drawn upside down, because textures start at the bottom.
        val id = if (b == null) 0 else GlUtil.createTexture(Bitmap.createBitmap(b, 0, 0, w, h, Matrix().apply { postScale(1f, -1f) }, false))
        textures[key] = id
        while (textures.size > 4) textures.remove(textures.keys.first())?.let { if (it != 0) GlUtil.deleteTexture(it) }
        return id
    }

    fun release() {
        worker.shutdownNow()
        textures.values.forEach { if (it != 0) GlUtil.deleteTexture(it) }
        textures.clear()
    }
}
