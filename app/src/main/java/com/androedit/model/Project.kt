package com.androedit.model

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

fun newId(): String = UUID.randomUUID().toString()

/** A rectangle in fractions of the frame, with the origin at the top left. */
@Serializable
data class Box(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width get() = right - left
    val height get() = bottom - top
    val isFull get() = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f
}

/** Each value runs from -1 to 1, where 0 leaves the picture unchanged. */
@Serializable
data class Adjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
)

enum class Transition(val label: String) {
    NONE("None"), FADE("Fade"), FLASH("Flash"), ZOOM("Zoom"), SLIDE("Slide"), BLUR("Blur"), SPIN("Spin")
}

enum class VideoFx(val label: String) {
    NONE("None"), VIGNETTE("Vignette"), GRAIN("Film grain"), GLITCH("Glitch"), VHS("Tape"), SPLIT("RGB split"),
    SHAKE("Shake"), PULSE("Pulse"), MIRROR("Mirror"), KALEIDO("Kaleido"), PIXEL("Pixelate"), SOFT("Soft glow"),
    SHARPEN("Sharpen"), SKETCH("Sketch"), INVERT("Invert"), LETTERBOX("Cinema bars")
}

@Serializable
data class Clip(
    val id: String = newId(),
    val uri: String,
    val isImage: Boolean = false,
    /** Length of the source file. For photos, the longest they can be shown. */
    val sourceMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean = false,
    val startMs: Long = 0,
    val endMs: Long = sourceMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    /** Clockwise quarter turns: 0, 90, 180 or 270. */
    val rotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val crop: Box = Box(),
    val adjust: Adjust = Adjust(),
    val look: String = Looks.ORIGINAL,
    val lookStrength: Float = 1f,
    val fx: VideoFx = VideoFx.NONE,
    val fxStrength: Float = 0.6f,
    /** Transition into the next clip. */
    val transition: Transition = Transition.NONE,
    val transitionMs: Long = 600,
) {
    val sourceSpanMs get() = endMs - startMs
    val durationMs get() = if (isImage) sourceSpanMs else max(1, (sourceSpanMs / speed.toDouble()).roundToLong())

    /** Size after crop and rotation. */
    val shownWidth: Int get() = if (rotation % 180 == 0) (width * crop.width).toInt() else (height * crop.height).toInt()
    val shownHeight: Int get() = if (rotation % 180 == 0) (height * crop.height).toInt() else (width * crop.width).toInt()
}

enum class LayerKind { TEXT, STICKER, IMAGE, COVER }
enum class LayerMotion(val label: String) { NONE("None"), FADE("Fade"), RISE("Rise"), POP("Pop"), SLIDE("Slide"), TYPE("Type"), WIGGLE("Wiggle") }
enum class TypeFace(val label: String) { SANS("Clean"), BOLD("Heavy"), CONDENSED("Narrow"), SERIF("Serif"), MONO("Mono"), SCRIPT("Script") }

/** Where a cover sits at one moment; positions in between are interpolated. */
@Serializable
data class CoverKey(val atMs: Long, val x: Float, val y: Float, val w: Float, val h: Float)

/** Anything drawn above the video. Positions are fractions of the canvas, measured to the centre. */
@Serializable
data class Layer(
    val id: String = newId(),
    val kind: LayerKind,
    val startMs: Long,
    val endMs: Long,
    val text: String = "",
    val uri: String = "",
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    /** Text height, or image width, as a fraction of the canvas width. */
    val size: Float = 0.09f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val color: Long = 0xFFFFFFFF,
    /** 0 means no background. */
    val background: Long = 0,
    val outline: Long = 0,
    val shadow: Boolean = true,
    val face: TypeFace = TypeFace.BOLD,
    val motion: LayerMotion = LayerMotion.NONE,
    // Covers only
    val coverW: Float = 0.3f,
    val coverH: Float = 0.2f,
    val pixelate: Boolean = false,
    val round: Boolean = false,
    val keys: List<CoverKey> = emptyList(),
) {
    fun visibleAt(ms: Long) = ms in startMs until endMs

    fun coverAt(ms: Long): CoverKey {
        if (keys.isEmpty()) return CoverKey(ms, x, y, coverW, coverH)
        val i = keys.indexOfLast { it.atMs <= ms }
        if (i < 0) return keys.first()
        if (i == keys.lastIndex) return keys.last()
        val a = keys[i]
        val b = keys[i + 1]
        val t = (ms - a.atMs).toFloat() / max(1, b.atMs - a.atMs)
        fun mix(p: Float, q: Float) = p + (q - p) * t
        return CoverKey(ms, mix(a.x, b.x), mix(a.y, b.y), mix(a.w, b.w), mix(a.h, b.h))
    }
}

@Serializable
data class Sound(
    val id: String = newId(),
    val uri: String,
    val name: String,
    val sourceMs: Long,
    val startMs: Long = 0,
    val endMs: Long = sourceMs,
    /** Position on the timeline. */
    val atMs: Long = 0,
    val volume: Float = 1f,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    val loop: Boolean = false,
    val isVoice: Boolean = false,
) {
    val durationMs get() = endMs - startMs
}

enum class Ratio(val label: String, val w: Int, val h: Int) {
    ORIGINAL("Original", 0, 0), TALL("9:16", 9, 16), WIDE("16:9", 16, 9), SQUARE("1:1", 1, 1),
    PORTRAIT("4:5", 4, 5), CLASSIC("4:3", 4, 3), CINEMA("21:9", 21, 9)
}

