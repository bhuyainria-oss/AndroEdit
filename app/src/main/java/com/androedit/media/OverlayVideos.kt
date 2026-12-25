package com.androedit.media

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.androedit.model.Blend
import com.androedit.model.Clip
import com.androedit.model.KeyBack
import com.androedit.model.KeyMode
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Project
import com.androedit.model.StageGlsl
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The project as the effects should see it. The editor swaps it while playing, so a drag shows without rebuilding. */
class Stage(@Volatile var project: Project) {
    /** Called from a worker thread when the preview had to go on without an overlay frame that wasn't ready. */
    @Volatile var onLate: (() -> Unit)? = null
}

/**
 * Decodes one video straight into a GL texture, in step with whatever time is asked for. Media3 can also layer videos,
 * but its preview of several video tracks is still unfinished; this works the same way in the preview and the export.
 */
internal class VideoTap(context: Context, uri: String, private val patienceMs: Long) {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val format: MediaFormat
    private val external = GlUtil.createExternalTexture()
    private val frames = SurfaceTexture(external)
    private val surface = Surface(frames)
    private val arrived = Semaphore(0)
    private val thread = HandlerThread("overlay-frames").apply { start() }
    private val copy: GlProgram
    private val info = MediaCodec.BufferInfo()
    private val matrix = FloatArray(16)
    private var target: GlTarget
    private var inputDone = false
    private var outputDone = false
    private var held = -1
    private var heldUs = 0L
    private var shownUs = Long.MIN_VALUE
    var lastUsed = 0L

    val texture get() = target.texture
    val width get() = target.width
    val height get() = target.height

