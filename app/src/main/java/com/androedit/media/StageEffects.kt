package com.androedit.media

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.androedit.model.Adjust
import com.androedit.model.Backdrop
import com.androedit.model.ColorMatrix34
import com.androedit.model.Grade
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Looks
import com.androedit.model.MaskShape
import com.androedit.model.Project
import com.androedit.model.StageGlsl
import com.androedit.model.Transition
import com.androedit.model.VideoFx
import kotlin.math.max
import kotlin.math.min

private const val VERTEX = """
attribute vec4 aFramePosition;
varying highp vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

/** Draws a full-frame quad with one fragment shader. */
private class QuadProgram(
    useHdr: Boolean,
    fragment: String,
    private val outputSize: (Int, Int) -> Size,
    private val sampler: String = "uTex",
    private val onRelease: () -> Unit = {},
    private val bind: GlProgram.(inW: Int, inH: Int, timeUs: Long) -> Unit,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program: GlProgram
    private var inW = 1
    private var inH = 1

    init {
        try {
            program = GlProgram(VERTEX, fragment)
            program.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inW = inputWidth
        inH = inputHeight
        return outputSize(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform(sampler, inputTexId, 0)
            program.bind(inW, inH, presentationTimeUs)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            onRelease()
            program.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }
}

private fun GlProgram.put(name: String, vararg v: Float) = setFloatsUniformIfPresent(name, v)

/** What there is to draw at one moment: the clip, and how far a transition has come. [side] is 1 on the way out and -1 on the way in. */
internal class StageMoment(val clip: Int, val into: Long, val left: Long, val type: Transition, val phase: Float, val side: Float, private val joint: Int) {
    /** The clip on the other side, when both are seen at once. */
    val other: Int? get() = if (joint < 0 || !type.blends) null else if (side > 0) joint + 1 else joint
    val isFirst get() = side < 0
    val cut get() = joint
}

internal class StageClock(private val project: Project) {
    private val starts = LongArray(project.clips.size).also { s ->
        var t = 0L
        project.clips.forEachIndexed { i, c -> s[i] = t; t += c.durationMs }
    }

    fun at(ms: Long): StageMoment {
        val i = project.clipIndexAt(ms)
        val clip = project.clips[i]
        val into = ms - starts[i]
        val left = clip.durationMs - into
        val outHalf = project.transitionHalfMs(i)
        val inHalf = if (i > 0) project.transitionHalfMs(i - 1) else 0
        return if (outHalf > 0 && left <= outHalf) StageMoment(i, into, left, clip.transition, (1f - left.toFloat() / outHalf).coerceIn(0f, 1f), 1f, i)
        else if (inHalf > 0 && into < inHalf) StageMoment(i, into, left, project.clips[i - 1].transition, (1f - into.toFloat() / inHalf).coerceIn(0f, 1f), -1f, i - 1)
        else StageMoment(i, into, left, Transition.NONE, 0f, 0f, -1)
    }
}

internal fun GlProgram.putMoment(m: StageMoment, timeUs: Long) {
    put("uTime", (timeUs / 1_000_000.0 % 600.0).toFloat())
    put("uTrans", m.type.ordinal.toFloat())
    put("uPhase", m.phase * m.phase)
    put("uSide", m.side)
    if (m.other != null) {
        // Half the way happens in each clip; the other one holds still meanwhile.
        val q = if (m.side > 0) m.phase / 2 else 1 - m.phase / 2
        put("uQ", q * q * (3 - 2 * q))
    }
}

internal fun GlProgram.putPicture(name: String, project: Project, c: com.androedit.model.Clip, at: Long) {
    val pose = c.poseAt(at)
    put("uPose$name", pose.x, 1f - pose.y, max(0.02f, pose.size), Math.toRadians(pose.rotation.toDouble()).toFloat())
    put("uFx$name", c.fx.ordinal.toFloat())
    put("uAmt$name", c.fxStrength)
    val (a, b) = StageGlsl.maskUniforms(c.mask)
    put("uMaskP$name", *a)
    put("uMaskQ$name", *b)
    // What shows around a clip that was made smaller.
    put("uBack", *when (project.backdrop) { Backdrop.WHITE -> floatArrayOf(1f, 1f, 1f); Backdrop.COLOUR -> rgb(project.backColor); else -> floatArrayOf(0f, 0f, 0f) })
}

/** Places a clip on the project canvas and fills whatever it leaves uncovered. */
class CanvasFit(private val width: Int, private val height: Int, private val backdrop: Backdrop, private val colour: Long = 0) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        QuadProgram(useHdr, FRAGMENT, { _, _ -> Size(width, height) }) { inW, inH, _ ->
            val clip = inW.toFloat() / inH
            val canvas = width.toFloat() / height
            var fx = min(1f, clip / canvas)
            var fy = min(1f, canvas / clip)
            val cx = max(1f, clip / canvas)
            val cy = max(1f, canvas / clip)
            if (backdrop == Backdrop.FILL) { fx = cx; fy = cy }
            // Avoids a hairline of backdrop when the shapes match to within a pixel.
            if (fx > 0.995f && fx < 1f) fx = 1f
            if (fy > 0.995f && fy < 1f) fy = 1f
            put("uFit", fx, fy)
            put("uCover", cx, cy)
            put("uMode", if (backdrop == Backdrop.BLUR || backdrop == Backdrop.DEEP_BLUR) 0f else 1f)
            put("uPlain", *when (backdrop) { Backdrop.WHITE -> floatArrayOf(1f, 1f, 1f); Backdrop.COLOUR -> rgb(colour); else -> floatArrayOf(0f, 0f, 0f) })
            put("uSoft", if (backdrop == Backdrop.DEEP_BLUR) 0.055f else 0.022f, if (backdrop == Backdrop.DEEP_BLUR) 0.38f else 0.55f)
            put("uAspect", canvas)
        }

    private companion object {
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uFit;
uniform vec2 uCover;
uniform float uMode;
uniform float uAspect;
uniform vec3 uPlain;
uniform vec2 uSoft;
varying highp vec2 vUv;
void main() {
  vec2 p = (vUv - 0.5) / uFit + 0.5;
  if (p.x >= 0.0 && p.x <= 1.0 && p.y >= 0.0 && p.y <= 1.0) {
    gl_FragColor = vec4(texture2D(uTex, p).rgb, 1.0);
  } else if (uMode < 0.5) {
    vec2 b = (vUv - 0.5) / (uCover * 1.12) + 0.5;
    vec3 sum = vec3(0.0);
    float total = 0.0;
    for (int j = -3; j <= 3; j++) {
      for (int i = -3; i <= 3; i++) {
        vec2 o = vec2(float(i), float(j));
        float w = exp(-dot(o, o) * 0.16);
        sum += w * texture2D(uTex, clamp(b + o * vec2(uSoft.x, uSoft.x * uAspect), 0.002, 0.998)).rgb;
        total += w;
      }
    }
    gl_FragColor = vec4(sum / total * uSoft.y, 1.0);
  } else {
    gl_FragColor = vec4(uPlain, 1.0);
  }
}
"""
    }
}

