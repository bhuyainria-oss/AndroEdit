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
    val exposure: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val vibrance: Float = 0f,
    /** From 0 to 1. */
    val sharpness: Float = 0f,
    val vignette: Float = 0f,
    /** The very brightest and darkest tones, from -1 to 1. */
    val whites: Float = 0f,
    val blacks: Float = 0f,
    /** Turns every colour around the colour circle. 1 is half a turn. */
    val hue: Float = 0f,
    /** A colour for the dark parts and one for the bright parts: its place on the colour circle in degrees, and how much of it. */
    val darkHue: Float = 230f,
    val darkTint: Float = 0f,
    val lightHue: Float = 40f,
    val lightTint: Float = 0f,
)

/** [blends] marks the ones that show both clips at once. */
enum class Transition(val label: String, val blends: Boolean = false) {
    NONE("None"), FADE("Fade to black"), FLASH("Flash"), ZOOM("Zoom"), SLIDE("Slide"), BLUR("Blur"), SPIN("Spin"),
    DISSOLVE("Dissolve", true), WIPE("Wipe", true), WIPE_UP("Wipe up", true), PUSH("Push", true), PUSH_UP("Push up", true),
    IRIS("Circle", true), CLOCK("Clock", true), BLINDS("Blinds", true), MOSAIC("Mosaic", true), MELT("Melt", true), WARP("Warp", true), SPLIT("Split open", true)
}

enum class VideoFx(val label: String, val group: String) {
    NONE("None", ""), VIGNETTE("Vignette", "Light"), GRAIN("Film grain", "Retro"), GLITCH("Glitch", "Digital"), VHS("Tape", "Retro"), SPLIT("RGB split", "Digital"),
    SHAKE("Shake", "Motion"), PULSE("Pulse", "Motion"), MIRROR("Mirror", "Shape"), KALEIDO("Kaleido", "Shape"), PIXEL("Pixelate", "Digital"), SOFT("Soft glow", "Light"),
    SHARPEN("Sharpen", "Light"), SKETCH("Sketch", "Art"), INVERT("Invert", "Art"), LETTERBOX("Cinema bars", "Shape"),
    RUSH("Zoom blur", "Motion"), WAVES("Waves", "Motion"), LEAK("Light leak", "Light"), CRT("Old TV", "Retro"), POSTER("Poster", "Art"), HALFTONE("Comic dots", "Art"),
    NEON("Neon edges", "Digital"), FISHEYE("Fisheye", "Shape"), STROBE("Strobe", "Motion"), SNOW("Snow", "Light"), TILT("Miniature", "Shape"), OLD_FILM("Old film", "Retro"),
    QUAD("Four mirrors", "Shape"), DREAM("Dream", "Light"), HEAT("Heat haze", "Motion"), THERMAL("Heat map", "Art"),
}

/** Where something sits at one moment. Positions in between are eased. */
@Serializable
data class Pose(
    val atMs: Long, val x: Float = 0.5f, val y: Float = 0.5f, val size: Float = 1f, val rotation: Float = 0f, val opacity: Float = 1f,
)