    init {
        extractor.setDataSource(context, Uri.parse(uri), null)
        val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            ?: throw IOException("The overlay has no video.")
        extractor.selectTrack(track)
        format = extractor.getTrackFormat(track)
        if (android.os.Build.VERSION.SDK_INT >= 31) format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        val side = format.containsKey(MediaFormat.KEY_ROTATION) && format.getInteger(MediaFormat.KEY_ROTATION) % 180 != 0
        val w = format.getInteger(if (side) MediaFormat.KEY_HEIGHT else MediaFormat.KEY_WIDTH)
        val h = format.getInteger(if (side) MediaFormat.KEY_WIDTH else MediaFormat.KEY_HEIGHT)
        val k = min(1f, 1920f / max(w, h))
        target = GlTarget(max(2, (w * k).toInt()), max(2, (h * k).toInt()))
        frames.setOnFrameAvailableListener({ arrived.release() }, Handler(thread.looper))
        copy = quad(
            "attribute vec4 aFramePosition;\nuniform mat4 uTexMatrix;\nvarying highp vec2 vUv;\nvoid main() { gl_Position = aFramePosition; vUv = (uTexMatrix * vec4(aFramePosition.xy * 0.5 + 0.5, 0.0, 1.0)).xy; }",
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float;\nuniform samplerExternalOES uTex;\nvarying highp vec2 vUv;\nvoid main() { gl_FragColor = texture2D(uTex, vUv); }",
        )
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, surface, null, 0)
        codec.start()
    }

    private fun jump(us: Long) {
        held = -1
        codec.stop()
        codec.configure(format, surface, null, 0)
        codec.start()
        extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        inputDone = false
        outputDone = false
        shownUs = Long.MIN_VALUE
    }

    /** False until the first frame has arrived; before that the texture holds nothing useful. */
    val hasFrame get() = shownUs != Long.MIN_VALUE

    /** Makes [texture] show the frame for [us]. False means the decoder didn't deliver it in time. */
    fun show(us: Long): Boolean {
        // Going back, or far ahead, is quicker from the nearest key frame than by decoding everything in between.
        if (if (hasFrame) us < shownUs - 1_000 || us > shownUs + 1_500_000 else held < 0 && !inputDone && extractor.sampleTime < us - 1_500_000) jump(us)
        val deadline = System.nanoTime() + patienceMs * 1_000_000
        while (System.nanoTime() < deadline) {
            // The held frame is shown only once the one after it turns out to be too late.
            if (held >= 0 && heldUs > us) return if (hasFrame) true else draw()
            if (outputDone) return if (held >= 0) draw() else true
            val next = pull() ?: continue
            if (held >= 0) {
                if (next.second > us) {
                    val drawn = draw()
                    held = next.first; heldUs = next.second
                    return drawn
                }
                codec.releaseOutputBuffer(held, false)
            }
            held = next.first; heldUs = next.second
        }
        return false
    }

    /** The next decoded frame, or null if none is ready yet. */
    private fun pull(): Pair<Int, Long>? {
        if (!inputDone) {
            val i = codec.dequeueInputBuffer(0)
            if (i >= 0) {
                val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                else { codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
            }
        }
        val o = codec.dequeueOutputBuffer(info, 4_000)
        if (o < 0) return null
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
        if (info.size == 0) { codec.releaseOutputBuffer(o, false); return null }
        return o to info.presentationTimeUs
    }

    private fun draw(): Boolean {
        arrived.drainPermits()
        codec.releaseOutputBuffer(held, true)
        held = -1
        if (!arrived.tryAcquire(patienceMs, TimeUnit.MILLISECONDS)) return false
        shownUs = heldUs
        // The new frame lands on whichever texture unit is active. This one is never used for anything else, so nothing gets overwritten.
        GLES20.glActiveTexture(GLES20.GL_TEXTURE7)
        frames.updateTexImage()
        frames.getTransformMatrix(matrix)
        target.use {
            copy.use()
            copy.setSamplerTexIdUniform("uTex", external, 7)
            copy.setFloatsUniform("uTexMatrix", matrix)
            copy.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
        GlUtil.checkGlError()
        return true
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
        surface.release()
        frames.release()
        thread.quitSafely()
        runCatching { target.release(); copy.delete(); GlUtil.deleteTexture(external) }
    }
}

/** Draws overlay videos above the main picture, with keyframes, rounded corners, blending and background removal. */
class OverlayVideos(private val stage: Stage, private val forPreview: Boolean) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(context, useHdr)

    private inner class Program(private val context: Context, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
        private val base = quad(QUAD_VERTEX, "precision mediump float;\nuniform sampler2D uTex;\nvarying highp vec2 vUv;\nvoid main() { gl_FragColor = vec4(texture2D(uTex, vUv).rgb, 1.0); }")
        private val top = GlProgram(
            "attribute vec4 aFramePosition;\nattribute vec4 aUv;\nvarying highp vec2 vUv;\nvoid main() { gl_Position = aFramePosition; vUv = aUv.xy; }",
            """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uUnder;
uniform vec2 uCanvas;
uniform float uOpacity, uCorner, uShape, uBlend;
uniform vec4 uMaskP, uMaskQ;
varying highp vec2 vUv;
$CUTOUT_GLSL
${StageGlsl.MASK}
vec3 mixed(vec3 b, vec3 c) {
  if (uBlend < 4.5) return mix(2.0 * b * c, 1.0 - 2.0 * (1.0 - b) * (1.0 - c), step(0.5, b));
  if (uBlend < 5.5) return (1.0 - 2.0 * c) * b * b + 2.0 * c * b;
  if (uBlend < 6.5) return max(b, c);
  if (uBlend < 7.5) return min(b, c);
  return abs(b - c);
}
void main() {
  vec4 c = keyed(uTex, vUv);
  // Distance to a rounded rectangle, measured in units of the shorter side.
  vec2 half_ = vec2(max(uShape, 1.0), max(1.0 / uShape, 1.0)) * 0.5;
  vec2 q = abs(vUv - 0.5) * half_ * 2.0 - half_ + uCorner;
  float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uCorner;
  float a = c.a * uOpacity * (1.0 - smoothstep(-0.004, 0.002, d)) * shown(vec2(vUv.x, 1.0 - vUv.y), uMaskP, uMaskQ, uShape);
  if (uBlend > 3.5) gl_FragColor = vec4(mixed(texture2D(uUnder, gl_FragCoord.xy / uCanvas).rgb, c.rgb) * a, a);
  else if (uBlend > 1.5 && uBlend < 2.5) gl_FragColor = vec4(mix(vec3(1.0), c.rgb, a), 1.0);
  else gl_FragColor = vec4(c.rgb * a, a);
}
""",
        )
        private val blank = GlTarget(2, 2)
        private val taps = LinkedHashMap<String, VideoTap>()
        private val broken = HashSet<String>()
        private val masks = HashMap<String, PersonMask>()
        private var w = 1
        private var h = 1

        override fun configure(inputWidth: Int, inputHeight: Int): Size { w = inputWidth; h = inputHeight; return Size(w, h) }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                base.use()
                base.setSamplerTexIdUniform("uTex", inputTexId, 0)
                base.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                val ms = presentationTimeUs / 1000
                val visible = stage.project.layers.filter { it.kind == LayerKind.VIDEO && it.visibleAt(ms) }
                for (l in visible) paint(l.at(ms), presentationTimeUs, inputTexId)
                // Decoders are scarce on phones, so ones that are no longer needed go straight away.
                val stale = taps.keys.filter { id -> visible.none { it.id == id } && ms - taps.getValue(id).lastUsed !in 0..400 }
                stale.forEach { taps.remove(it)?.release(); masks.remove(it)?.release() }
                GlUtil.checkGlError()
            } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e, presentationTimeUs) }
        }

        private fun paint(l: Layer, timeUs: Long, under: Int) {
            val name = l.id + l.uri
            if (name in broken) return
            val tap = try {
                taps[l.id] ?: VideoTap(context, l.uri, if (forPreview) 2_500 else 20_000).also { taps[l.id] = it }
            } catch (e: Exception) {
                // One unreadable overlay must not stop the whole video.
                Log.e("AndroEdit", "Overlay can't be opened", e)
                broken += name
                return
            }
            tap.lastUsed = timeUs / 1000
            if (!tap.show((l.trimMs * 1000 + timeUs - l.startMs * 1000).coerceAtLeast(0))) {
                // An export must never miss a frame silently. A preview goes on, and asks to be drawn again.
                if (!forPreview) throw VideoFrameProcessingException("This phone couldn't decode the overlay video in time.")
                Log.w("AndroEdit", "An overlay frame came too late")
                stage.onLate?.invoke()
            }
            if (!tap.hasFrame) return
            val mask = if (l.cutout.mode == KeyMode.PERSON) masks.getOrPut(l.id) { PersonMask(if (forPreview) 2 else 1) }.also { it.update(tap.texture, tap.width, tap.height) } else null

            val halfW = l.size / 2
            val halfH = halfW * tap.height / tap.width * w / h
            val a = Math.toRadians(-l.rotation.toDouble())
            val ratio = w.toFloat() / h
            fun corner(sx: Float, sy: Float): FloatArray {
                val x = sx * halfW
                val y = sy * halfH / ratio
                val rx = (x * cos(a) - y * sin(a)).toFloat()
                val ry = (x * sin(a) + y * cos(a)).toFloat() * ratio
                return floatArrayOf((l.x + rx) * 2 - 1, (1 - l.y + ry) * 2 - 1, 0f, 1f)
            }
            top.use()
            top.setBufferAttribute("aFramePosition", corner(-1f, -1f) + corner(1f, -1f) + corner(-1f, 1f) + corner(1f, 1f), 4)
            top.setBufferAttribute("aUv", floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f, 1f, 0f, 1f, 1f, 1f, 0f, 1f), 4)
            top.setSamplerTexIdUniform("uTex", tap.texture, 0)
            top.setFloatsUniformIfPresent("uOpacity", floatArrayOf(l.opacity))
            top.setFloatsUniformIfPresent("uCorner", floatArrayOf(l.corner * 0.5f))
            top.setFloatsUniformIfPresent("uShape", floatArrayOf(tap.width.toFloat() / tap.height))
            top.setFloatsUniformIfPresent("uBlend", floatArrayOf(l.blend.ordinal.toFloat()))
            top.putCutout(l.cutout, mask, blank.texture)
            top.setSamplerTexIdUniform("uUnder", under, 3)
            top.setFloatsUniformIfPresent("uCanvas", floatArrayOf(w.toFloat(), h.toFloat()))
            val (mp, mq) = StageGlsl.maskUniforms(l.mask)
            top.setFloatsUniformIfPresent("uMaskP", mp)
            top.setFloatsUniformIfPresent("uMaskQ", mq)
            top.bindAttributesAndUniforms()
            GLES20.glEnable(GLES20.GL_BLEND)
            when (l.blend) {
                Blend.ADD -> GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
                Blend.LIGHTEN -> GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_COLOR)
                Blend.DARKEN -> GLES20.glBlendFunc(GLES20.GL_DST_COLOR, GLES20.GL_ZERO)
                // The other modes need to read the picture underneath, which the shader does.
                else -> GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisable(GLES20.GL_BLEND)
            // The picture underneath belongs to Media3, so it isn't left within reach of the decoder.
            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }

        override fun release() {
            super.release()
            taps.values.forEach { it.release() }
            masks.values.forEach { it.release() }
            runCatching { blank.release(); base.delete(); top.delete() }
        }
    }
}

