package com.androedit.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.androedit.model.Box
import kotlin.math.max

data class CollageCell(val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f)

object CollageLayouts {
    private fun rows(vararg counts: Int) = counts.flatMapIndexed { r, n ->
        List(n) { c -> Box(c.toFloat() / n, r.toFloat() / counts.size, (c + 1f) / n, (r + 1f) / counts.size) }
    }
    private fun columns(vararg counts: Int) = rows(*counts).map { Box(it.top, it.left, it.bottom, it.right) }
    private fun hero(side: Float, n: Int, across: Boolean): List<Box> {
        val rest = List(n) { Box(side, it.toFloat() / n, 1f, (it + 1f) / n) }
        val all = listOf(Box(0f, 0f, side, 1f)) + rest
        return if (across) all.map { Box(it.top, it.left, it.bottom, it.right) } else all
    }

    /** A large picture in the middle or a corner, with small ones around it. */
    private fun ring(): List<Box> = listOf(Box(0.25f, 0.25f, 0.75f, 0.75f)) + listOf(Box(0f, 0f, 0.5f, 0.25f), Box(0.5f, 0f, 1f, 0.25f), Box(0.75f, 0.25f, 1f, 0.75f), Box(0.5f, 0.75f, 1f, 1f), Box(0f, 0.75f, 0.5f, 1f), Box(0f, 0.25f, 0.25f, 0.75f))
    private fun corner(k: Int): List<Box> {
        val s = 1f / k
        return listOf(Box(0f, 0f, 1 - s, 1 - s)) + List(k) { Box(1 - s, it * s, 1f, (it + 1) * s) } + List(k - 1) { Box(it * s, 1 - s, (it + 1) * s, 1f) }
    }
    /** Columns whose cuts don't line up, like a brick wall on its side. */
    private fun brick(vararg counts: Int, first: Float = 0.6f): List<Box> = counts.flatMapIndexed { c, n ->
        var y = 0f
        List(n) { i ->
            val big = if (n == 1) 1f else if ((i + c) % 2 == 0) first else 1 - first
            val total = if (n == 1) 1f else (0 until n).sumOf { j -> (if ((j + c) % 2 == 0) first else 1 - first).toDouble() }.toFloat()
            val h = big / total
            Box(c.toFloat() / counts.size, y, (c + 1f) / counts.size, if (i == n - 1) 1f else y + h).also { y += h }
        }
    }

    const val MOST = 12

    /** Layouts for 1 to 12 pictures. */
    fun forCount(n: Int): List<List<Box>> = when (n.coerceIn(1, MOST)) {
        1 -> listOf(rows(1))
        2 -> listOf(rows(2), rows(1, 1), hero(0.65f, 1, false), hero(0.65f, 1, true), hero(0.35f, 1, false), hero(0.35f, 1, true))
        3 -> listOf(hero(0.6f, 2, false), hero(0.6f, 2, true), rows(3), rows(1, 1, 1), rows(1, 2), rows(2, 1), columns(1, 2), columns(2, 1), hero(0.75f, 2, false))
        4 -> listOf(rows(2, 2), hero(0.66f, 3, false), hero(0.66f, 3, true), rows(1, 3), columns(1, 3), rows(4), rows(1, 1, 1, 1), brick(2, 2), rows(1, 2, 1), corner(2))
        5 -> listOf(rows(2, 3), rows(3, 2), columns(2, 3), hero(0.6f, 4, false), rows(1, 2, 2), rows(2, 1, 2), brick(2, 1, 2), hero(0.6f, 4, true), columns(1, 2, 2))
        6 -> listOf(rows(3, 3), rows(2, 2, 2), rows(1, 2, 3), columns(1, 2, 3), rows(2, 1, 3), corner(3), brick(2, 2, 2), rows(1, 4, 1))
        7 -> listOf(rows(2, 3, 2), rows(3, 1, 3), columns(2, 3, 2), rows(1, 3, 3), ring(), brick(2, 3, 2, first = 0.55f), rows(3, 4))
        8 -> listOf(rows(3, 2, 3), rows(2, 2, 2, 2), rows(4, 4), columns(3, 2, 3), corner(4), brick(2, 2, 2, 2), rows(1, 3, 4))
        9 -> listOf(rows(3, 3, 3), rows(2, 3, 4), rows(4, 1, 4), columns(3, 3, 3), brick(3, 3, 3, first = 0.55f), rows(2, 2, 3, 2))
        10 -> listOf(rows(3, 4, 3), rows(2, 3, 3, 2), rows(5, 5), columns(3, 4, 3), corner(5), rows(1, 2, 3, 4))
        11 -> listOf(rows(4, 3, 4), rows(3, 3, 3, 2), columns(4, 3, 4), rows(2, 3, 3, 3), rows(1, 5, 5))
        else -> listOf(rows(3, 3, 3, 3), rows(4, 4, 4), columns(4, 4, 4), corner(6), brick(3, 3, 3, 3, first = 0.55f), rows(2, 4, 4, 2))
    }
}

object CollageMaker {
    fun draw(canvas: Canvas, w: Float, h: Float, pictures: List<Bitmap?>, layout: List<Box>, cells: List<CollageCell>, gap: Float, corner: Float, background: Int) {
        canvas.drawColor(background)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val g = gap * w
        val r = corner * w
        layout.forEachIndexed { i, b ->
            val cell = RectF(
                g + b.left * (w - g), g + b.top * (h - g), b.right * (w - g), b.bottom * (h - g),
            )
            val clip = Path().apply { addRoundRect(cell, r, r, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)
            val p = pictures.getOrNull(i)
            if (p == null) canvas.drawColor(0x33808080) else {
                val c = cells.getOrElse(i) { CollageCell() }
                val k = max(cell.width() / p.width, cell.height() / p.height) * c.zoom
                val pw = p.width * k
                val ph = p.height * k
                val x = cell.centerX() - pw / 2 + c.panX * (pw - cell.width()) / 2
                val y = cell.centerY() - ph / 2 + c.panY * (ph - cell.height()) / 2
                canvas.drawBitmap(p, null, RectF(x, y, x + pw, y + ph), paint)
            }
            canvas.restore()
        }
    }

    fun render(pictures: List<Bitmap?>, layout: List<Box>, cells: List<CollageCell>, aspect: Float, gap: Float, corner: Float, background: Int, longSide: Int = 2400): Bitmap {
        val w = if (aspect >= 1) longSide else (longSide * aspect).toInt()
        val h = if (aspect >= 1) (longSide / aspect).toInt() else longSide
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            draw(Canvas(it), w.toFloat(), h.toFloat(), pictures, layout, cells, gap, corner, background)
        }
    }
}
