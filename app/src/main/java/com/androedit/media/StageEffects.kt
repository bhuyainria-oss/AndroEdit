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
import com.androedit.model.Backdrop
import com.androedit.model.LayerKind
import com.androedit.model.Project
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
            program.setSamplerTexIdUniform("uTex", inputTexId, 0)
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
            program.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }
}

private fun GlProgram.put(name: String, vararg v: Float) = setFloatsUniformIfPresent(name, v)

/** Places a clip on the project canvas and fills whatever it leaves uncovered. */
class CanvasFit(private val width: Int, private val height: Int, private val backdrop: Backdrop) : GlEffect {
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
            put("uMode", when (backdrop) { Backdrop.BLUR -> 0f; Backdrop.WHITE -> 2f; else -> 1f })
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
        sum += w * texture2D(uTex, clamp(b + o * vec2(0.022, 0.022 * uAspect), 0.002, 0.998)).rgb;
        total += w;
      }
    }
    gl_FragColor = vec4(sum / total * 0.55, 1.0);
  } else {
    gl_FragColor = vec4(vec3(uMode > 1.5 ? 1.0 : 0.0), 1.0);
  }
}
"""
    }
}

/** Effects, transitions and covers, which all depend on the position in the whole timeline. */
class TimelineFx(private val project: Project, private val stage: Stage = Stage(project)) : GlEffect {
    private val starts = LongArray(project.clips.size).also { s ->
        var t = 0L
        project.clips.forEachIndexed { i, c -> s[i] = t; t += c.durationMs }
    }
    private val covers = project.layers.filter { it.kind == LayerKind.COVER }

    val isNeeded = covers.isNotEmpty() || project.clips.any { it.fx != VideoFx.NONE || it.transition != Transition.NONE || it.poses.isNotEmpty() || it.place != null }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        QuadProgram(useHdr, FRAGMENT, { w, h -> Size(w, h) }) { w, h, timeUs ->
            val ms = timeUs / 1000
            val i = project.clipIndexAt(ms)
            val clip = project.clips[i]
            put("uSize", w.toFloat(), h.toFloat())
            put("uTime", (timeUs / 1_000_000.0 % 600.0).toFloat())
            put("uFx", clip.fx.ordinal.toFloat())
            put("uAmt", clip.fxStrength)

            var type = Transition.NONE
            var phase = 0f
            var side = 0f
            val into = ms - starts[i]
            val left = clip.durationMs - into
            val outHalf = project.transitionHalfMs(i)
            val inHalf = if (i > 0) project.transitionHalfMs(i - 1) else 0
            if (outHalf > 0 && left <= outHalf) {
                type = clip.transition
                phase = 1f - left.toFloat() / outHalf
                side = 1f
            } else if (inHalf > 0 && into < inHalf) {
                type = project.clips[i - 1].transition
                phase = 1f - into.toFloat() / inHalf
                side = -1f
            }
            put("uTrans", type.ordinal.toFloat())
            put("uPhase", phase.coerceIn(0f, 1f) * phase.coerceIn(0f, 1f))
            put("uSide", side)
            // Read live, so dragging the picture shows without rebuilding the player.
            val pose = (stage.project.clips.getOrNull(i)?.takeIf { it.id == clip.id } ?: clip).poseAt(into)
            put("uPose", pose.x, 1f - pose.y, max(0.02f, pose.size), Math.toRadians(pose.rotation.toDouble()).toFloat())

            val active = covers.filter { it.visibleAt(ms) }.take(MAX_COVERS)
            for (k in 0 until MAX_COVERS) {
                val c = active.getOrNull(k)
                if (c == null) {
                    put("uCover$k", 0f, 0f, 0f, 0f)
                    put("uStyle$k", 0f, 0f)
                } else {
                    val at = c.coverAt(ms)
                    put("uCover$k", at.x, 1f - at.y, max(0.001f, at.w / 2), max(0.001f, at.h / 2))
                    put("uStyle$k", if (c.pixelate) 1f else 0f, if (c.round) 1f else 0f)
                }
            }
        }

    companion object {
        const val MAX_COVERS = 6

        private val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uSize;
uniform float uTime, uFx, uAmt, uTrans, uPhase, uSide;
uniform vec4 uPose;
${(0 until MAX_COVERS).joinToString("\n") { "uniform vec4 uCover$it;\nuniform vec2 uStyle$it;" }}
varying highp vec2 vUv;

float hash(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}
vec3 tex(vec2 p) {
  // Zoom, pan and turn from the clip's keyframes.
  float shape = uSize.x / uSize.y;
  vec2 q = (p - uPose.xy) * vec2(shape, 1.0);
  float s = sin(uPose.w);
  float c = cos(uPose.w);
  q = vec2(c * q.x - s * q.y, s * q.x + c * q.y) / uPose.z / vec2(shape, 1.0) + 0.5;
  vec2 inside = step(vec2(-0.0005), q) * step(q, vec2(1.0005));
  return texture2D(uTex, clamp(q, 0.0, 1.0)).rgb * inside.x * inside.y;
}
bool is(float v, float k) { return abs(v - k) < 0.5; }
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

vec3 held(vec2 p) { return tex(clamp(p, 0.0, 1.0)); }

vec3 blurAt(vec2 p, float radius) {
  vec2 r = vec2(radius, radius * uSize.x / uSize.y);
  vec3 s = vec3(0.0);
  float t = 0.0;
  for (int j = -3; j <= 3; j++) {
    for (int i = -3; i <= 3; i++) {
      vec2 o = vec2(float(i), float(j)) / 3.0;
      float w = exp(-dot(o, o) * 1.6);
      s += w * held(p + o * r);
      t += w;
    }
  }
  return s / t;
}

vec3 styled(vec2 p) {
  float aspect = uSize.x / uSize.y;
  if (is(uFx, 1.0)) {
    vec2 d = (p - 0.5) * vec2(min(aspect, 1.0), min(1.0 / aspect, 1.0));
    return held(p) * (1.0 - uAmt * smoothstep(0.22, 0.78, length(d) * 1.25));
  }
  if (is(uFx, 2.0)) {
    vec3 c = held(p);
    float g = hash(floor(p * uSize * 0.5) + floor(uTime * 24.0) * 7.13) - 0.5;
    return c + g * 0.34 * uAmt * (1.0 - 0.6 * luma(c));
  }
  if (is(uFx, 3.0)) {
    float beat = step(0.62, hash(vec2(floor(uTime * 7.0), 3.1)));
    float band = floor(p.y * 26.0);
    float jump = (hash(vec2(band, floor(uTime * 14.0))) - 0.5) * step(0.72, hash(vec2(band * 1.7, floor(uTime * 11.0))));
    vec2 q = p + vec2(jump * 0.22 * uAmt * beat, 0.0);
    float s = 0.012 * uAmt * beat;
    return vec3(held(q + vec2(s, 0.0)).r, held(q).g, held(q - vec2(s, 0.0)).b);
  }
  if (is(uFx, 4.0)) {
    vec2 q = p;
    q.x += (hash(vec2(floor(p.y * uSize.y * 0.5), floor(uTime * 20.0))) - 0.5) * 0.004 * uAmt;
    q.x += sin(p.y * 9.0 + uTime * 2.0) * 0.002 * uAmt;
    vec3 c = vec3(held(q + vec2(0.005 * uAmt, 0.0)).r, held(q).g, held(q - vec2(0.006 * uAmt, 0.0)).b);
    c *= 1.0 - 0.16 * uAmt * step(0.5, fract(p.y * uSize.y / 4.0));
    return mix(c, vec3(luma(c)) * vec3(1.04, 1.0, 0.94) + 0.03, 0.35 * uAmt);
  }
  if (is(uFx, 5.0)) {
    vec2 s = vec2(0.012 * uAmt, 0.004 * uAmt);
    return vec3(held(p + s).r, held(p).g, held(p - s).b);
  }
  if (is(uFx, 6.0)) {
    vec2 o = vec2(sin(uTime * 41.0) + sin(uTime * 27.0), cos(uTime * 37.0) + sin(uTime * 19.0));
    return held((p - 0.5) * (1.0 - 0.05 * uAmt) + 0.5 + o * 0.011 * uAmt);
  }
  if (is(uFx, 7.0)) {
    float b = pow(0.5 + 0.5 * cos(uTime * 6.2832 * 1.6), 6.0);
    return held((p - 0.5) * (1.0 - 0.13 * uAmt * b) + 0.5) * (1.0 + 0.12 * uAmt * b);
  }
  if (is(uFx, 8.0)) return held(vec2(p.x < 0.5 ? p.x : 1.0 - p.x, p.y));
  if (is(uFx, 9.0)) {
    vec2 q = (p - 0.5) * vec2(aspect, 1.0);
    float r = length(q);
    float a = atan(q.y, q.x) + uTime * 0.15;
    float seg = 6.2832 / (4.0 + floor(uAmt * 6.0) * 2.0);
    a = abs(mod(a, seg) - seg * 0.5);
    return held(abs(mod(vec2(cos(a), sin(a)) * r / vec2(aspect, 1.0) + 0.5, 2.0) - 1.0));
  }
  if (is(uFx, 10.0)) {
    vec2 cell = vec2(mix(0.004, 0.05, uAmt)) * vec2(1.0, aspect);
    return held((floor(p / cell) + 0.5) * cell);
  }
  if (is(uFx, 11.0)) {
    vec3 c = held(p);
    vec3 b = blurAt(p, 0.02);
    return mix(c, 1.0 - (1.0 - c) * (1.0 - b * 0.7), uAmt);
  }
  if (is(uFx, 12.0)) {
    vec2 e = 1.0 / uSize;
    vec3 c = held(p);
    vec3 n = held(p + vec2(e.x, 0.0)) + held(p - vec2(e.x, 0.0)) + held(p + vec2(0.0, e.y)) + held(p - vec2(0.0, e.y));
    return c + (c * 4.0 - n) * 0.7 * uAmt;
  }
  if (is(uFx, 13.0)) {
    vec2 e = 1.4 / uSize;
    float gx = luma(held(p + vec2(e.x, 0.0))) - luma(held(p - vec2(e.x, 0.0)));
    float gy = luma(held(p + vec2(0.0, e.y))) - luma(held(p - vec2(0.0, e.y)));
    vec3 ink = vec3(1.0 - smoothstep(0.03, 0.30, length(vec2(gx, gy)) * 1.6));
    return mix(held(p), ink * vec3(0.98, 0.96, 0.92), uAmt);
  }
  if (is(uFx, 14.0)) { vec3 c = held(p); return mix(c, 1.0 - c, uAmt); }
  if (is(uFx, 15.0)) return held(p) * step(0.16 * uAmt, min(p.y, 1.0 - p.y));
  return held(p);
}

vec3 cover(vec3 c, vec2 p, vec4 k, vec2 style) {
  if (k.z <= 0.0) return c;
  vec2 d = abs(p - k.xy) / k.zw;
  float edge = style.y > 0.5 ? length(d) : max(d.x, d.y);
  if (edge >= 1.0) return c;
  vec3 h;
  if (style.x > 0.5) {
    vec2 cell = vec2(max(k.z, k.w * uSize.y / uSize.x) / 5.0);
    cell.y *= uSize.x / uSize.y;
    h = held((floor((p - k.xy) / cell) + 0.5) * cell + k.xy);
  } else {
    h = blurAt(p, max(k.z, k.w * uSize.y / uSize.x) * 0.55);
  }
  return mix(h, c, style.x > 0.5 ? 0.0 : smoothstep(0.86, 1.0, edge));
}

void main() {
  vec2 p = vUv;
  if (is(uTrans, 3.0)) p = (p - 0.5) * (uSide > 0.0 ? 1.0 - 0.75 * uPhase : 1.0 + 0.6 * uPhase) + 0.5;
  if (is(uTrans, 4.0)) p.x += uPhase * uSide;
  if (is(uTrans, 6.0)) {
    float a = uPhase * uSide * 1.9;
    vec2 q = (p - 0.5) * vec2(uSize.x / uSize.y, 1.0);
    q = mat2(cos(a), -sin(a), sin(a), cos(a)) * q * (1.0 - 0.4 * uPhase);
    p = 1.0 - abs(mod(q / vec2(uSize.x / uSize.y, 1.0) + 0.5, 2.0) - 1.0);
  }
  vec3 c;
  if (is(uTrans, 5.0) && uPhase > 0.01) c = blurAt(p, 0.09 * uPhase);
  else c = styled(p);
  if (is(uTrans, 4.0) && (p.x < 0.0 || p.x > 1.0)) c = vec3(0.0);
  if (is(uTrans, 3.0)) c *= 1.0 - 0.35 * uPhase;
  if (is(uTrans, 1.0)) c *= 1.0 - uPhase;
  if (is(uTrans, 2.0)) c = mix(c, vec3(1.0), uPhase);
${(0 until MAX_COVERS).joinToString("\n") { "  c = cover(c, vUv, uCover$it, uStyle$it);" }}
  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""
    }
}