/** Replaces the background of a main clip. */
class ClipCutout(private val clip: Clip, private val forPreview: Boolean) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = object : BaseGlShaderProgram(useHdr, 1) {
        private val program = quad(QUAD_VERTEX, """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uBack;
uniform float uBackMode;
uniform vec3 uBackColor;
uniform vec2 uBackFit;
uniform float uShape;
varying highp vec2 vUv;
$CUTOUT_GLSL
void main() {
  vec4 c = keyed(uTex, vUv);
  vec3 b = uBackColor;
  if (uBackMode < 0.5) {
    b = vec3(0.0);
    float total = 0.0;
    for (int j = -4; j <= 4; j++) {
      for (int i = -4; i <= 4; i++) {
        vec2 o = vec2(float(i), float(j));
        float w = exp(-dot(o, o) * 0.09);
        b += w * texture2D(uTex, clamp(vUv + o * vec2(0.011, 0.011 * uShape), 0.0, 1.0)).rgb;
        total += w;
      }
    }
    b /= total;
  } else if (uBackMode > 1.5) {
    b = texture2D(uBack, vec2(vUv.x - 0.5, 0.5 - vUv.y) * uBackFit + 0.5).rgb;
  }
  gl_FragColor = vec4(mix(b, c.rgb, c.a), 1.0);
}
""")
        private val blank = GlTarget(2, 2)
        private val mask = if (clip.cutout.mode == KeyMode.PERSON) PersonMask(if (forPreview) 2 else 1) else null
        private val picture = if (clip.cutout.back == KeyBack.PICTURE && clip.cutout.backUri.isNotEmpty()) runCatching { MediaProbe.loadBitmap(context, Uri.parse(clip.cutout.backUri), 1920) }.getOrNull() else null
        private val pictureTex = picture?.let { GlUtil.createTexture(it) }
        private var w = 1
        private var h = 1