object Poses {
    /** With [even], movement between keys keeps a steady pace, as a path that follows something needs. */
    fun at(keys: List<Pose>, ms: Long, even: Boolean = false): Pose? {
        if (keys.isEmpty()) return null
        val i = keys.indexOfLast { it.atMs <= ms }
        if (i < 0) return keys.first()
        if (i == keys.lastIndex) return keys.last()
        val a = keys[i]
        val b = keys[i + 1]
        val t = (ms - a.atMs).toFloat() / max(1, b.atMs - a.atMs)
        val e = if (even) t else t * t * (3 - 2 * t)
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

enum class MaskShape(val label: String) {
    NONE("Off"), RECT("Box"), OVAL("Circle"), LINE("Split"), BAND("Band"), HEART("Heart"), STAR("Star"), DIAMOND("Diamond"), HEXAGON("Hexagon")
}

/** Shows only part of a picture. Everything is in fractions of that picture; [size] is measured against its shorter side. */
@Serializable
data class Mask(
    val shape: MaskShape = MaskShape.NONE, val x: Float = 0.5f, val y: Float = 0.5f, val size: Float = 0.6f, val stretch: Float = 1f,
    val rotation: Float = 0f, val feather: Float = 0.05f, val invert: Boolean = false,
) {
    /** How much shows at a point, from 0 to 1. [aspect] is width over height. The GPU version in MASK_GLSL must match. */
    fun at(u: Float, v: Float, aspect: Float): Float {
        if (shape == MaskShape.NONE) return 1f
        val short = min(1f, aspect)
        val px = (u - x) * aspect / short
        val py = (v - y) / short
        val a = Math.toRadians(rotation.toDouble())
        val c = kotlin.math.cos(a).toFloat()
        val s = kotlin.math.sin(a).toFloat()
        val half = size / 2
        val qx = (c * px + s * py) / half / stretch
        val qy = (-s * px + c * py) / half
        val d = when (shape) {
            MaskShape.RECT -> max(abs(qx), abs(qy))
            MaskShape.OVAL -> kotlin.math.hypot(qx, qy)
            MaskShape.LINE -> 1 + qy
            MaskShape.BAND -> abs(qy)
            MaskShape.DIAMOND -> abs(qx) + abs(qy)
            MaskShape.HEXAGON -> max(abs(qx), abs(qx) * 0.5f + abs(qy) * 0.8660254f)
            MaskShape.HEART -> {
                val hx = abs(qx) * 1.15f
                val hy = -qy * 1.15f + 0.15f
                val top = hy - 0.62f * kotlin.math.sqrt(hx)
                kotlin.math.sqrt(hx * hx + top * top)
            }
            else -> {
                // Five points
                val angle = kotlin.math.atan2(qx, -qy)
                val part = 6.2831855f / 5
                val t = abs(angle - part * kotlin.math.floor(angle / part + 0.5f))
                // The straight edge from a tip to the valley beside it.
                val edge = 0.46f * 0.58778525f / (0.46f * kotlin.math.sin(part / 2 - t) + kotlin.math.sin(t))
                kotlin.math.hypot(qx, qy) / edge
            }
        }
        val soft = max(0.004f, feather) * 1.5f
        val t = ((1 + soft - d) / (2 * soft)).coerceIn(0f, 1f)
        val show = t * t * (3 - 2 * t)
        return if (invert) 1 - show else show
    }
}

/** One point on a speed curve: [at] runs from 0 to 1 through the clip. */
@Serializable
data class CurvePoint(val at: Float, val speed: Float)

enum class SpeedShape(val label: String, val speeds: List<Float>) {
    BUILD("Speed up", listOf(0.5f, 0.7f, 1f, 2f, 4f)),
    EASE("Slow down", listOf(4f, 2f, 1f, 0.7f, 0.5f)),
    MOMENT("Slow moment", listOf(3f, 1.5f, 0.35f, 1.5f, 3f)),
    BURST("Fast middle", listOf(0.6f, 1.5f, 5f, 1.5f, 0.6f)),
    PULSE("Pulse", listOf(3f, 0.6f, 3f, 0.6f, 3f)),
    LAND("Rush, then settle", listOf(6f, 4f, 1f, 1f, 1f)),
    BULLET("Bullet time", listOf(5f, 5f, 0.2f, 5f, 5f)),
    HEARTBEAT("Heartbeat", listOf(1f, 3f, 0.5f, 3f, 0.5f, 3f, 1f)),
    LAUNCH("Launch", listOf(0.3f, 0.3f, 0.5f, 5f, 8f)),
    STAIRS("Steps", listOf(0.5f, 0.5f, 1f, 1f, 2f, 2f, 4f, 4f));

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
        if (outMs >= totalMs) return spanMs
        val i = ends.indexOfFirst { outMs < it }.let { if (it < 0) steps.lastIndex else it }
        val before = if (i == 0) 0.0 else ends[i - 1]
        return (i * sliceMs + (outMs - before) * steps[i]).roundToLong().coerceIn(0, spanMs)
    }

    fun toTimeline(sourceMs: Long): Long {
        val i = (sourceMs / sliceMs).toInt().coerceIn(0, steps.lastIndex)
        return ((if (i == 0) 0.0 else ends[i - 1]) + (sourceMs - i * sliceMs) / steps[i]).roundToLong().coerceIn(0, totalMs)
    }

    companion object {
        const val STEPS = 60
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
    val curves: Curves = Curves(),
    /** Eight colour ranges, or none when nothing was changed. */
    val bands: List<Band> = emptyList(),
    /** A colour table (.cube) the user brought in. */
    val lut: String = "",
    val mask: Mask = Mask(),
    val voice: VoiceFx = VoiceFx.NONE,
    val vocals: Vocals = Vocals.ALL,
    /** The clip as it was before it was steadied or smoothed, so that can be taken back. */
    val before: Clip? = null,
    val steadied: Boolean = false,
    val smooth: Boolean = false,
) {
    /** Whether its colours were changed in any way. */
    val graded get() = look != Looks.ORIGINAL || adjust != Adjust() || !curves.isFlat || lut.isNotEmpty() || bands.any { it != Band() }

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

    /** Swaps in [file], a steadied rendering of exactly the part in use. Every edit stays on the same moment. */
    fun steadiedAs(file: String, lengthMs: Long, sound: Boolean): Clip = copy(
        uri = file, sourceMs = lengthMs, startMs = 0, endMs = min(sourceSpanMs, lengthMs), hasAudio = sound,
        poses = poses.map { it.copy(atMs = it.atMs - startMs) }, before = this, steadied = true,
    )

    /** Swaps in [file], which already plays at the clip's slowed-down speed. */
    fun smoothedAs(file: String, lengthMs: Long, newFps: Float, sound: Boolean): Clip = copy(
        uri = file, sourceMs = lengthMs, startMs = 0, endMs = min(durationMs, lengthMs), hasAudio = sound, fps = newFps, speed = 1f, curve = emptyList(),
        poses = poses.map { it.copy(atMs = time.toTimeline(it.atMs - startMs)) }, before = this, smooth = true,
    )

    fun swapped(swap: (String) -> String): Clip = copy(uri = swap(uri), before = before?.swapped(swap))

    /** Goes back to the clip from before the last rendering, keeping the trims and edits made since. */
    fun unrendered(): Clip {
        val b = before ?: return this
        val slowed = smooth && !b.smooth
        fun back(ms: Long) = if (slowed) b.sourceAt(ms) else ms + b.startMs
        val from = back(startMs)
        val to = min(b.endMs, back(endMs))
        val span = b.sourceSpanMs.toFloat()
        return copy(
            uri = b.uri, sourceMs = b.sourceMs, startMs = from, endMs = max(from + 1, to), hasAudio = b.hasAudio, fps = b.fps,
            speed = if (slowed) b.speed else speed, curve = if (slowed) TimeMap.part(b.curve, (from - b.startMs) / span, (to - b.startMs) / span) else curve,
            poses = poses.map { it.copy(atMs = back(it.atMs)) }, before = b.before, steadied = b.steadied, smooth = b.smooth,
        )
    }

    /** Size after crop and rotation. */
    val shownWidth: Int get() = if (rotation % 180 == 0) (width * crop.width).toInt() else (height * crop.height).toInt()
    val shownHeight: Int get() = if (rotation % 180 == 0) (height * crop.height).toInt() else (width * crop.width).toInt()
}

enum class LayerKind { TEXT, STICKER, IMAGE, COVER, VIDEO, FX }
enum class Blend(val label: String) {
    NORMAL("Normal"), LIGHTEN("Screen"), DARKEN("Multiply"), ADD("Add"), OVERLAY("Overlay"), SOFT("Soft light"), LIGHTER("Lighter"), DARKER("Darker"), DIFFERENCE("Difference")
}
enum class LayerMotion(val label: String) {
    NONE("None"), FADE("Fade"), RISE("Rise"), POP("Pop"), SLIDE("Slide"), TYPE("Type"), WIGGLE("Wiggle"),
    DROP("Drop"), SLIDE_RIGHT("From right"), GROW("Grow"), SHRINK("Shrink"), TURN("Turn in"), BOUNCE("Bounce"), WORDS("Word by word"), FLIP("Flip")
}
enum class LoopMotion(val label: String) { NONE("None"), WIGGLE("Wiggle"), PULSE("Pulse"), FLOAT("Float"), SWING("Swing"), BLINK("Blink"), SPIN("Spin"), SHAKE("Shake") }
enum class TextAlign(val label: String) { CENTRE("Centre"), LEFT("Left"), RIGHT("Right") }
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
    /** How the layer leaves. NONE keeps what the entrance does by itself. */
    val motionOut: LayerMotion = LayerMotion.NONE,
    val loop: LoopMotion = LoopMotion.NONE,
    val motionMs: Long = 450,
    /** A bundled or imported font. Empty means [face]. */
    val font: String = "",
    /** Second colour of a top-to-bottom gradient, or 0. */
    val color2: Long = 0,
    val glow: Long = 0,
    val spacing: Float = 0f,
    val lineGap: Float = 1.18f,
    val align: TextAlign = TextAlign.CENTRE,
    val stroke: Float = 0.14f,
    val mask: Mask = Mask(),
    // Effect layers only
    val fx: VideoFx = VideoFx.NONE,
    val fxStrength: Float = 0.6f,
    val look: String = Looks.ORIGINAL,
    val lookStrength: Float = 1f,
    /** Covers only: a plain colour instead of a blur, or 0. */
    val solid: Long = 0,
    /** The keyframes come from following something in the picture. */
    val tracked: Boolean = false,
) {
    fun visibleAt(ms: Long) = ms in startMs until endMs

    /** This layer as it looks at [ms], with keyframes applied. */
    fun at(ms: Long): Layer = Poses.at(poses, ms, tracked)?.let { copy(x = it.x, y = it.y, size = it.size, rotation = it.rotation, opacity = it.opacity) } ?: this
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
    val voice: VoiceFx = VoiceFx.NONE,
    val vocals: Vocals = Vocals.ALL,
    /** Beats in the source file, in milliseconds. */
    val beats: List<Long> = emptyList(),
) {
    /** The beats that can be heard, as positions on the timeline. */
    fun beatsAt(totalMs: Long): List<Long> {
        if (beats.isEmpty() || durationMs <= 0) return emptyList()
        val inside = beats.filter { it in startMs until endMs }.map { it - startMs }
        val until = if (loop) totalMs else min(totalMs, atMs + durationMs)
        val out = mutableListOf<Long>()
        var base = atMs
        while (base < until) { inside.forEach { if (base + it < until) out += base + it }; if (!loop) break; base += durationMs }
        return out
    }

    val durationMs get() = endMs - startMs
}

enum class Ratio(val label: String, val w: Int, val h: Int) {
    ORIGINAL("Original", 0, 0), TALL("9:16", 9, 16), WIDE("16:9", 16, 9), SQUARE("1:1", 1, 1),
    PORTRAIT("4:5", 4, 5), CLASSIC("4:3", 4, 3), CINEMA("21:9", 21, 9),
    TALL_CLASSIC("3:4", 3, 4), PHOTO("3:2", 3, 2), TALL_PHOTO("2:3", 2, 3), DOUBLE("2:1", 2, 1)
}

enum class Backdrop(val label: String) { BLUR("Blur"), BLACK("Black"), WHITE("White"), FILL("Fill"), COLOUR("Colour"), DEEP_BLUR("Deep blur") }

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
    val backColor: Long = 0xFF3B4CCA,
) {
    val durationMs get() = clips.sumOf { it.durationMs }

    /** The highest frame rate among the clips, rounded to a standard one. */
    val fps: Int get() {
        val top = clips.filter { !it.isImage }.maxOfOrNull { it.fps } ?: 30f
        return listOf(24, 25, 30, 50, 60, 90, 120).minBy { abs(it - top) }.coerceAtMost(60)
    }

    /** Every file the project needs. */
    val files: Set<String> get() = buildSet {
        clips.forEach { add(it.uri); generateSequence(it.before) { b -> b.before }.forEach { b -> add(b.uri) }; add(it.lut); if (it.cutout.mode != KeyMode.NONE && it.cutout.back == KeyBack.PICTURE) add(it.cutout.backUri) }
        layers.forEach { add(it.uri); if (it.font.startsWith("file:")) add(it.font) }
        sounds.forEach { add(it.uri) }
        remove("")
    }

    fun withFiles(swap: (String) -> String) = copy(
        clips = clips.map { it.copy(uri = swap(it.uri), lut = if (it.lut.isEmpty()) "" else swap(it.lut), before = it.before?.swapped(swap), cutout = if (it.cutout.backUri.isEmpty()) it.cutout else it.cutout.copy(backUri = swap(it.cutout.backUri))) },
        layers = layers.map { it.copy(uri = if (it.uri.isEmpty()) "" else swap(it.uri), font = if (it.font.startsWith("file:")) swap(it.font) else it.font) },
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
        fun even(v: Float) = max(16, ((v * fit) / 2 + 0.02f).toInt() * 2)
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
            hasAudio = false, denoise = 0f, before = null, steadied = false, smooth = false, transition = Transition.NONE, poses = if (c.poses.isEmpty()) emptyList() else listOf(pose.copy(atMs = 0)),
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

    /** Trims clips so that every cut lands on a beat, taking [every] beats at least for each clip. */
    fun cutToBeats(beats: List<Long>, every: Int = 1): Project {
        val marks = beats.sorted().filterIndexed { i, _ -> i % max(1, every) == every - 1 || every <= 1 }
        if (marks.isEmpty()) return this
        var at = 0L
        val out = clips.map { c ->
            val wanted = at + c.durationMs
            // The last beat before the clip runs out, so nothing has to be stretched.
            val beat = marks.lastOrNull { it <= wanted + 20 && it >= at + 200 }
            val length = if (beat == null) c.durationMs else beat - at
            at += length
            if (length >= c.durationMs) c else if (c.isImage) c.copy(endMs = c.startMs + length) else c.copy(endMs = max(c.startMs + 1, c.sourceAt(length)))
        }
        return copy(clips = out).tidy()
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
class History(initial: Project, private val limit: Int = 150) {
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

/** Keeps a number between two others. If they cross, as they do for something shorter than the shortest it could be cut to, the first counts. */
fun Long.within(from: Long, to: Long): Long = if (to <= from) from else coerceIn(from, to)
fun Float.within(from: Float, to: Float): Float = if (!(to > from)) from else coerceIn(from, to)
