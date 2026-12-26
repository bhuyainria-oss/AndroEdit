package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import com.androedit.model.Adjust
import com.androedit.model.Band
import com.androedit.model.Box
import com.androedit.model.Curves
import com.androedit.model.Grade
import com.androedit.model.Layer
import com.androedit.model.Looks
import com.androedit.model.VideoFx
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** How fine structure is treated. From -1 to 1, except [hdr] and [smooth], which start at 0. */
data class Detail(val clarity: Float = 0f, val texture: Float = 0f, val dehaze: Float = 0f, val hdr: Float = 0f, val smooth: Float = 0f)

/** What film adds by itself. From 0 to 1. */
data class Film(val glow: Float = 0f, val halation: Float = 0f, val grain: Float = 0f, val size: Float = 0.3f)

enum class FocusMode(val label: String) { NONE("Off"), PERSON("People"), CIRCLE("Circle"), BAND("Band") }

/** What stays sharp. Places are fractions of the picture; [size] is measured against its shorter side. */
data class Focus(val mode: FocusMode = FocusMode.NONE, val x: Float = 0.5f, val y: Float = 0.5f, val size: Float = 0.5f, val turn: Float = 0f, val blur: Float = 0.4f, val lights: Float = 0.4f)

enum class Behind(val label: String) { KEEP("Keep"), COLOUR("Colour"), PICTURE("Picture"), NOTHING("See-through") }

data class Background(val kind: Behind = Behind.KEEP, val colour: Long = 0xFFF2EFE8, val uri: String = "")

enum class Edge(val label: String) { NONE("None"), LINE("Border"), DOUBLE("Double"), INSTANT("Instant"), FILM("Film strip"), ROUND("Rounded"), FLOAT("Floating"), TORN("Torn paper") }

/** The space around the picture. [ratio] is the shape of the whole, or null to follow the picture. */
data class Surround(val edge: Edge = Edge.NONE, val width: Float = 0.35f, val colour: Long = 0xFFFFFFFF, val ratio: Float? = null, val blurred: Boolean = false)

enum class Pen(val label: String) { PEN("Pen"), MARKER("Marker"), NEON("Neon"), DASH("Dashes"), ERASER("Eraser") }

/** One drawn line. Points are x and y in turn, as fractions of the finished picture; [width] is a fraction of its width. */
class Scribble(val pen: Pen, val colour: Long, val width: Float, val points: FloatArray)

/** The part of an edit that can be used on other photos too. */
data class Recipe(
    val look: String = Looks.ORIGINAL, val strength: Float = 1f, val adjust: Adjust = Adjust(), val curves: Curves = Curves(), val bands: List<Band> = emptyList(),
    val detail: Detail = Detail(), val film: Film = Film(), val fx: VideoFx = VideoFx.NONE, val fxStrength: Float = 0.6f, val surround: Surround = Surround(),
)

/** Everything done to a photo. [base] is the photo itself, with retouching already in it. */
data class PhotoEdit(
    val base: Bitmap, val crop: Box = Box(), val turns: Int = 0, val flip: Boolean = false, val flipV: Boolean = false, val straighten: Float = 0f, val tiltV: Float = 0f, val tiltH: Float = 0f,
    val recipe: Recipe = Recipe(), val focus: Focus = Focus(), val background: Background = Background(), val scribbles: List<Scribble> = emptyList(), val layers: List<Layer> = emptyList(),
) {
    val changed get() = copy(base = base) != PhotoEdit(base)
}

/** Turns an edit into a picture: quickly at screen size while editing, and once at full size for saving. */
class PhotoEngine(private val context: Context) {
    private val one = Mutex()
    private var small: Pair<Bitmap, Bitmap>? = null
    private var shaped: Pair<Any, Bitmap>? = null
    private var person: Pair<Any, ByteArray>? = null
    private var based: Pair<Any, Bitmap>? = null
    private var graded: Pair<Any, Bitmap>? = null