enum class Backdrop(val label: String) { BLUR("Blur"), BLACK("Black"), WHITE("White"), FILL("Fill") }

@Serializable
data class Project(
    val id: String = newId(),
    val name: String = "Untitled",
    val updatedAt: Long = 0,
    val clips: List<Clip> = emptyList(),
    val layers: List<Layer> = emptyList(),
    val sounds: List<Sound> = emptyList(),
    val ratio: Ratio = Ratio.ORIGINAL,
    val backdrop: Backdrop = Backdrop.BLUR,
) {
    val durationMs get() = clips.sumOf { it.durationMs }

    val aspect: Float
        get() = when {
            ratio != Ratio.ORIGINAL -> ratio.w.toFloat() / ratio.h
            clips.isEmpty() -> 9f / 16f
            else -> (clips[0].shownWidth.toFloat() / max(1, clips[0].shownHeight)).coerceIn(0.3f, 3.4f)
        }

    /** Output size whose shorter side is [shortSide], rounded to what encoders accept. */
    fun canvasSize(shortSide: Int): Pair<Int, Int> {
        val a = aspect
        val w = if (a >= 1f) shortSide * a else shortSide.toFloat()
        val h = if (a >= 1f) shortSide.toFloat() else shortSide / a
        val fit = min(1f, 3840f / max(w, h))
        fun even(v: Float) = max(16, ((v * fit) / 2).toInt() * 2)
        return even(w) to even(h)
    }

    fun clipStart(index: Int): Long = clips.take(index).sumOf { it.durationMs }

    /** Index of the clip showing at [ms], or -1 for an empty project. */
    fun clipIndexAt(ms: Long): Int {
        var t = 0L
        clips.forEachIndexed { i, c ->
            t += c.durationMs
            if (ms < t) return i
        }
        return clips.lastIndex
    }

    fun updateClip(id: String, change: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) change(it) else it })
    fun updateLayer(id: String, change: (Layer) -> Layer) = copy(layers = layers.map { if (it.id == id) change(it) else it })
    fun updateSound(id: String, change: (Sound) -> Sound) = copy(sounds = sounds.map { if (it.id == id) change(it) else it })

    /** Cuts the clip under [ms] in two. Returns the project unchanged when the cut is too close to an edge. */
    fun splitAt(ms: Long): Project {
        val i = clipIndexAt(ms)
        if (i < 0) return this
        val c = clips[i]
        val into = ms - clipStart(i)
        if (into < MIN_CLIP_MS || c.durationMs - into < MIN_CLIP_MS) return this
        val cut = c.startMs + if (c.isImage) into else (into * c.speed.toDouble()).roundToLong()
        val a = c.copy(endMs = cut, transition = Transition.NONE)
        val b = c.copy(id = newId(), startMs = cut)
        return copy(clips = clips.take(i) + a + b + clips.drop(i + 1))
    }

    /** Removes the span from [fromMs] to [toMs], closing the gap. */
    fun cutOut(fromMs: Long, toMs: Long): Project {
        val a = splitAt(fromMs)
        val b = a.splitAt(toMs)
        var t = 0L
        val kept = b.clips.filter { c ->
            val mid = t + c.durationMs / 2
            t += c.durationMs
            mid < fromMs || mid > toMs
        }
        return if (kept.isEmpty()) this else b.copy(clips = kept)
    }

    fun moveClip(from: Int, to: Int): Project {
        if (from !in clips.indices || to !in clips.indices || from == to) return this
        val list = clips.toMutableList()
        list.add(to, list.removeAt(from))
        return copy(clips = list)
    }

    /** Keeps layers and sounds inside the timeline after clips change. */
    fun tidy(): Project {
        val total = durationMs
        if (total <= 0) return this
        return copy(
            layers = layers.mapNotNull {
                if (it.startMs >= total) null else it.copy(endMs = min(it.endMs, total))
            },
            sounds = sounds.filter { it.atMs < total },
        )
    }

    /** Half-length of the transition between clip [index] and the next, limited by both clips. */
    fun transitionHalfMs(index: Int): Long {
        val a = clips.getOrNull(index) ?: return 0
        val b = clips.getOrNull(index + 1) ?: return 0
        if (a.transition == Transition.NONE) return 0
        return min(a.transitionMs / 2, min(a.durationMs, b.durationMs) / 2)
    }

    companion object {
        const val MIN_CLIP_MS = 100L
        const val DEFAULT_PHOTO_MS = 3_000L
        const val MAX_PHOTO_MS = 60_000L
    }
}

/** Undo history over immutable projects. */
class History(initial: Project, private val limit: Int = 80) {
    private val past = ArrayDeque<Project>()
    private val future = ArrayDeque<Project>()
    var current: Project = initial
        private set
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    /** With [merge], the change joins the previous step, so one slider drag is one undo. */
    fun push(next: Project, merge: Boolean = false) {
        if (next == current) return
        if (!merge) {
            past.addLast(current)
            if (past.size > limit) past.removeFirst()
        }
        future.clear()
        current = next
    }

    fun undo() { if (canUndo) { future.addLast(current); current = past.removeLast() } }
    fun redo() { if (canRedo) { past.addLast(current); current = future.removeLast() } }
}