        override fun configure(inputWidth: Int, inputHeight: Int): Size { w = inputWidth; h = inputHeight; return Size(w, h) }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                mask?.update(inputTexId, w, h)
                val shape = w.toFloat() / h
                program.use()
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                program.setSamplerTexIdUniform("uBack", pictureTex ?: blank.texture, 2)
                val mode = clip.cutout.back
                program.setFloatsUniformIfPresent("uBackMode", floatArrayOf(if (mode == KeyBack.PICTURE && pictureTex == null) 1f else mode.ordinal.toFloat()))
                program.setFloatsUniformIfPresent("uBackColor", rgb(clip.cutout.backColor))
                val ps = picture?.let { it.width.toFloat() / it.height } ?: shape
                program.setFloatsUniformIfPresent("uBackFit", floatArrayOf(min(1f, shape / ps), min(1f, ps / shape)))
                program.setFloatsUniformIfPresent("uShape", floatArrayOf(shape))
                program.putCutout(clip.cutout, mask, blank.texture)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e, presentationTimeUs) }
        }

        override fun release() {
            super.release()
            mask?.release()
            runCatching { blank.release(); pictureTex?.let(GlUtil::deleteTexture); program.delete() }
        }
    }
}

/** Finds the colour of a green or blue screen from the edges of a frame, where the screen usually shows. */
object ScreenColour {
    fun guess(px: IntArray, w: Int, h: Int): Long? {
        val bins = HashMap<Int, IntArray>()
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            if (x in w / 7 until w * 6 / 7 && y > h / 7) continue
            val c = px[y * w + x]
            val r = c shr 16 and 255
            val g = c shr 8 and 255
            val b = c and 255
            val top = maxOf(r, g, b)
            if (top < 50 || top - minOf(r, g, b) < top * 0.3f || r == top) continue  // grey, dark or skin-like
            val a = bins.getOrPut((r shr 5 shl 10) or (g shr 5 shl 5) or (b shr 5)) { IntArray(4) }
            a[0] += r; a[1] += g; a[2] += b; a[3]++
        }
        val best = bins.values.maxByOrNull { it[3] } ?: return null
        if (best[3] < w * h / 4 / 60) return null
        return 0xFF000000L or ((best[0] / best[3]).toLong() shl 16) or ((best[1] / best[3]).toLong() shl 8) or (best[2] / best[3]).toLong()
    }
}
