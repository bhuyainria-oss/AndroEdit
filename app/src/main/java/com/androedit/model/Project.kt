package com.androedit.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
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

/** Where something sits at one moment. Positions in between are eased. */
@Serializable
data class Pose(
    val atMs: Long, val x: Float = 0.5f, val y: Float = 0.5f, val size: Float = 1f, val rotation: Float = 0f, val opacity: Float = 1f,
)

object Poses {
    fun at(keys: List<Pose>, ms: Long): Pose? {
        if (keys.isEmpty()) return null
        val i = keys.indexOfLast { it.atMs <= ms }
        if (i < 0) return keys.first()
        if (i == keys.lastIndex) return keys.last()
        val a = keys[i]
        val b = keys[i + 1]
        val t = (ms - a.atMs).toFloat() / max(1, b.atMs - a.atMs)
        val e = t * t * (3 - 2 * t)
        fun mix(p: Float, q: Float) = p + (q - p) * e
        // Size is mixed by ratio, so a zoom looks equally fast all the way through.
        return Pose(ms, mix(a.x, b.x), mix(a.y, b.y), a.size * (b.size / a.size).pow(e), mix(a.rotation, b.rotation), mix(a.opacity, b.opacity))
    }

    /** Replaces the key within [near] of the pose's time, or adds one. */
    fun put(keys: List<Pose>, pose: Pose, near: Long = NEAR_MS) = (keys.filter { abs(it.atMs - pose.atMs) > near } + pose).sortedBy { it.atMs }
    fun near(keys: List<Pose>, ms: Long, near: Long = NEAR_MS) = keys.filter { abs(it.atMs - ms) <= near }.minByOrNull { abs(it.atMs - ms) }
    const val NEAR_MS = 60L
}

enum class KeyMode(val label: String) { NONE("Off"), PERSON("Keep people"), SCREEN("Green screen") }
enum class KeyBack(val label: String) { BLUR("Blur"), COLOUR("Colour"), PICTURE("Picture") }

/** Background removal. The backdrop applies to main clips only; overlays simply become see-through. */
@Serializable
data class Cutout(
    val mode: KeyMode = KeyMode.NONE,
    val color: Long = 0xFF00B140,
    val reach: Float = 0.4f,
    val softness: Float = 0.25f,
    val back: KeyBack = KeyBack.BLUR,
    val backColor: Long = 0xFF17181C,
    val backUri: String = "",
)

/** One point on a speed curve: [at] runs from 0 to 1 through the clip. */
@Serializable
data class CurvePoint(val at: Float, val speed: Float)

enum class SpeedShape(val label: String, val speeds: List<Float>) {
    BUILD("Speed up", listOf(0.5f, 0.7f, 1f, 2f, 4f)),
    EASE("Slow down", listOf(4f, 2f, 1f, 0.7f, 0.5f)),
    MOMENT("Slow moment", listOf(3f, 1.5f, 0.35f, 1.5f, 3f)),
    BURST("Fast middle", listOf(0.6f, 1.5f, 5f, 1.5f, 0.6f)),
    PULSE("Pulse", listOf(3f, 0.6f, 3f, 0.6f, 3f)),
    LAND("Rush, then settle", listOf(6f, 4f, 1f, 1f, 1f));

    val points get() = speeds.mapIndexed { i, v -> CurvePoint(i / (speeds.size - 1f), v) }
}

/** Converts between time in the source and time on the timeline, for steady and changing speeds alike. */
class TimeMap(private val spanMs: Long, speed: Float, curve: List<CurvePoint>) {
    /** Speeds of equal slices of the source. The curve is followed in steps small enough not to notice. */
    val steps: FloatArray = if (curve.size < 2) floatArrayOf(speed) else FloatArray(STEPS) { speedAt(curve, (it + 0.5f) / STEPS) }
    private val sliceMs = spanMs.toDouble() / steps.size
    private val ends = DoubleArray(steps.size).also { var t = 0.0; for (i in steps.indices) { t += sliceMs / steps[i]; it[i] = t } }
    val totalMs: Long = max(1, ends.last().roundToLong())

    fun toSource(outMs: Long): Long {
        val i = ends.indexOfFirst { outMs < it }.let { if (it < 0) steps.lastIndex else it }
        val before = if (i == 0) 0.0 else ends[i - 1]
        return (i * sliceMs + (outMs - before) * steps[i]).roundToLong().coerceIn(0, spanMs)
    }

