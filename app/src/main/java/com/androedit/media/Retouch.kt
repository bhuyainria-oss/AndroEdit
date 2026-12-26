package com.androedit.media

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import com.androedit.model.Adjust
import com.androedit.model.Grade
import com.androedit.model.Looks
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One face. Every point is a fraction of the picture, and [width] and [height] are too. */
class FaceMap(val x: Float, val y: Float, val width: Float, val height: Float, val parts: Map<Int, List<PointF>>) {
    fun line(vararg kinds: Int): List<PointF> = kinds.flatMap { parts[it].orEmpty() }
    val outline get() = line(FaceContour.FACE)
    val eyes get() = listOf(line(FaceContour.LEFT_EYE), line(FaceContour.RIGHT_EYE)).filter { it.size > 3 }
    val brows get() = listOf(line(FaceContour.LEFT_EYEBROW_TOP) + line(FaceContour.LEFT_EYEBROW_BOTTOM).reversed(), line(FaceContour.RIGHT_EYEBROW_TOP) + line(FaceContour.RIGHT_EYEBROW_BOTTOM).reversed()).filter { it.size > 3 }
    val lips get() = (line(FaceContour.UPPER_LIP_TOP) + line(FaceContour.LOWER_LIP_BOTTOM)).takeIf { it.size > 5 }
    val mouth get() = (line(FaceContour.UPPER_LIP_BOTTOM) + line(FaceContour.LOWER_LIP_TOP)).takeIf { it.size > 5 }
}

/** Each from 0 to 1. */
data class Portrait(val smooth: Float = 0f, val light: Float = 0f, val eyes: Float = 0f, val teeth: Float = 0f, val lips: Float = 0f, val slim: Float = 0f, val big: Float = 0f)

enum class Touch(val label: String) {
    LIGHTEN("Lighten"), DARKEN("Darken"), COLOUR("More colour"), GREY("No colour"), WARM("Warmer"), COOL("Cooler"), CLEAR("Clearer"), SOFTEN("Softer"), BLUR("Blur"), PIXELS("Pixelate")
}

enum class Push(val label: String) { MOVE("Push"), SHRINK("Shrink"), GROW("Grow"), BACK("Put back") }

