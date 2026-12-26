package com.androedit.media

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.PathParser
import org.json.JSONArray

/** AndroEdit's own stickers. They are drawn as shapes, so they stay crisp at any size, and most can take any colour. */
object Art {
    /** Stands before the id in a sticker's text, where an emoji would be. */
    /** A sticker's colour as it is stored: plain white stands for its own colours, so a white one is a hair off white. */
    fun tint(picked: Long) = when (picked) { 0L -> 0xFFFFFFFF; 0xFFFFFFFF -> 0xFFFEFEFE; else -> picked }
    fun shown(stored: Long) = when (stored) { 0xFFFFFFFF -> 0L; 0xFFFEFEFE -> 0xFFFFFFFF; else -> stored }

    const val MARK = "art:"

    private class Part(val path: Path, val fill: Int?, val line: Int?, val width: Float, val dashed: Boolean, val ownFill: Boolean, val ownLine: Boolean)

    class Sticker internal constructor(val id: String, val name: String, val group: String, private val own: Int, private val cut: Boolean, private val data: org.json.JSONArray) {
        val text get() = MARK + id

        // Read only when it's first drawn, because there are many.
        private val parts by lazy {
            List(data.length()) { i ->
                val p = data.getJSONObject(i)
                fun colour(k: String) = p.optString(k).takeIf { it.isNotEmpty() }?.let { if (it == "A") own else Color.parseColor(it) }
                Part(
                    PathParser.createPathFromPathData(p.getString("d")).apply { if (p.has("eo")) fillType = Path.FillType.EVEN_ODD },
                    colour("f"), colour("s"), p.optDouble("w", 0.0).toFloat(), p.has("dash"), p.optString("f") == "A", p.optString("s") == "A",
                )
            }
        }

        /** Draws it [size] wide around the middle. [tint] replaces its main colour, unless it's 0. */
        internal fun draw(canvas: Canvas, size: Float, tint: Int, alpha: Float) {
            canvas.save()
            canvas.scale(size / 100, size / 100)
            canvas.translate(-50f, -50f)
            // Parts overlap, so a see-through sticker has to fade as one piece.
            val fading = alpha < 0.995f
            if (fading) canvas.saveLayerAlpha(-10f, -10f, 110f, 110f, (alpha * 255).toInt())
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            if (cut) for (q in parts) { p.style = Paint.Style.STROKE; p.color = Color.WHITE; p.strokeWidth = 7 + q.width; canvas.drawPath(q.path, p) }
            for (q in parts) {
                q.fill?.let { p.style = Paint.Style.FILL; p.pathEffect = null; p.color = if (q.ownFill && tint != 0) tint else it; canvas.drawPath(q.path, p) }
                q.line?.let {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = q.width
                    p.pathEffect = if (q.dashed) DashPathEffect(floatArrayOf(q.width * 1.6f, q.width * 1.9f), 0f) else null
                    p.color = if (q.ownLine && tint != 0) tint else it
                    canvas.drawPath(q.path, p)
                }
            }
            if (fading) canvas.restore()
            canvas.restore()
        }
    }

    @Volatile private var known: Map<String, Sticker>? = null

    fun all(context: Context): Collection<Sticker> = load(context).values
    fun find(context: Context, text: String): Sticker? = if (text.startsWith(MARK)) load(context)[text.removePrefix(MARK)] else null

    private fun load(context: Context): Map<String, Sticker> = known ?: synchronized(this) {
        known ?: JSONArray(context.assets.open("stickers.json").use { it.readBytes().decodeToString() }).let { a ->
            LinkedHashMap<String, Sticker>().also { m ->
                for (i in 0 until a.length()) a.getJSONObject(i).run { m[getString("id")] = Sticker(getString("id"), getString("name"), getString("group"), Color.parseColor(getString("own")), getBoolean("cut"), getJSONArray("parts")) }
            }.also { known = it }
        }
    }
}
