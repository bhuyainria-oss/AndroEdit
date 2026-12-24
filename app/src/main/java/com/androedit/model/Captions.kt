package com.androedit.model

enum class CaptionStyle(val label: String) { CLEAN("Clean"), POP("Pop"), BLOCK("Block"), KARAOKE("Highlight"), SUBTITLE("Subtitle") }

/** Turns recognised words into short caption lines. */
object Captions {
    private const val MAX_CHARS = 26
    private const val MAX_MS = 2_600L
    private const val PAUSE_MS = 550L
    private val STOP = setOf('.', '!', '?', '…', '。', '！', '？')

    /** Drops markers such as [Music] and joins loose punctuation to the word before it. */
    fun clean(raw: List<Word>): List<Word> {
        val out = mutableListOf<Word>()
        for (w in raw) {
            val t = w.text.trim()
            if (t.isEmpty() || t.startsWith("[") || t.startsWith("(") || t.startsWith("*") || t.startsWith("♪")) continue
            val last = out.lastOrNull()
            if (t.none { it.isLetterOrDigit() }) {
                if (last != null) out[out.lastIndex] = last.copy(text = last.text + t)
            } else out += w.copy(text = t, startMs = maxOf(w.startMs, last?.startMs ?: 0), endMs = maxOf(w.endMs, w.startMs + 60))
        }
        return out
    }

    fun lines(words: List<Word>): List<List<Word>> {
        val lines = mutableListOf<MutableList<Word>>()
        for (w in words) {
            val line = lines.lastOrNull()
            val fits = line != null && line.sumOf { it.text.length + 1 } + w.text.length <= MAX_CHARS && w.endMs - line.first().startMs <= MAX_MS &&
                w.startMs - line.last().endMs < PAUSE_MS && line.last().text.last() !in STOP
            if (fits) line!! += w else lines += mutableListOf(w)
        }
        return lines
    }

    fun layers(raw: List<Word>, style: CaptionStyle, totalMs: Long): List<Layer> {
        val lines = lines(clean(raw))
        return lines.mapIndexedNotNull { i, line ->
            val start = line.first().startMs
            if (start >= totalMs) return@mapIndexedNotNull null
            // A line stays up briefly after its last word, but never overlaps the next one.
            val next = lines.getOrNull(i + 1)?.first()?.startMs ?: Long.MAX_VALUE
            val end = minOf(line.last().endMs + 300, next, totalMs)
            if (end - start < 80) return@mapIndexedNotNull null
            styled(Layer(kind = LayerKind.TEXT, startMs = start, endMs = end, text = line.joinToString(" ") { it.text }, words = line, caption = true, y = 0.78f), style)
        }
    }

    fun styled(l: Layer, style: CaptionStyle): Layer {
        val base = l.copy(color = 0xFFFFFFFF, background = 0, outline = 0, shadow = true, highlight = 0, motion = LayerMotion.NONE, face = TypeFace.BOLD, size = 0.062f)
        return when (style) {
            CaptionStyle.CLEAN -> base
            CaptionStyle.POP -> base.copy(motion = LayerMotion.POP, outline = 0xFF17181C, size = 0.072f)
            CaptionStyle.BLOCK -> base.copy(background = 0xFFFF6A3D, color = 0xFF231008, shadow = false)
            CaptionStyle.KARAOKE -> base.copy(highlight = 0xFFFFC940, outline = 0xFF17181C, size = 0.068f)
            CaptionStyle.SUBTITLE -> base.copy(face = TypeFace.SANS, background = 0xB3000000, shadow = false, size = 0.046f, y = 0.9f)
        }
    }

    /** Keeps word timings when the text still has the same number of words. */
    fun retext(l: Layer, text: String): Layer {
        val parts = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return l.copy(text = text, words = if (parts.size == l.words.size) l.words.mapIndexed { i, w -> w.copy(text = parts[i]) } else emptyList())
    }
}