    fun toTimeline(sourceMs: Long): Long {
        val i = (sourceMs / sliceMs).toInt().coerceIn(0, steps.lastIndex)
        return ((if (i == 0) 0.0 else ends[i - 1]) + (sourceMs - i * sliceMs) / steps[i]).roundToLong().coerceIn(0, totalMs)
    }

    companion object {
        const val STEPS = 40
        fun speedAt(curve: List<CurvePoint>, at: Float): Float {
            val i = curve.indexOfLast { it.at <= at }
            if (i < 0) return curve.first().speed
            if (i == curve.lastIndex) return curve.last().speed
            val a = curve[i]
            val b = curve[i + 1]
            val t = (at - a.at) / max(1e-4f, b.at - a.at)
            return a.speed * (b.speed / a.speed).pow(t * t * (3 - 2 * t))
        }

        /** The part of a curve between two fractions, stretched to run from 0 to 1 again. */
        fun part(curve: List<CurvePoint>, from: Float, to: Float): List<CurvePoint> {
            if (curve.size < 2) return curve
            val inside = curve.filter { it.at > from + 0.01f && it.at < to - 0.01f }
            return (listOf(CurvePoint(from, speedAt(curve, from))) + inside + CurvePoint(to, speedAt(curve, to)))
                .map { it.copy(at = ((it.at - from) / (to - from)).coerceIn(0f, 1f)) }
        }
    }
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
    val fps: Float = 30f,
    /** Overrides [speed] when it has two points or more. */
    val curve: List<CurvePoint> = emptyList(),
    /** Zoom and pan. Times are positions in the source, so trimming and speed changes keep them on the same moment. */
    val poses: List<Pose> = emptyList(),
    /** Zoom and pan for the whole clip, used when there are no keyframes. */
    val place: Pose? = null,
    val cutout: Cutout = Cutout(),
    /** Noise removal, from 0 (off) to 1. */
    val denoise: Float = 0f,
) {
    val sourceSpanMs get() = endMs - startMs
    @Transient private var timeCache: TimeMap? = null
    val time: TimeMap get() = timeCache ?: TimeMap(sourceSpanMs, if (isImage) 1f else speed, if (isImage) emptyList() else curve).also { timeCache = it }
    val durationMs get() = if (isImage) sourceSpanMs else time.totalMs
    val steady get() = curve.size < 2

    /** Position in the source file at [intoMs] after the clip starts on the timeline. */
    fun sourceAt(intoMs: Long): Long = startMs + if (isImage) intoMs else time.toSource(intoMs)
    fun poseAt(intoMs: Long): Pose = Poses.at(poses, sourceAt(intoMs)) ?: place ?: Pose(0)
    fun placed(intoMs: Long, change: (Pose) -> Pose): Clip {
        val next = change(poseAt(intoMs)).copy(atMs = sourceAt(intoMs))
        return if (poses.isEmpty()) copy(place = next) else copy(poses = Poses.put(poses, next))
    }

    /** Size after crop and rotation. */
    val shownWidth: Int get() = if (rotation % 180 == 0) (width * crop.width).toInt() else (height * crop.height).toInt()
    val shownHeight: Int get() = if (rotation % 180 == 0) (height * crop.height).toInt() else (width * crop.width).toInt()
}

enum class LayerKind { TEXT, STICKER, IMAGE, COVER, VIDEO }
enum class Blend(val label: String) { NORMAL("Normal"), LIGHTEN("Screen"), DARKEN("Multiply") }
enum class LayerMotion(val label: String) { NONE("None"), FADE("Fade"), RISE("Rise"), POP("Pop"), SLIDE("Slide"), TYPE("Type"), WIGGLE("Wiggle") }
enum class TypeFace(val label: String) { SANS("Clean"), BOLD("Heavy"), CONDENSED("Narrow"), SERIF("Serif"), MONO("Mono"), SCRIPT("Script") }

/** Where a cover sits at one moment; positions in between are interpolated. */
@Serializable
data class CoverKey(val atMs: Long, val x: Float, val y: Float, val w: Float, val h: Float)

