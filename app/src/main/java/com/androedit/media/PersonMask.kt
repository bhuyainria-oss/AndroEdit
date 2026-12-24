package com.androedit.media

import android.graphics.Bitmap
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A texture that can be drawn into. Every GL object here must be used on the thread that made it. */
internal class GlTarget(val width: Int, val height: Int) {
    val texture = GlUtil.createTexture(width, height, false)
    private val frameBuffer: Int

    init {
        // Making a frame buffer also binds it. Targets are made in the middle of drawing, so the output has to be put back.
        val old = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, old, 0)
        frameBuffer = GlUtil.createFboForTexture(texture)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, old[0])
    }

    /** Runs [draw] with this as the output, then puts the previous output back. */
    inline fun use(draw: () -> Unit) {
        val old = IntArray(5)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, old, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, old, 1)
        bind()
        try { draw() } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, old[0])
            GLES20.glViewport(old[1], old[2], old[3], old[4])
        }
    }

    fun bind() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer)
        GLES20.glViewport(0, 0, width, height)
    }

    fun release() { GlUtil.deleteTexture(texture); GlUtil.deleteFbo(frameBuffer) }
}

internal const val QUAD_VERTEX = """
attribute vec4 aFramePosition;
varying highp vec2 vUv;
void main() { gl_Position = aFramePosition; vUv = aFramePosition.xy * 0.5 + 0.5; }
"""

internal fun quad(vertex: String, fragment: String) = GlProgram(vertex, fragment).apply {
    setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
}

/** Finds people in a frame and gives back a texture that is white where they are. */
internal class PersonMask(private val every: Int) {
    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).enableRawSizeMask().build(),
    )
    private val copy = quad(QUAD_VERTEX, "precision mediump float;\nuniform sampler2D uTex;\nvarying highp vec2 vUv;\nvoid main() { gl_FragColor = texture2D(uTex, vec2(vUv.x, 1.0 - vUv.y)); }")
    private var small: GlTarget? = null
    private var pixels: ByteBuffer? = null
    private var picture: Bitmap? = null
    private var count = 0
    var texture = 0
        private set
    var width = 1
        private set
    var height = 1
        private set

    /** The mask's first row is the top of the picture. In previews it refreshes every other frame to stay smooth. */
    fun update(source: Int, sourceW: Int, sourceH: Int) {
        if (texture != 0 && count++ % every != 0) return
        val k = 256f / minOf(sourceW, sourceH)
        val w = maxOf(256, (sourceW * k).toInt())
        val h = maxOf(256, (sourceH * k).toInt())
        val target = small?.takeIf { it.width == w && it.height == h } ?: run { small?.release(); GlTarget(w, h).also { small = it } }
        val buffer = pixels?.takeIf { it.capacity() == w * h * 4 } ?: ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()).also { pixels = it }
        val bitmap = picture?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { picture = it }
        target.use {
            copy.use()
            copy.setSamplerTexIdUniform("uTex", source, 0)
            copy.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            buffer.rewind()
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        }
        buffer.rewind()
        bitmap.copyPixelsFromBuffer(buffer)
        val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(bitmap, 0)))
        width = mask.width
        height = mask.height
        val values = mask.buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val bytes = ByteBuffer.allocateDirect(width * height)
        for (i in 0 until width * height) bytes.put((values.get(i) * 255).toInt().coerceIn(0, 255).toByte())
        bytes.rewind()
        if (texture == 0) {
            val id = IntArray(1)
            GLES20.glGenTextures(1, id, 0)
            texture = id[0]
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        for ((key, value) in listOf(
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
        )) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, key, value)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, width, height, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, bytes)
        GlUtil.checkGlError()
    }

    fun release() {
        segmenter.close()
        small?.release()
        if (texture != 0) GlUtil.deleteTexture(texture)
        copy.delete()
    }
}

/** Shader code shared by overlays and main clips. `keyed` returns the colour, with how much to keep in alpha. */
internal const val CUTOUT_GLSL = """
uniform sampler2D uMask;
uniform vec2 uMaskSize;
uniform float uCut;
uniform vec3 uKey;
uniform vec2 uReach;
vec2 chromaOf(vec3 c) {
  return vec2(dot(c, vec3(-0.1146, -0.3854, 0.5)), dot(c, vec3(0.5, -0.4542, -0.0458)));
}
vec4 keyed(sampler2D tex, vec2 p) {
  vec3 c = texture2D(tex, p).rgb;
  if (uCut < 0.5) return vec4(c, 1.0);
  if (uCut < 1.5) {
    // The mask is small, so its edge is sharpened by trusting mask pixels of a similar colour.
    vec2 m = vec2(p.x, 1.0 - p.y);
    float sum = 0.0;
    float total = 0.0;
    for (int j = -2; j <= 2; j++) {
      for (int i = -2; i <= 2; i++) {
        vec2 o = vec2(float(i), float(j)) / uMaskSize;
        vec3 d = texture2D(tex, clamp(p + vec2(o.x, -o.y), 0.0, 1.0)).rgb - c;
        float w = exp(-dot(d, d) * 60.0 - float(i * i + j * j) * 0.22);
        sum += w * texture2D(uMask, m + o).r;
        total += w;
      }
    }
    return vec4(c, smoothstep(0.3, 0.72, sum / total));
  }
  vec2 k = chromaOf(uKey);
  vec2 v = chromaOf(c);
  float d = distance(v, k);
  float keep = smoothstep(uReach.x, uReach.x + uReach.y, d);
  // Take the screen's tint out of edges and reflections.
  vec2 dir = k / max(length(k), 0.001);
  float spill = max(0.0, dot(v, dir)) * (1.0 - smoothstep(uReach.x + uReach.y, uReach.x * 2.0 + uReach.y + 0.12, d));
  vec2 f = v - dir * spill;
  float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
  vec3 clean = vec3(y + 1.5748 * f.y, y - 0.1873 * f.x - 0.4681 * f.y, y + 1.8556 * f.x);
  return vec4(clamp(clean, 0.0, 1.0), keep);
}
"""

internal fun GlProgram.putCutout(c: com.androedit.model.Cutout, mask: PersonMask?, blank: Int) {
    setSamplerTexIdUniform("uMask", mask?.texture?.takeIf { it != 0 } ?: blank, 1)
    setFloatsUniformIfPresent("uMaskSize", floatArrayOf((mask?.width ?: 1).toFloat(), (mask?.height ?: 1).toFloat()))
    setFloatsUniformIfPresent("uCut", floatArrayOf(c.mode.ordinal.toFloat()))
    setFloatsUniformIfPresent("uKey", rgb(c.color))
    setFloatsUniformIfPresent("uReach", floatArrayOf(0.06f + c.reach * 0.3f, 0.02f + c.softness * 0.2f))
}

internal fun rgb(c: Long) = floatArrayOf((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)