/** Follows the colours of one clip while it is being edited. */
class LiveGrade(private val context: Context, start: com.androedit.model.Clip, private val stage: Stage) {
    var shown = start
        private set

    /** The new colours, if they are no longer the ones on show. */
    fun changed(): Grade? {
        val c = stage.project.clips.find { it.id == shown.id } ?: return null
        val same = c.look == shown.look && c.lookStrength == shown.lookStrength && c.lut == shown.lut && c.curves == shown.curves && c.bands == shown.bands && c.adjust == shown.adjust
        if (same) return null
        shown = c
        return Grades.of(context, c)
    }
}

/** Colour, sharpness and vignette of one clip. The colours are worked out once, as a table, and looked up from there. */
class GradeFx(private val grade: Grade, private val sharpness: Float, private val vignette: Float, private val live: LiveGrade? = null) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val n = Grade.SIZE
        val id = IntArray(1)
        val bytes = java.nio.ByteBuffer.allocateDirect(n * n * n * 4).put(grade.tiles(n)).also { it.rewind() }
        GLES20.glGenTextures(1, id, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
        for ((key, value) in listOf(
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
        )) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, key, value)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, n * n, n, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        GlUtil.checkGlError()
        return QuadProgram(useHdr, FRAGMENT, { w, h -> Size(w, h) }, onRelease = { GlUtil.deleteTexture(id[0]) }) { w, h, _ ->
            live?.changed()?.let { g ->
                bytes.clear()
                bytes.put(g.tiles(n)).rewind()
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, n * n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
            }
            val a = live?.shown?.adjust
            setSamplerTexIdUniform("uTable", id[0], 1)
            put("uStep", 1f / w, 1f / h)
            put("uSharp", (a?.sharpness ?: sharpness).coerceAtLeast(0f) * 1.6f)
            put("uDark", (a?.vignette ?: vignette).coerceAtLeast(0f))
            put("uShape", w.toFloat() / h)
        }
    }

    private companion object {
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uTable;
uniform vec2 uStep;
uniform float uSharp, uDark, uShape;
varying highp vec2 vUv;
vec3 graded(vec3 c) {
  float b = c.b * 32.0;
  float low = min(floor(b), 31.0);
  vec2 at = vec2(low * 33.0 + c.r * 32.0 + 0.5, c.g * 32.0 + 0.5) / vec2(1089.0, 33.0);
  return mix(texture2D(uTable, at).rgb, texture2D(uTable, at + vec2(33.0 / 1089.0, 0.0)).rgb, b - low);
}
void main() {
  vec3 c = texture2D(uTex, vUv).rgb;
  if (uSharp > 0.0) {
    vec3 n = texture2D(uTex, vUv + vec2(uStep.x, 0.0)).rgb + texture2D(uTex, vUv - vec2(uStep.x, 0.0)).rgb + texture2D(uTex, vUv + vec2(0.0, uStep.y)).rgb + texture2D(uTex, vUv - vec2(0.0, uStep.y)).rgb;
    c += (c - n * 0.25) * uSharp;
  }
  c = graded(clamp(c, 0.0, 1.0));
  vec2 d = (vUv - 0.5) * vec2(min(uShape, 1.0), min(1.0 / uShape, 1.0));
  c *= 1.0 - uDark * smoothstep(0.18, 0.75, length(d) * 1.25);
  gl_FragColor = vec4(c, 1.0);
}
"""
    }
}

/** Effects, transitions, masks and covers, which all depend on the position in the whole timeline. */
class TimelineFx(private val project: Project, private val stage: Stage = Stage(project), private val stills: ((Int, Int) -> JointStills)? = null) : GlEffect {
    private val clock = StageClock(project)
    private val covers = project.layers.filter { it.kind == LayerKind.COVER }
    private val masks = project.clips.any { it.mask.shape != MaskShape.NONE }
    private val joints = project.clips.dropLast(1).map { it.transition }.toSet()

    val isNeeded = covers.isNotEmpty() || masks || project.clips.any { it.fx != VideoFx.NONE || it.poses.isNotEmpty() || it.place != null } || joints.any { it != Transition.NONE }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val slots = min(MAX_COVERS, covers.size)
        val blends = joints.any { it.blends }
        val source = StageGlsl.fragment(project.clips.map { it.fx }.toSet() - VideoFx.NONE, joints, slots, masks)
        var pictures: JointStills? = null
        var blank: GlTarget? = null
        return QuadProgram(useHdr, source, { w, h ->
            if (blends && pictures == null) pictures = stills?.invoke(w, h)
            Size(w, h)
        }, "uTexA", { pictures?.release(); blank?.release() }) { w, h, timeUs ->
            val ms = timeUs / 1000
            val m = clock.at(ms)
            // Read live, so dragging the picture shows without rebuilding the player.
            fun live(k: Int) = project.clips[k].let { c -> stage.project.clips.getOrNull(k)?.takeIf { it.id == c.id } ?: c }
            put("uSize", w.toFloat(), h.toFloat())
            putMoment(m, timeUs)
            putPicture("A", stage.project, live(m.clip), m.into)
            if (blends) {
                val k = m.other
                var other = 0
                if (k != null) {
                    other = pictures?.texture(m.cut, first = m.isFirst) ?: 0
                    putPicture("B", stage.project, live(k), if (m.side > 0) 0 else project.clips[k].durationMs - 1)
                } else {
                    val soon = project.transitionHalfMs(m.clip)
                    if (soon > 0 && project.clips[m.clip].transition.blends && m.left < soon + 1500) pictures?.prepare(m.clip)
                }
                if (other == 0) other = (blank ?: GlTarget(2, 2).also { blank = it }).texture
                setSamplerTexIdUniform("uTexB", other, 1)
            }

            // Live as well, so a cover follows the finger.
            val active = stage.project.layers.filter { it.kind == LayerKind.COVER && it.visibleAt(ms) }.take(slots)
            for (k in 0 until slots) {
                val c = active.getOrNull(k)
                if (c == null) {
                    put("uCover$k", 0f, 0f, 0f, 0f)
                    put("uStyle$k", 0f, 0f, 0f)
                } else {
                    val at = c.coverAt(ms)
                    put("uCover$k", at.x, 1f - at.y, max(0.001f, at.w / 2), max(0.001f, at.h / 2))
                    put("uStyle$k", if (c.pixelate) 1f else 0f, if (c.round) 1f else 0f, if (c.solid != 0L) 1f else 0f)
                    put("uInk$k", *rgb(c.solid))
                }
            }
        }
    }

    companion object { const val MAX_COVERS = 12 }
}

/** Effects and looks that have their own place on the timeline and cover everything below them. */
class FxLayers(private val layers: List<Layer>, private val stage: Stage) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        QuadProgram(useHdr, StageGlsl.fragment(layers.map { it.fx }.toSet() - VideoFx.NONE, tint = true), { w, h -> Size(w, h) }, "uTexA") { w, h, timeUs ->
            val ms = timeUs / 1000
            val l = layers.firstOrNull { it.visibleAt(ms) }?.let { l -> stage.project.layers.find { it.id == l.id } ?: l }
            put("uSize", w.toFloat(), h.toFloat())
            put("uTime", (timeUs / 1_000_000.0 % 600.0).toFloat())
            put("uPoseA", 0.5f, 0.5f, 1f, 0f)
            put("uFxA", (l?.fx ?: VideoFx.NONE).ordinal.toFloat())
            put("uAmtA", l?.fxStrength ?: 0f)
            put("uTint", *(if (l == null) ColorMatrix34.IDENTITY else Looks.matrixFor(l.look, l.lookStrength, Adjust())).toGl())
        }

    companion object {
        /** One pass for each row of effects that overlap in time. */
        fun rows(project: Project): List<List<Layer>> {
            val rows = mutableListOf<MutableList<Layer>>()
            for (l in project.layers.filter { it.kind == LayerKind.FX }.sortedBy { it.startMs }) (rows.firstOrNull { it.last().endMs <= l.startMs } ?: mutableListOf<Layer>().also { rows += it }) += l
            return rows.take(4)
        }
    }
}
