package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.media3.effect.BitmapOverlay
import com.androedit.model.Blend
import com.androedit.model.KeyMode
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.LayerMotion
import com.androedit.model.LoopMotion
import com.androedit.model.Mask
import com.androedit.model.MaskShape
import com.androedit.model.Project
import com.androedit.model.TextAlign
import com.androedit.model.TypeFace
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Layers drawn on a canvas; covers and overlay videos are drawn by the GPU instead. */
val Layer.painted get() = kind != LayerKind.COVER && kind != LayerKind.VIDEO && kind != LayerKind.FX

/** Draws text, stickers and pictures. The preview and the export both use it, so they always match. */
class LayerPainter(private val context: Context) {
    private val images = HashMap<String, Bitmap?>()
    private val coming = HashSet<String>()

    /** When set, pictures are read in the background, and this is called once one can be drawn. Otherwise drawing waits for them. */
    @Volatile var onReady: (() -> Unit)? = null

    /** Whether picture layers mix with what is already on the canvas. Only photos are drawn that way; in a video the GPU does it. */
    var blends = false

    /** How large pictures are loaded. */
    var side = 1280
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)

    fun image(uri: String): Bitmap? {
        synchronized(images) { if (uri in images) return images[uri] }
        val tell = onReady ?: return load(uri)
        if (synchronized(images) { coming.add(uri) }) LOADER.execute { load(uri); tell() }
        return null
    }

    private fun load(uri: String): Bitmap? {
        val b = runCatching { MediaProbe.loadBitmap(context, Uri.parse(uri), side) }.getOrNull()
        synchronized(images) { images[uri] = b; coming.remove(uri) }
        return b
    }

    /** Cuts out or masks a picture layer ahead of time. Slow, and not allowed on the main thread. */
    fun prepare(l: Layer) {
        if (!l.needsWork || synchronized(cuts) { cuts.containsKey(key(l)) }) return
        val original = MediaProbe.loadBitmap(context, Uri.parse(l.uri), side)
        val cut = if (l.cutout.mode == KeyMode.NONE) original else PictureCutout.apply(original, l.cutout)
        val done = if (l.mask.shape == MaskShape.NONE) cut else masked(cut, l.mask)
        synchronized(cuts) { cuts[key(l)] = done }
    }

    private fun masked(b: Bitmap, m: Mask): Bitmap {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        (if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)).getPixels(px, 0, w, 0, 0, w, h)
        val shape = w.toFloat() / h
        java.util.stream.IntStream.range(0, h).parallel().forEach { y ->
            for (x in 0 until w) { val i = y * w + x; px[i] = (px[i] and 0xFFFFFF) or (((px[i] ushr 24) * m.at((x + 0.5f) / w, (y + 0.5f) / h, shape)).toInt() shl 24) }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private val Layer.needsWork get() = kind == LayerKind.IMAGE && (cutout.mode != KeyMode.NONE || mask.shape != MaskShape.NONE)
    private val cuts = object : LinkedHashMap<Any, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Any, Bitmap>) = size > 8
    }
    private fun key(l: Layer): Any = Triple(l.uri, l.cutout, l.mask)
    private fun picture(l: Layer): Bitmap? = if (!l.needsWork) image(l.uri) else synchronized(cuts) { cuts[key(l)] } ?: image(l.uri)

    /** [words] is how many words show, or -1 for all; [letters] the share of letters. */
    private data class Motion(
        val alpha: Float = 1f, val dy: Float = 0f, val dx: Float = 0f, val scale: Float = 1f, val turn: Float = 0f, val letters: Float = 1f, val words: Int = -1, val squeeze: Float = 1f,
    ) {
        operator fun plus(o: Motion) = Motion(
            alpha * o.alpha, dy + o.dy, dx + o.dx, scale * o.scale, turn + o.turn, min(letters, o.letters), if (words < 0) o.words else if (o.words < 0) words else min(words, o.words), squeeze * o.squeeze,
        )
    }

    /** One way of coming in, [t] of the way through. Leaving is the same thing backwards. */
    private fun step(kind: LayerMotion, t: Float, coming: Boolean): Motion {
        if (t >= 1f) return Motion()
        val e = 1 - (1 - t).pow(3)
        val c = 1.9f
        val back = 1 + (c + 1) * (t - 1).pow(3) + c * (t - 1).pow(2)
        return when (kind) {
            LayerMotion.NONE, LayerMotion.WIGGLE, LayerMotion.TYPE, LayerMotion.WORDS -> Motion()
            LayerMotion.FADE -> Motion(t)
            LayerMotion.RISE -> Motion(t, dy = (1 - e) * if (coming) 0.12f else -0.12f)
            LayerMotion.DROP -> Motion(t, dy = (1 - e) * if (coming) -0.14f else 0.14f)
            LayerMotion.SLIDE -> Motion(dx = -(1 - e) * 1.1f)
            LayerMotion.SLIDE_RIGHT -> Motion(dx = (1 - e) * 1.1f)
            LayerMotion.POP -> Motion(min(1f, t * 3), scale = max(0.01f, back))
            LayerMotion.GROW -> Motion(min(1f, t * 2), scale = max(0.01f, 0.3f + 0.7f * e))
            LayerMotion.SHRINK -> Motion(t, scale = 1 + (1 - e) * 1.4f)
            LayerMotion.TURN -> Motion(min(1f, t * 2), scale = max(0.01f, 0.4f + 0.6f * e), turn = -(1 - e) * 120)
            LayerMotion.BOUNCE -> {
                // Falls and bounces twice, each time lower.
                val y = when { t < 0.45f -> 1 - (t / 0.45f).pow(2); t < 0.78f -> 0.22f * (1 - ((t - 0.615f) / 0.165f).pow(2)); else -> 0.05f * (1 - ((t - 0.89f) / 0.11f).pow(2)) }
                Motion(min(1f, t * 5), dy = -0.35f * max(0f, y))
            }
            LayerMotion.FLIP -> Motion(min(1f, t * 3), squeeze = max(0.02f, sin(e * Math.PI.toFloat() / 2)))
        }
    }

    private fun motion(l: Layer, ms: Long): Motion {
        val length = max(1, l.endMs - l.startMs)
        val span = min(l.motionMs, max(1, length / 3)).toFloat()
        val enter = ((ms - l.startMs) / span).coerceIn(0f, 1f)
        val leave = ((l.endMs - ms) / span).coerceIn(0f, 1f)
        var m = step(l.motion, enter, coming = true)
        if (l.motionOut != LayerMotion.NONE) m += step(l.motionOut, leave, coming = false)
        // Without an exit of its own, a layer that came in softly also leaves softly.
        else if (l.motion in setOf(LayerMotion.FADE, LayerMotion.RISE, LayerMotion.SLIDE, LayerMotion.POP)) m += Motion(leave)
        val slow = min(1600f, max(1f, length * 0.6f))
        if (l.motion == LayerMotion.TYPE) m += Motion(letters = ((ms - l.startMs) / slow).coerceIn(0f, 1f))
        if (l.motion == LayerMotion.WORDS) {
            val count = l.text.split(' ', '\n').size
            m += Motion(words = if (l.words.size == count) l.words.count { it.startMs <= ms } else (((ms - l.startMs) / slow) * count).toInt() + 1)
        }
        val t = (ms - l.startMs) / 1000.0
        if (l.motion == LayerMotion.WIGGLE) m += Motion(turn = sin(ms / 95.0).toFloat() * 4f)
        return m + when (l.loop) {
            LoopMotion.NONE -> Motion()
            LoopMotion.WIGGLE -> Motion(turn = sin(t * 10.5).toFloat() * 4f)
            LoopMotion.PULSE -> Motion(scale = 1 + 0.07f * sin(t * 6.3).toFloat())
            LoopMotion.FLOAT -> Motion(dy = 0.014f * sin(t * 2.4).toFloat(), turn = sin(t * 1.7).toFloat())
            LoopMotion.SWING -> Motion(turn = 11f * sin(t * 3.4).toFloat())
            LoopMotion.BLINK -> Motion(if (t % 0.9 < 0.6) 1f else 0.15f)
            LoopMotion.SPIN -> Motion(turn = (t * 90 % 360).toFloat())
            LoopMotion.SHAKE -> Motion(dx = 0.006f * sin(t * 47).toFloat(), dy = 0.006f * sin(t * 61 + 1).toFloat())
        }
    }

    /** Changes only when the picture would, so unchanged frames are not redrawn. */
    fun stateKey(layers: List<Layer>, ms: Long): Any = layers.filter { it.painted && it.visibleAt(ms) }
        .map { l -> Triple(l.id, motion(l, ms), l.at(ms).pose(0) to l.words.indexOfLast { it.startMs <= ms }) }

    fun draw(canvas: Canvas, w: Float, h: Float, layers: List<Layer>, ms: Long, animate: Boolean = true) {
        for (raw in layers) {
            if (!raw.painted || !raw.visibleAt(ms)) continue
            val l = raw.at(ms)
            val m = if (animate) motion(l, ms) else Motion()
            canvas.save()
            canvas.translate((l.x + m.dx) * w, l.y * h + m.dy * w)
            canvas.rotate(l.rotation + m.turn)
            canvas.scale(m.scale * m.squeeze, m.scale)
            val alpha = (l.opacity * m.alpha).coerceIn(0f, 1f)
            val art = if (l.kind == LayerKind.STICKER) Art.find(context, l.text) else null
            if (art != null) art.draw(canvas, l.size * w * ART, if (l.color == 0xFFFFFFFF) 0 else l.color.toInt(), alpha)
            else if (l.kind == LayerKind.IMAGE) drawImage(canvas, l, w, alpha) else drawText(canvas, l, w, alpha, m, ms)
            canvas.restore()
        }
    }

    private fun drawImage(canvas: Canvas, l: Layer, w: Float, alpha: Float) {
        val b = picture(l) ?: return
        val half = l.size * w / 2
        val halfH = half * b.height / b.width
        fill.reset()
        fill.isAntiAlias = true
        fill.isFilterBitmap = true
        fill.alpha = (alpha * 255).toInt()
        if (blends) fill.blendMode = when (l.blend) {
            Blend.NORMAL -> null
            Blend.LIGHTEN -> android.graphics.BlendMode.SCREEN
            Blend.DARKEN -> android.graphics.BlendMode.MULTIPLY
            Blend.ADD -> android.graphics.BlendMode.PLUS
            Blend.OVERLAY -> android.graphics.BlendMode.OVERLAY
            Blend.SOFT -> android.graphics.BlendMode.SOFT_LIGHT
            Blend.LIGHTER -> android.graphics.BlendMode.LIGHTEN
            Blend.DARKER -> android.graphics.BlendMode.DARKEN
            Blend.DIFFERENCE -> android.graphics.BlendMode.DIFFERENCE
        }
        canvas.drawBitmap(b, null, RectF(-half, -halfH, half, halfH), fill)
    }

    private fun drawText(canvas: Canvas, l: Layer, w: Float, alpha: Float, m: Motion, ms: Long) {
        val size = l.size * w
        val isText = l.kind == LayerKind.TEXT
        ready(l, size)
        fill.color = l.color.toInt()
        fill.alpha = (alpha * Color.alpha(l.color.toInt())).toInt()
        val lines = wrap(l)
        val lineH = size * l.lineGap
        val metrics = fill.fontMetrics
        val top = -lineH * lines.size / 2
        val widths = lines.map { fill.measureText(it) }
        val widest = widths.max()
        if (l.background != 0L && isText) {
            plate.color = l.background.toInt()
            plate.alpha = (alpha * Color.alpha(l.background.toInt())).toInt()
            canvas.drawRoundRect(
                RectF(-widest / 2 - size * 0.32f, top - size * 0.12f, widest / 2 + size * 0.32f, -top + size * 0.12f),
                size * 0.18f, size * 0.18f, plate,
            )
        }
        if (l.color2 != 0L && isText) fill.shader = LinearGradient(0f, top, 0f, -top, l.color.toInt() or 0xFF000000.toInt(), l.color2.toInt() or 0xFF000000.toInt(), Shader.TileMode.CLAMP)
        var budget = (m.letters * lines.sumOf { it.codePointCount(0, it.length) } + 0.5f).toInt()
        var words = m.words
        lines.forEachIndexed { i, full ->
            val count = full.codePointCount(0, full.length)
            var text = if (budget >= count) full else full.substring(0, full.offsetByCodePoints(0, max(0, budget)))
            budget -= count
            if (words >= 0) {
                val parts = full.split(' ')
                text = parts.take(words).joinToString(" ")
                words = max(0, words - parts.size)
            }
            if (text.isEmpty()) return@forEachIndexed
            val y = top + lineH * i + (lineH - metrics.ascent - metrics.descent) / 2
            val left = when (l.align) { TextAlign.CENTRE -> -widths[i] / 2; TextAlign.LEFT -> -widest / 2; TextAlign.RIGHT -> widest / 2 - widths[i] }
            fill.textAlign = Paint.Align.LEFT
            if (l.glow != 0L && isText) {
                // Twice: a wide halo, then a tight bright one.
                for (r in floatArrayOf(0.5f, 0.2f)) {
                    fill.setShadowLayer(size * r, 0f, 0f, Color.argb((alpha * 255).toInt(), Color.red(l.glow.toInt()), Color.green(l.glow.toInt()), Color.blue(l.glow.toInt())))
                    canvas.drawText(text, left, y, fill)
                }
                fill.clearShadowLayer()
            }
            if (l.outline != 0L && isText) {
                stroke.set(fill)
                stroke.shader = null
                stroke.style = Paint.Style.STROKE
                stroke.strokeJoin = Paint.Join.ROUND
                stroke.strokeWidth = size * l.stroke
                stroke.color = l.outline.toInt()
                stroke.alpha = (alpha * 255).toInt()
                canvas.drawText(text, left, y, stroke)
            }
            if (l.shadow && l.background == 0L && isText) fill.setShadowLayer(size * 0.09f, 0f, size * 0.045f, Color.argb((alpha * 150).toInt(), 0, 0, 0))
            canvas.drawText(text, left, y, fill)
            fill.clearShadowLayer()
            if (l.highlight != 0L) drawSpoken(canvas, l, lines, i, left, y, ms, alpha, text.length)
        }
        fill.shader = null
    }

    private fun ready(l: Layer, size: Float) {
        fill.reset()
        fill.isAntiAlias = true
        fill.textSize = size
        fill.typeface = typeface(context, l)
        fill.letterSpacing = if (l.kind == LayerKind.TEXT) l.spacing else 0f
    }

    /** Draws the word being spoken again, in the highlight colour. */
    private fun drawSpoken(canvas: Canvas, l: Layer, lines: List<String>, line: Int, left: Float, y: Float, ms: Long, alpha: Float, shown: Int) {
        val now = l.words.indexOfLast { it.startMs <= ms }
        if (now < 0) return
        val here = lines[line].split(' ')
        val i = now - lines.take(line).sumOf { it.split(' ').size }
        if (i !in here.indices) return
        val before = here.take(i).joinToString("") { "$it " }
        if (before.length + here[i].length > shown) return
        val shader = fill.shader
        fill.shader = null
        fill.color = l.highlight.toInt()
        fill.alpha = (alpha * 255).toInt()
        canvas.drawText(here[i], left + fill.measureText(before), y, fill)
        fill.color = l.color.toInt()
        fill.alpha = (alpha * Color.alpha(l.color.toInt())).toInt()
        fill.shader = shader
    }

    /** Captions wrap by themselves to stay inside the picture; other text breaks where the user put a line break. */
    private fun wrap(l: Layer): List<String> {
        if (!l.caption) return l.text.split("\n")
        val size = fill.textSize
        fill.textSize = 100f
        val room = 0.9f / l.size * 100f
        val out = mutableListOf<String>()
        for (word in l.text.split(' ')) {
            val last = out.lastOrNull()
            if (last != null && fill.measureText("$last $word") <= room) out[out.lastIndex] = "$last $word" else out += word
        }
        fill.textSize = size
        return out.ifEmpty { listOf("") }
    }

    /** Half-width and half-height as fractions of the canvas width, for hit testing. */
    fun halfExtent(l: Layer): Pair<Float, Float> = when (l.kind) {
        LayerKind.IMAGE -> image(l.uri).let { b -> l.size / 2 to l.size / 2 * (if (b == null) 1f else b.height.toFloat() / b.width) }
        LayerKind.COVER -> l.coverW / 2 to l.coverH / 2
        LayerKind.FX -> 0f to 0f
        LayerKind.VIDEO -> l.size / 2 to l.size / 2 / l.shape
        else -> if (l.kind == LayerKind.STICKER && l.text.startsWith(Art.MARK)) l.size * ART / 2 to l.size * ART / 2 else {
            ready(l, 100f)
            val lines = wrap(l)
            (lines.maxOf { fill.measureText(it) } / 100f * l.size / 2 + l.size * 0.3f) to (l.size * l.lineGap * lines.size / 2 + l.size * 0.12f)
        }
    }

    companion object {
        private val LOADER = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "pictures").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }

        /** Drawn stickers come out as wide as emoji of the same size. */
        const val ART = 1.25f

        fun typeface(context: Context, l: Layer): Typeface = if (l.font.isNotEmpty()) Fonts.typeface(context, l.font) else when (l.face) {
            TypeFace.SANS -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            TypeFace.BOLD -> Typeface.create("sans-serif-black", Typeface.NORMAL)
            TypeFace.CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            TypeFace.SERIF -> Typeface.create("serif", Typeface.BOLD)
            TypeFace.MONO -> Typeface.create("monospace", Typeface.BOLD)
            TypeFace.SCRIPT -> Typeface.create("cursive", Typeface.BOLD)
        }
    }
}

/** Puts the painted layers into an export. */
class LayerOverlay(context: Context, private val project: Project, width: Int, height: Int) : BitmapOverlay() {
    private val painter = LayerPainter(context).also { p -> project.layers.forEach(p::prepare) }
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private var key: Any? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val ms = presentationTimeUs / 1000
        val next = painter.stateKey(project.layers, ms)
        if (next != key) {
            key = next
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            painter.draw(canvas, bitmap.width.toFloat(), bitmap.height.toFloat(), project.layers, ms)
        }
        return bitmap
    }
}