    private fun reduced(b: Bitmap): Bitmap {
        small?.let { if (it.first === b) return it.second }
        val k = PREVIEW / max(b.width, b.height)
        val s = if (k >= 1) b else Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true)
        small = b to s
        return s
    }

    /** What to show while editing, without drawn lines and layers. Only what changed is worked out again. */
    suspend fun preview(e: PhotoEdit): Bitmap = withContext(Dispatchers.Default) {
        one.withLock {
            ensureActive()  // somebody moved on while this waited
            val big = shapedSize(e)
            val a = shaped?.takeIf { it.first == shapeKey(e) }?.second ?: shape(e, reduced(e.base)).also { shaped = shapeKey(e) to it }
            ensureActive()
            val b = based?.takeIf { it.first == baseKey(e) }?.second ?: structure(e, a) { people(shapeKey(e), a) }.also { based = baseKey(e) to it }
            ensureActive()
            val c = graded?.takeIf { it.first == colourKey(e) }?.second ?: colour(e.recipe, b, big.first, big.second, e.background.kind == Behind.NOTHING).also { graded = colourKey(e) to it }
            ensureActive()
            surround(e.recipe.surround, c)
        }
    }

    /** The finished picture at the size of the original. */
    suspend fun full(e: PhotoEdit, painter: LayerPainter): Bitmap = withContext(Dispatchers.Default) {
        e.layers.forEach(painter::prepare)
        val a = shape(e, e.base)
        val c = colour(e.recipe, structure(e, a) { mask(a) }, a.width, a.height, e.background.kind == Behind.NOTHING)
        val out = surround(e.recipe.surround, c).let { if (it.isMutable && it !== e.base) it else it.copy(Bitmap.Config.ARGB_8888, true) }
        drawOver(Canvas(out), out.width.toFloat(), out.height.toFloat(), e, painter)
        out
    }

    fun drawOver(canvas: Canvas, w: Float, h: Float, e: PhotoEdit, painter: LayerPainter) {
        if (e.scribbles.isNotEmpty()) scribble(canvas, w, h, e.scribbles)
        painter.draw(canvas, w, h, e.layers, 0, animate = false)
    }

    private fun shapeKey(e: PhotoEdit): Any = listOf(System.identityHashCode(e.base), e.crop, e.turns, e.flip, e.flipV, e.straighten, e.tiltV, e.tiltH)
    private fun baseKey(e: PhotoEdit): Any = listOf(shapeKey(e), e.recipe.detail, e.focus, e.background)
    private fun colourKey(e: PhotoEdit): Any = listOf(baseKey(e), e.recipe.copy(surround = Surround(), detail = Detail()))

    private fun shapedSize(e: PhotoEdit): Pair<Int, Int> {
        val w = max(1, (e.crop.width * e.base.width).toInt())
        val h = max(1, (e.crop.height * e.base.height).toInt())
        return if (e.turns % 2 == 0) w to h else h to w
    }

    private fun people(key: Any, b: Bitmap) = person?.takeIf { it.first == key }?.second ?: mask(b).also { person = key to it }

    // ---- Steps, in the order they happen --------------------------------------------------

    private fun shape(e: PhotoEdit, base: Bitmap): Bitmap {
        val x = (e.crop.left * base.width).toInt().coerceIn(0, base.width - 1)
        val y = (e.crop.top * base.height).toInt().coerceIn(0, base.height - 1)
        val w = (e.crop.width * base.width).toInt().coerceIn(1, base.width - x)
        val h = (e.crop.height * base.height).toInt().coerceIn(1, base.height - y)
        val plain = e.turns == 0 && !e.flip && !e.flipV
        var b = if (plain && w == base.width && h == base.height) base else Bitmap.createBitmap(base, x, y, w, h, Matrix().apply { postScale(if (e.flip) -1f else 1f, if (e.flipV) -1f else 1f); postRotate(e.turns * 90f) }, true)
        if (e.straighten != 0f || e.tiltV != 0f || e.tiltH != 0f) {
            val bw = b.width.toFloat()
            val bh = b.height.toFloat()
            val m = Matrix()
            if (e.tiltV != 0f || e.tiltH != 0f) {
                // The narrower side is stretched to the full width, so the picture always fills its frame.
                val top = max(0f, e.tiltV) * 0.24f * bw
                val foot = max(0f, -e.tiltV) * 0.24f * bw
                val left = max(0f, e.tiltH) * 0.24f * bh
                val right = max(0f, -e.tiltH) * 0.24f * bh
                m.setPolyToPoly(floatArrayOf(top, left, bw - top, right, bw - foot, bh - right, foot, bh - left), 0, floatArrayOf(0f, 0f, bw, 0f, bw, bh, 0f, bh), 0, 4)
            }
            if (e.straighten != 0f) {
                // Turned and enlarged just enough that no empty corners show.
                val a = Math.toRadians(abs(e.straighten).toDouble())
                val k = max((bw * cos(a) + bh * sin(a)) / bw, (bw * sin(a) + bh * cos(a)) / bh).toFloat()
                m.postRotate(e.straighten, bw / 2, bh / 2)
                m.postScale(k, k, bw / 2, bh / 2)
            }
            val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            b = out
        }
        return b
    }

    private fun structure(e: PhotoEdit, from: Bitmap, people: () -> ByteArray): Bitmap {
        val d = e.recipe.detail
        val f = e.focus
        val g = e.background
        if (d == Detail() && f.mode == FocusMode.NONE && g.kind == Behind.KEEP) return from
        val b = from.copy(Bitmap.Config.ARGB_8888, true)
        if (d != Detail()) NativePhoto.detail(b, d.clarity, d.texture, d.dehaze, d.hdr, d.smooth)
        if (f.mode != FocusMode.NONE && f.blur > 0) NativePhoto.lens(b, if (f.mode == FocusMode.PERSON) people() else sharp(f, b.width, b.height), 0.003f + f.blur * f.blur * 0.06f, f.lights)
        if (g.kind == Behind.KEEP) return b
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val picture = if (g.kind == Behind.PICTURE && g.uri.isNotEmpty()) runCatching { MediaProbe.loadBitmap(context, Uri.parse(g.uri), max(b.width, b.height)) }.getOrNull() else null
        if (g.kind == Behind.COLOUR) c.drawColor(g.colour.toInt())
        if (picture != null) cover(c, picture, out.width.toFloat(), out.height.toFloat(), 1f)
        c.drawBitmap(cut(b, people()), 0f, 0f, null)
        return out
    }

    private fun colour(r: Recipe, from: Bitmap, fullW: Int, fullH: Int, seeThrough: Boolean): Bitmap {
        var b = Grades.apply(from, Grade(Looks.matrixFor(r.look, r.strength, r.adjust), r.adjust, r.curves, r.bands), r.adjust)
        val f = r.film
        if (f.glow > 0 || f.halation > 0 || f.grain > 0) {
            if (b === from || !b.isMutable) b = b.copy(Bitmap.Config.ARGB_8888, true)
            NativePhoto.finish(b, f.glow, f.halation, f.grain, f.size)
        }
        if (r.fx == VideoFx.NONE) return b
        val out = FxThumbs.still(b, r.fx, r.fxStrength, fullW, fullH)
        // Effects know nothing about see-through parts.
        if (seeThrough) Canvas(out).drawBitmap(b, null, android.graphics.Rect(0, 0, out.width, out.height), Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = android.graphics.BlendMode.DST_IN })
        return out
    }

    /** The picture inside its border and on its canvas. */
    private fun surround(s: Surround, b: Bitmap): Bitmap {
        if (s.edge == Edge.NONE && s.ratio == null) return b
        val w = b.width.toFloat()
        val h = b.height.toFloat()
        val side = min(w, h)
        val pad = side * (0.012f + s.width * 0.14f)
        val sides = when (s.edge) {
            Edge.NONE -> RectF()
            Edge.INSTANT -> RectF(pad, pad, pad, pad * 3.6f)
            Edge.FILM -> if (w >= h) RectF(0f, pad * 1.5f, 0f, pad * 1.5f) else RectF(pad * 1.5f, 0f, pad * 1.5f, 0f)
            else -> RectF(pad, pad, pad, pad)
        }
        var cw = w + sides.left + sides.right
        var ch = h + sides.top + sides.bottom
        val iw = cw
        val ih = ch
        s.ratio?.let { if (cw / ch < it) cw = ch * it else ch = cw / it }
        // The result keeps to the size of the photo, or a border would make every picture grow.
        val k = min(1f, max(w, h) / max(cw, ch))
        val out = Bitmap.createBitmap(max(1, (cw * k).toInt()), max(1, (ch * k).toInt()), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.scale(out.width / cw, out.height / ch)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (s.blurred) { cover(c, blurred(b), cw, ch, 1.15f); c.drawColor(0x33000000) } else c.drawColor(if (s.edge == Edge.FILM) 0xFF121214.toInt() else s.colour.toInt())
        val box = RectF((cw - iw) / 2 + sides.left, (ch - ih) / 2 + sides.top, (cw - iw) / 2 + sides.left + w, (ch - ih) / 2 + sides.top + h)
        val corner = side * 0.06f
        when (s.edge) {
            Edge.FLOAT, Edge.INSTANT -> {
                val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000; maskFilter = BlurMaskFilter(max(1f, pad * 0.4f), BlurMaskFilter.Blur.NORMAL) }
                if (s.edge == Edge.FLOAT) c.drawRect(RectF(box).apply { offset(0f, pad * 0.18f) }, shade)
                else if (s.blurred || s.ratio != null) {
                    val card = RectF(box.left - sides.left, box.top - sides.top, box.right + sides.right, box.bottom + sides.bottom)
                    c.drawRect(card, shade)
                    c.drawRect(card, Paint().apply { color = s.colour.toInt() })
                }
            }
            else -> Unit
        }
        c.save()
        if (s.edge == Edge.ROUND) c.clipPath(Path().apply { addRoundRect(box, corner, corner, Path.Direction.CW) })
        if (s.edge == Edge.TORN) c.clipPath(torn(box, side * 0.012f))
        c.drawBitmap(b, null, box, smooth)
        c.restore()
        if (s.edge == Edge.DOUBLE) {
            val gap = pad * 0.34f
            c.drawRect(RectF(box.left - gap, box.top - gap, box.right + gap, box.bottom + gap), Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, pad * 0.07f); color = if (light(s.colour)) 0xFF2A2A2E.toInt() else 0xFFF4F1EA.toInt() })
        }
        if (s.edge == Edge.FILM) holes(c, cw, ch, box, w >= h, pad)
        return out
    }

    private fun holes(c: Canvas, cw: Float, ch: Float, box: RectF, wide: Boolean, pad: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1ECDF.toInt() }
        val size = pad * 0.62f
        val step = size * 1.75f
        val along = if (wide) box.width() else box.height()
        val n = max(1, (along / step).toInt())
        for (i in 0 until n) {
            val at = (if (wide) box.left else box.top) + (i + 0.5f) * along / n
            for (edge in listOf((if (wide) box.top else box.left) - pad * 0.75f, (if (wide) box.bottom else box.right) + pad * 0.75f)) {
                val r = if (wide) RectF(at - size * 0.36f, edge - size / 2, at + size * 0.36f, edge + size / 2) else RectF(edge - size / 2, at - size * 0.36f, edge + size / 2, at + size * 0.36f)
                c.drawRoundRect(r, size * 0.16f, size * 0.16f, p)
            }
        }
    }

    /** A rectangle with an uneven, always equal, edge. */
    private fun torn(r: RectF, bite: Float): Path {
        val rnd = java.util.Random(7)
        val p = Path()
        fun side(x0: Float, y0: Float, x1: Float, y1: Float, nx: Float, ny: Float) {
            val n = 46
            for (i in 0..n) {
                val t = i / n.toFloat()
                val d = bite * (0.3f + 1.4f * rnd.nextFloat())
                val x = x0 + (x1 - x0) * t + nx * d
                val y = y0 + (y1 - y0) * t + ny * d
                if (p.isEmpty) p.moveTo(x, y) else p.lineTo(x, y)
            }
        }
        side(r.left, r.top, r.right, r.top, 0f, 1f)
        side(r.right, r.top, r.right, r.bottom, -1f, 0f)
        side(r.right, r.bottom, r.left, r.bottom, 0f, -1f)
        side(r.left, r.bottom, r.left, r.top, 1f, 0f)
        p.close()
        return p
    }

    private fun light(c: Long) = Color.luminance(c.toInt()) > 0.4f
    private fun blurred(b: Bitmap): Bitmap = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, max(1, b.width / 8), max(1, b.height / 8), true), 24, max(1, 24 * b.height / b.width), true).let { Bitmap.createScaledBitmap(it, it.width * 8, it.height * 8, true) }
    private fun cover(c: Canvas, b: Bitmap, w: Float, h: Float, zoom: Float) {
        val k = max(w / b.width, h / b.height) * zoom
        c.drawBitmap(b, null, RectF((w - b.width * k) / 2, (h - b.height * k) / 2, (w + b.width * k) / 2, (h + b.height * k) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    companion object {
        const val PREVIEW = 1400f

        /** The settings carried from one photo to the next. */
        var copied by androidx.compose.runtime.mutableStateOf<Recipe?>(null)

        /** Which parts show people, one byte per pixel. */
        fun mask(b: Bitmap): ByteArray {
            val k = min(1f, 1024f / max(b.width, b.height))
            val s = if (k >= 1) b else Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true)
            val sure = PictureCutout.sure(s)
            NativePhoto.follow(s, sure, 0.02f)
            if (s.width == b.width && s.height == b.height) return sure
            return bytes(Bitmap.createScaledBitmap(alpha(sure, s.width, s.height), b.width, b.height, true))
        }

        /** Sharp inside, soft towards the edge of the shape. */
        internal fun sharp(f: Focus, w: Int, h: Int): ByteArray {
            val side = min(w, h).toFloat()
            val a = Math.toRadians(f.turn.toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val out = ByteArray(w * h)
            java.util.stream.IntStream.range(0, h).parallel().forEach { y ->
                for (x in 0 until w) {
                    val dx = (x - f.x * w) / side
                    val dy = (y - f.y * h) / side
                    val d = if (f.mode == FocusMode.CIRCLE) kotlin.math.hypot(dx, dy) else abs(-s * dx + c * dy)
                    val r = f.size / 2 * if (f.mode == FocusMode.CIRCLE) 1f else 0.6f
                    val t = ((d - r) / (r * 0.9f + 0.04f)).coerceIn(0f, 1f)
                    out[y * w + x] = (255 * (1 - t * t * (3 - 2 * t))).toInt().toByte()
                }
            }
            return out
        }

        fun cut(b: Bitmap, keep: ByteArray): Bitmap {
            val out = b.copy(Bitmap.Config.ARGB_8888, true)
            out.setHasAlpha(true)
            // Taking away what is not kept: a picture of only alpha counts as a stencil, and can remove but not keep.
            val gone = ByteArray(keep.size) { (255 - (keep[it].toInt() and 255)).toByte() }
            Canvas(out).drawBitmap(alpha(gone, b.width, b.height), 0f, 0f, Paint().apply { color = Color.BLACK; blendMode = android.graphics.BlendMode.DST_OUT })
            return out
        }

        fun alpha(m: ByteArray, w: Int, h: Int): Bitmap {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
            val row = b.rowBytes
            if (row == w) { b.copyPixelsFromBuffer(ByteBuffer.wrap(m)); return b }
            val wide = ByteArray(row * h)
            for (y in 0 until h) System.arraycopy(m, y * w, wide, y * row, w)
            b.copyPixelsFromBuffer(ByteBuffer.wrap(wide))
            return b
        }

        /** How opaque each pixel is. */
        fun bytes(b: Bitmap): ByteArray {
            val a = if (b.config == Bitmap.Config.ALPHA_8) b else b.extractAlpha()
            val all = ByteArray(a.rowBytes * a.height)
            a.copyPixelsToBuffer(ByteBuffer.wrap(all))
            if (a.rowBytes == a.width) return all
            return ByteArray(a.width * a.height) { all[it / a.width * a.rowBytes + it % a.width] }
        }

        /** Draws a mask with [draw] on a transparent sheet. */
        fun paint(w: Int, h: Int, draw: (Canvas) -> Unit): ByteArray = bytes(Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8).also { draw(Canvas(it)) })

        fun scribble(canvas: Canvas, w: Float, h: Float, lines: List<Scribble>) {
            // The eraser must only reach the lines, not the photo below them.
            canvas.saveLayer(0f, 0f, w, h, null)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            for (s in lines) {
                val q = s.points
                val path = Path()
                if (q.size < 4) { path.moveTo(q[0] * w, q[1] * h); path.lineTo(q[0] * w + 0.1f, q[1] * h) } else {
                    path.moveTo(q[0] * w, q[1] * h)
                    // Through the middles, so that corners between two touches come out round.
                    for (i in 2 until q.size - 2 step 2) path.quadTo(q[i] * w, q[i + 1] * h, (q[i] + q[i + 2]) / 2 * w, (q[i + 1] + q[i + 3]) / 2 * h)
                    path.lineTo(q[q.size - 2] * w, q[q.size - 1] * h)
                }
                val width = max(1f, s.width * w)
                p.reset()
                p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
                p.strokeWidth = width
                p.color = s.colour.toInt()
                when (s.pen) {
                    Pen.PEN -> canvas.drawPath(path, p)
                    Pen.MARKER -> { p.alpha = 110; p.strokeCap = Paint.Cap.SQUARE; p.strokeWidth = width * 1.8f; canvas.drawPath(path, p) }
                    Pen.NEON -> {
                        p.maskFilter = BlurMaskFilter(width * 1.6f, BlurMaskFilter.Blur.NORMAL); p.strokeWidth = width * 1.7f; canvas.drawPath(path, p)
                        p.maskFilter = null; p.strokeWidth = width; canvas.drawPath(path, p)
                        p.color = Color.WHITE; p.alpha = 220; p.strokeWidth = width * 0.45f; canvas.drawPath(path, p)
                    }
                    Pen.DASH -> { p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(width * 2.2f, width * 2.4f), 0f); canvas.drawPath(path, p) }
                    Pen.ERASER -> { p.blendMode = android.graphics.BlendMode.CLEAR; p.strokeWidth = width * 1.6f; canvas.drawPath(path, p) }
                }
            }
            canvas.restore()
        }
    }
}