/** Changes that are painted into the photo itself. Everything blocks, so call it from a worker thread. */
object Retouch {
    fun faces(b: Bitmap): List<FaceMap> {
        val k = min(1f, 1280f / max(b.width, b.height))
        val s = if (k >= 1) b else Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true)
        val w = s.width.toFloat()
        val h = s.height.toFloat()
        // Contours only come for the nearest face, so the others are found in a second look and get a drawn outline.
        fun look(contours: Boolean) = FaceDetection.getClient(
            FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(0.08f)
                .setContourMode(if (contours) FaceDetectorOptions.CONTOUR_MODE_ALL else FaceDetectorOptions.CONTOUR_MODE_NONE).build(),
        ).use { d ->
            Tasks.await(d.process(InputImage.fromBitmap(s, 0))).map { f ->
                val r = f.boundingBox
                FaceMap(r.exactCenterX() / w, r.exactCenterY() / h, r.width() / w, r.height() / h, f.allContours.associate { c -> c.faceContourType to c.points.map { PointF(it.x / w, it.y / h) } })
            }
        }
        val near = look(true).filter { it.outline.size > 8 }
        return near + look(false).filter { f -> near.none { hypot((it.x - f.x) / f.width, (it.y - f.y) / f.height) < 0.5f } }
    }

    private fun shape(points: List<PointF>, w: Int, h: Int) = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x * w, p.y * h) else lineTo(p.x * w, p.y * h) }; close() }
    private fun oval(f: FaceMap, w: Int, h: Int) = Path().apply { addOval((f.x - f.width * 0.46f) * w, (f.y - f.height * 0.52f) * h, (f.x + f.width * 0.46f) * w, (f.y + f.height * 0.5f) * h, Path.Direction.CW) }
    private fun solid() = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private fun fresh(b: Bitmap) = b.copy(Bitmap.Config.ARGB_8888, true)
    private fun graded(b: Bitmap, a: Adjust) = Grades.apply(b, Grade(Looks.matrixFor(Looks.ORIGINAL, 1f, a), a), a)

    fun portrait(from: Bitmap, faces: List<FaceMap>, p: Portrait): Bitmap {
        var b = fresh(from)
        val w = b.width
        val h = b.height
        for (f in faces) {
            val face = f.width * w
            fun soft(share: Float) = solid().apply { val r = face * share; if (r > 0.5f) maskFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL) }
            fun area(paths: List<Path>, share: Float) = PhotoEngine.paint(w, h) { c -> val q = soft(share); paths.forEach { c.drawPath(it, q) } }
            val whole = if (f.outline.size > 8) shape(f.outline, w, h) else oval(f, w, h)
            if (p.smooth > 0) {
                val skin = PhotoEngine.paint(w, h) { c ->
                    c.drawPath(whole, soft(0.05f))
                    // Hair, eyes and lips are not skin.
                    val hole = soft(0.018f).apply { blendMode = android.graphics.BlendMode.CLEAR; style = Paint.Style.FILL_AND_STROKE; strokeWidth = face * 0.025f }
                    (f.eyes + f.brows + listOfNotNull(f.lips)).forEach { c.drawPath(shape(it, w, h), hole) }
                }
                NativePhoto.skin(b, skin, p.smooth, face / min(w, h))
            }
            if (p.light > 0) NativePhoto.mix(b, graded(b, Adjust(exposure = 0.3f, shadows = 0.35f)), area(listOf(whole), 0.12f), p.light)
            if (p.eyes > 0 && f.eyes.isNotEmpty()) {
                val clear = graded(b, Adjust(exposure = 0.22f, contrast = 0.12f, vibrance = 0.2f)).let { if (it === b || !it.isMutable) fresh(it) else it }
                NativePhoto.detail(clear, 0.6f, 0.6f, 0f, 0f, 0f)
                NativePhoto.mix(b, clear, area(f.eyes.map { shape(it, w, h) }, 0.012f), p.eyes)
            }
            val mouth = f.mouth
            if (p.teeth > 0 && mouth != null) NativePhoto.mix(b, graded(b, Adjust(saturation = -0.55f, exposure = 0.2f, warmth = -0.12f)), area(listOf(shape(mouth, w, h)), 0.006f), p.teeth)
            val lips = f.lips
            if (p.lips > 0 && lips != null) {
                val only = PhotoEngine.paint(w, h) { c -> c.drawPath(shape(lips, w, h), soft(0.012f)); if (mouth != null) c.drawPath(shape(mouth, w, h), solid().apply { blendMode = android.graphics.BlendMode.CLEAR }) }
                NativePhoto.mix(b, graded(b, Adjust(saturation = 0.45f, contrast = 0.12f, tint = 0.2f)), only, p.lips)
            }
        }
        if (p.slim > 0 || p.big > 0) {
            val grid = FloatArray(GRID * GRID * 2)
            for (f in faces) {
                val r = f.width * 0.34f
                val centre = PointF(f.x, f.y)
                if (p.slim > 0) {
                    // Jaw and cheeks move towards the middle; the forehead and chin stay.
                    val jaw = f.outline.ifEmpty { listOf(-1f, 1f).flatMap { s -> listOf(0.05f, 0.2f, 0.34f).map { PointF(f.x + s * f.width * 0.45f * (1 - it), f.y + f.height * it) } } }
                        .filter { it.y > f.y - f.height * 0.02f && it.y < f.y + f.height * 0.42f }
                    for (q in jaw) push(grid, q, PointF((centre.x - q.x) * 0.055f * p.slim * 12 / max(6, jaw.size), 0f), r, w, h)
                }
                if (p.big > 0) for (e in f.eyes) {
                    val c = PointF(e.map { it.x }.average().toFloat(), e.map { it.y }.average().toFloat())
                    scale(grid, c, (e.maxOf { it.x } - e.minOf { it.x }) * 1.15f, 0.22f * p.big, w, h)
                }
            }
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { NativePhoto.warp(it, b, grid, GRID, GRID) }
        }
        return b
    }

    // ---- Reshaping: a grid of offsets that say where each spot takes its colour from ------

    const val GRID = 97

    private inline fun near(grid: FloatArray, c: PointF, r: Float, w: Int, h: Int, change: (Int, Float, Float, Float) -> Unit) {
        val tall = h.toFloat() / w
        for (gy in 0 until GRID) for (gx in 0 until GRID) {
            val dx = gx / (GRID - 1f) - c.x
            val dy = (gy / (GRID - 1f) - c.y) * tall
            val d = (dx * dx + dy * dy) / (r * r)
            if (d < 4) change((gy * GRID + gx) * 2, exp(-d * 1.8f), dx, dy)
        }
    }

    /** Moves what lies around [at] by [by], both as fractions of the picture. */
    fun push(grid: FloatArray, at: PointF, by: PointF, r: Float, w: Int, h: Int) {
        val tall = h.toFloat() / w
        near(grid, at, r, w, h) { i, k, _, _ -> grid[i] -= by.x * k; grid[i + 1] -= by.y * tall * k }
    }

    /** Above 0 enlarges, below 0 shrinks. */
    fun scale(grid: FloatArray, at: PointF, r: Float, amount: Float, w: Int, h: Int) = near(grid, at, r, w, h) { i, k, dx, dy -> grid[i] -= dx * k * amount; grid[i + 1] -= dy * k * amount }

    fun restore(grid: FloatArray, at: PointF, r: Float, w: Int, h: Int) = near(grid, at, r, w, h) { i, k, _, _ -> grid[i] *= 1 - 0.35f * k; grid[i + 1] *= 1 - 0.35f * k }

    fun reshape(b: Bitmap, grid: FloatArray): Bitmap = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { NativePhoto.warp(it, fresh(b), grid, GRID, GRID) }

    // ---- Local changes --------------------------------------------------------------------

    /** Uses [touch] where [mask] was painted. */
    fun touch(b: Bitmap, mask: Bitmap, touch: Touch, amount: Float, brush: Float): Bitmap {
        val out = fresh(b)
        val where = PhotoEngine.bytes(if (mask.width == b.width && mask.height == b.height) mask else Bitmap.createScaledBitmap(mask, b.width, b.height, true))
        if (touch != Touch.PIXELS) NativePhoto.feather(where, b.width, b.height, brush * b.width * 0.16f)
        val side = min(b.width, b.height)
        val other = when (touch) {
            Touch.LIGHTEN -> graded(b, Adjust(exposure = 0.55f, shadows = 0.3f))
            Touch.DARKEN -> graded(b, Adjust(exposure = -0.6f))
            Touch.COLOUR -> graded(b, Adjust(saturation = 0.75f))
            Touch.GREY -> graded(b, Adjust(saturation = -1f))
            Touch.WARM -> graded(b, Adjust(warmth = 0.9f))
            Touch.COOL -> graded(b, Adjust(warmth = -0.9f))
            Touch.CLEAR -> fresh(b).also { NativePhoto.detail(it, 0.7f, 0.9f, 0f, 0f, 0f) }
            Touch.SOFTEN -> fresh(b).also { NativePhoto.detail(it, -0.7f, -0.9f, 0f, 0f, 0.5f) }
            Touch.BLUR -> fresh(b).also { NativePhoto.lens(it, ByteArray(b.width * b.height), 0.035f, 0f) }
            Touch.PIXELS -> {
                val cell = max(6, side / 34)
                Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, max(1, b.width / cell), max(1, b.height / cell), true), b.width, b.height, false)
            }
        }
        // Hiding something only half would not hide it.
        NativePhoto.mix(out, if (other.config == Bitmap.Config.ARGB_8888) other else fresh(other), where, if (touch == Touch.PIXELS || touch == Touch.BLUR) 1f else amount)
        return out
    }
}