/** One spoken word of a caption, in timeline time. */
@Serializable
data class Word(val text: String, val startMs: Long, val endMs: Long)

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
    /** Keyframes, in timeline time. */
    val poses: List<Pose> = emptyList(),
    val cutout: Cutout = Cutout(),
    // Overlay videos only
    val sourceMs: Long = 0,
    val trimMs: Long = 0,
    val volume: Float = 1f,
    /** Width over height. */
    val shape: Float = 1f,
    val corner: Float = 0f,
    val blend: Blend = Blend.NORMAL,
    // Captions only
    val caption: Boolean = false,
    val words: List<Word> = emptyList(),
    val highlight: Long = 0,
) {
    fun visibleAt(ms: Long) = ms in startMs until endMs

    /** This layer as it looks at [ms], with keyframes applied. */
    fun at(ms: Long): Layer = Poses.at(poses, ms)?.let { copy(x = it.x, y = it.y, size = it.size, rotation = it.rotation, opacity = it.opacity) } ?: this
    fun pose(ms: Long) = Pose(ms, x, y, size, rotation, opacity)

    /** Changes the look at [ms]: the keyframe there if the layer is animated, otherwise the whole layer. */
    fun placed(ms: Long, change: (Layer) -> Layer): Layer {
        val next = change(at(ms))
        return if (poses.isEmpty()) next else next.copy(x = x, y = y, size = size, rotation = rotation, opacity = opacity, poses = Poses.put(poses, next.pose(ms)))
    }

    fun shifted(by: Long) = copy(
        startMs = startMs + by, endMs = endMs + by, keys = keys.map { it.copy(atMs = it.atMs + by) }, poses = poses.map { it.copy(atMs = it.atMs + by) },
        words = words.map { it.copy(startMs = it.startMs + by, endMs = it.endMs + by) },
    )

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
    val denoise: Float = 0f,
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

    /** The highest frame rate among the clips, rounded to a standard one. */
    val fps: Int get() {
        val top = clips.filter { !it.isImage }.maxOfOrNull { it.fps } ?: 30f
        return listOf(24, 25, 30, 50, 60, 90, 120).minBy { abs(it - top) }.coerceAtMost(60)
    }

    /** Every file the project needs. */
    val files: Set<String> get() = buildSet {
        clips.forEach { add(it.uri); if (it.cutout.mode != KeyMode.NONE && it.cutout.back == KeyBack.PICTURE) add(it.cutout.backUri) }
        layers.forEach { add(it.uri) }
        sounds.forEach { add(it.uri) }
        remove("")
    }

    fun withFiles(swap: (String) -> String) = copy(
        clips = clips.map { it.copy(uri = swap(it.uri), cutout = if (it.cutout.backUri.isEmpty()) it.cutout else it.cutout.copy(backUri = swap(it.cutout.backUri))) },
        layers = layers.map { if (it.uri.isEmpty()) it else it.copy(uri = swap(it.uri)) },
        sounds = sounds.map { it.copy(uri = swap(it.uri)) },
    )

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
        val cut = c.sourceAt(into).coerceIn(c.startMs + 1, c.endMs - 1)
        val f = (cut - c.startMs).toFloat() / c.sourceSpanMs
        val a = c.copy(endMs = cut, transition = Transition.NONE, curve = TimeMap.part(c.curve, 0f, f))
        val b = c.copy(id = newId(), startMs = cut, curve = TimeMap.part(c.curve, f, 1f))
        return copy(clips = clips.take(i) + a + b + clips.drop(i + 1))
    }

    /** Holds the picture at [ms] by inserting [still], a photo of that frame, for [lengthMs]. */
    fun freezeAt(ms: Long, still: String, lengthMs: Long = 2_000): Project {
        val i = clipIndexAt(ms)
        if (i < 0) return this
        val c = clips[i]
        val into = ms - clipStart(i)
        val pose = c.poseAt(into)
        val photo = c.copy(
            id = newId(), uri = still, isImage = true, sourceMs = MAX_PHOTO_MS, startMs = 0, endMs = lengthMs, speed = 1f, curve = emptyList(),
            hasAudio = false, denoise = 0f, transition = Transition.NONE, poses = if (c.poses.isEmpty()) emptyList() else listOf(pose.copy(atMs = 0)),
        )
        val split = splitAt(ms)
        // Close to an edge there is nothing to split, so the photo goes before or after the clip.
        val at = if (split.clips.size > clips.size || into > c.durationMs / 2) i + 1 else i
        return split.copy(clips = split.clips.take(at) + photo + split.clips.drop(at))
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

    /** Changes the current state without a new step, for corrections the user didn't make. */
    fun replace(next: Project) { current = next }

    fun undo() { if (canUndo) { future.addLast(current); current = past.removeLast() } }
    fun redo() { if (canRedo) { past.addLast(current); current = future.removeLast() } }
}
