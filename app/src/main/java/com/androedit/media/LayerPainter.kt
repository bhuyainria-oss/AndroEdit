package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.media3.effect.BitmapOverlay
import com.androedit.model.KeyMode
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.LayerMotion
import com.androedit.model.Project
import com.androedit.model.TypeFace
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Layers drawn on a canvas; covers and overlay videos are drawn by the GPU instead. */
val Layer.painted get() = kind != LayerKind.COVER && kind != LayerKind.VIDEO

/** Draws text, stickers and pictures. The preview and the export both use it, so they always match. */
class LayerPainter(private val context: Context) {
    private val images = HashMap<String, Bitmap?>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)

    fun image(uri: String): Bitmap? = images.getOrPut(uri) {
        runCatching { MediaProbe.loadBitmap(context, Uri.parse(uri), 1280) }.getOrNull()
    }

    /** Removes the background of a picture layer ahead of time. Slow, and not allowed on the main thread. */
    fun prepare(l: Layer) {
        if (l.kind != LayerKind.IMAGE || l.cutout.mode == KeyMode.NONE || cuts.containsKey(cutKey(l))) return
        val original = MediaProbe.loadBitmap(context, Uri.parse(l.uri), 1280)
        cuts[cutKey(l)] = PictureCutout.apply(original, l.cutout)
    }

    private val cuts = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
    private fun cutKey(l: Layer) = l.cutout.run { "${l.uri} $mode $color $reach $softness" }
    private fun picture(l: Layer): Bitmap? = if (l.cutout.mode == KeyMode.NONE) image(l.uri) else cuts[cutKey(l)] ?: image(l.uri)

    private data class Motion(val alpha: Float, val dy: Float, val dx: Float, val scale: Float, val turn: Float, val letters: Float)

    private fun motion(l: Layer, ms: Long): Motion {
        val span = min(450L, max(1, (l.endMs - l.startMs) / 3)).toFloat()
        val enter = ((ms - l.startMs) / span).coerceIn(0f, 1f)
        val leave = ((l.endMs - ms) / span).coerceIn(0f, 1f)
        val e = 1 - (1 - enter).pow(3)
        return when (l.motion) {
            LayerMotion.NONE -> Motion(1f, 0f, 0f, 1f, 0f, 1f)
            LayerMotion.FADE -> Motion(min(enter, leave), 0f, 0f, 1f, 0f, 1f)
            LayerMotion.RISE -> Motion(min(enter, leave), (1 - e) * 0.12f, 0f, 1f, 0f, 1f)
            LayerMotion.SLIDE -> Motion(min(1f, leave), 0f, -(1 - e) * 1.1f, 1f, 0f, 1f)
            LayerMotion.POP -> {
                val c = 1.9f
                val back = 1 + (c + 1) * (enter - 1).pow(3) + c * (enter - 1).pow(2)
                Motion(min(1f, enter * 3) * leave, 0f, 0f, max(0.01f, back), 0f, 1f)
            }
            LayerMotion.TYPE -> Motion(1f, 0f, 0f, 1f, 0f, ((ms - l.startMs) / min(1600f, max(1f, (l.endMs - l.startMs) * 0.6f))).coerceIn(0f, 1f))
            LayerMotion.WIGGLE -> Motion(1f, 0f, 0f, 1f, sin(ms / 95.0).toFloat() * 4f, 1f)
        }
    }

    /** Changes only when the picture would, so unchanged frames are not redrawn. */
    fun stateKey(layers: List<Layer>, ms: Long): Any = layers.filter { it.painted && it.visibleAt(ms) }
        .map { l -> Triple(l.id, motion(l, ms), l.at(ms).pose(0) to l.words.indexOfLast { it.startMs <= ms }) }

    fun draw(canvas: Canvas, w: Float, h: Float, layers: List<Layer>, ms: Long, animate: Boolean = true) {
        for (raw in layers) {
            if (!raw.painted || !raw.visibleAt(ms)) continue
            val l = raw.at(ms)
            val m = if (animate) motion(l, ms) else Motion(1f, 0f, 0f, 1f, 0f, 1f)
            canvas.save()
            canvas.translate((l.x + m.dx) * w, l.y * h + m.dy * w)
            canvas.rotate(l.rotation + m.turn)
            canvas.scale(m.scale, m.scale)
            val alpha = (l.opacity * m.alpha).coerceIn(0f, 1f)
            if (l.kind == LayerKind.IMAGE) drawImage(canvas, l, w, alpha) else drawText(canvas, l, w, alpha, m.letters, ms)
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
        canvas.drawBitmap(b, null, RectF(-half, -halfH, half, halfH), fill)
    }

    private fun drawText(canvas: Canvas, l: Layer, w: Float, alpha: Float, letters: Float, ms: Long) {
        val size = l.size * w
        fill.reset()
        fill.isAntiAlias = true
        fill.textSize = size
        fill.typeface = typeface(l)
        fill.textAlign = Paint.Align.CENTER
        fill.color = l.color.toInt()
        fill.alpha = (alpha * Color.alpha(l.color.toInt())).toInt()
        val lines = wrap(l)
        val lineH = size * 1.18f
        val metrics = fill.fontMetrics
        val top = -lineH * lines.size / 2
        if (l.background != 0L && l.kind == LayerKind.TEXT) {
            val widest = lines.maxOf { fill.measureText(it) }
            plate.color = l.background.toInt()
            plate.alpha = (alpha * Color.alpha(l.background.toInt())).toInt()
            canvas.drawRoundRect(
                RectF(-widest / 2 - size * 0.32f, top - size * 0.12f, widest / 2 + size * 0.32f, -top + size * 0.12f),
                size * 0.18f, size * 0.18f, plate,
            )
        }
        if (l.shadow && l.background == 0L && l.kind == LayerKind.TEXT) {
            fill.setShadowLayer(size * 0.09f, 0f, size * 0.045f, Color.argb((alpha * 150).toInt(), 0, 0, 0))
        }
        var budget = (letters * lines.sumOf { it.codePointCount(0, it.length) } + 0.5f).toInt()
        lines.forEachIndexed { i, full ->
            val count = full.codePointCount(0, full.length)
            val text = if (budget >= count) full else full.substring(0, full.offsetByCodePoints(0, max(0, budget)))
            budget -= count
            if (text.isEmpty()) return@forEachIndexed
            val y = top + lineH * i + (lineH - metrics.ascent - metrics.descent) / 2
            // Typed text grows from the left edge of its final position.
            val x = if (text.length == full.length) 0f else (fill.measureText(text) - fill.measureText(full)) / 2
            if (l.outline != 0L && l.kind == LayerKind.TEXT) {
                stroke.textSize = size
                stroke.typeface = fill.typeface
                stroke.textAlign = Paint.Align.CENTER
                stroke.strokeWidth = size * 0.14f
                stroke.color = l.outline.toInt()
                stroke.alpha = (alpha * 255).toInt()
                canvas.drawText(text, x, y, stroke)
            }
            canvas.drawText(text, x, y, fill)
            if (l.highlight != 0L) drawSpoken(canvas, l, lines, i, y, ms, alpha)
        }
    }

    /** Draws the word being spoken again, in the highlight colour. */
    private fun drawSpoken(canvas: Canvas, l: Layer, lines: List<String>, line: Int, y: Float, ms: Long, alpha: Float) {
        val now = l.words.indexOfLast { it.startMs <= ms }
        if (now < 0) return
        val before = lines.take(line).sumOf { it.split(' ').size }
        val here = lines[line].split(' ')
        val i = now - before
        if (i !in here.indices) return
        val left = -fill.measureText(lines[line]) / 2 + fill.measureText(here.take(i).joinToString("") { "$it " })
        fill.color = l.highlight.toInt()
        fill.alpha = (alpha * 255).toInt()
        fill.textAlign = Paint.Align.LEFT
        fill.clearShadowLayer()
        canvas.drawText(here[i], left, y, fill)
        fill.textAlign = Paint.Align.CENTER
        fill.color = l.color.toInt()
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
        LayerKind.VIDEO -> l.size / 2 to l.size / 2 / l.shape
        else -> {
            fill.reset()
            fill.textSize = 100f
            fill.typeface = typeface(l)
            val lines = wrap(l)
            (lines.maxOf { fill.measureText(it) } / 100f * l.size / 2 + l.size * 0.3f) to (l.size * 1.18f * lines.size / 2 + l.size * 0.12f)
        }
    }

    companion object {
        fun typeface(l: Layer): Typeface = when (l.face) {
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
