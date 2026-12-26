package com.androedit.media

import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import com.androedit.model.StageGlsl
import com.androedit.model.Transition
import com.androedit.model.VideoFx
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/** Draws small examples of effects and transitions on the user's own footage, with the shaders used for the real thing. */
object FxThumbs {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    const val SIDE = 144

    private fun square(b: Bitmap): Bitmap {
        val s = minOf(b.width, b.height)
        val cut = Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s)
        // Turned over, because textures start at the bottom.
        return Bitmap.createBitmap(Bitmap.createScaledBitmap(cut, SIDE, SIDE, true), 0, 0, SIDE, SIDE, Matrix().apply { postScale(1f, -1f) }, false).let {
            if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    suspend fun effects(picture: Bitmap, onEach: (VideoFx, Bitmap) -> Unit) = run(picture, null) { draw ->
        for (f in VideoFx.entries) onEach(f, draw(StageGlsl.fragment(setOf(f) - VideoFx.NONE), f.ordinal, 0))
    }

    suspend fun transitions(from: Bitmap, to: Bitmap, onEach: (Transition, Bitmap) -> Unit) = run(from, to) { draw ->
        for (t in Transition.entries.drop(1)) onEach(t, draw(StageGlsl.fragment(emptySet(), setOf(t)), 0, t.ordinal))
    }

    /** One picture with an effect on it, at its own size. [asW] x [asH] is the size its fine patterns are meant for. Blocks. */
    fun still(picture: Bitmap, fx: VideoFx, amount: Float, asW: Int, asH: Int): Bitmap = kotlinx.coroutines.runBlocking(thread) {
        val display = GlUtil.getDefaultEglDisplay()
        val context = GlUtil.createEglContext(display)
        val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
        try {
            val most = IntArray(1).also { GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
            val k = minOf(1f, most.toFloat() / maxOf(picture.width, picture.height))
            val w = maxOf(1, (picture.width * k).toInt())
            val h = maxOf(1, (picture.height * k).toInt())
            // Turned over, because textures start at the bottom.
            val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                android.graphics.Canvas(it).apply { scale(1f, -1f, 0f, h / 2f) }.drawBitmap(picture, null, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            }
            val texture = GlUtil.createTexture(source)
            val target = GlTarget(w, h)
            val p: GlProgram = quad(TemplateReel.UPRIGHT, StageGlsl.fragment(setOf(fx)))
            fun put(name: String, vararg v: Float) = p.setFloatsUniformIfPresent(name, v)
            p.use()
            p.setSamplerTexIdUniform("uTexA", texture, 0)
            put("uSize", asW.toFloat(), asH.toFloat())
            put("uTime", 1.37f)
            put("uFxA", fx.ordinal.toFloat()); put("uAmtA", amount)
            put("uPoseA", 0.5f, 0.5f, 1f, 0f); put("uPoseB", 0.5f, 0.5f, 1f, 0f)
            put("uTrans", 0f); put("uPhase", 0f); put("uSide", 0f); put("uQ", 0f)
            val buffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            target.use {
                p.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
            }
            GlUtil.checkGlError()
            buffer.rewind()
            p.delete()
            target.release()
            GlUtil.deleteTexture(texture)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(buffer) }
        } finally {
            EGL14.eglDestroySurface(display, surface)
            GlUtil.destroyEglContext(display, context)
        }
    }

    private suspend fun run(a: Bitmap, b: Bitmap?, block: suspend ((String, Int, Int) -> Bitmap) -> Unit) = withContext(thread) {
        val display = GlUtil.getDefaultEglDisplay()
        val context = GlUtil.createEglContext(display)
        val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
        try {
            val ta = GlUtil.createTexture(square(a))
            val tb = b?.let { GlUtil.createTexture(square(it)) }
            val target = GlTarget(SIDE, SIDE)
            val buffer = ByteBuffer.allocateDirect(SIDE * SIDE * 4).order(ByteOrder.nativeOrder())
            block { source, fx, transition ->
                ensureActive()
                val p: GlProgram = quad(QUAD_VERTEX, source)
                fun put(name: String, vararg v: Float) = p.setFloatsUniformIfPresent(name, v)
                p.use()
                p.setSamplerTexIdUniform("uTexA", ta, 0)
                if (transition > Transition.SPIN.ordinal) p.setSamplerTexIdUniform("uTexB", tb ?: ta, 1)
                put("uSize", SIDE * 3f, SIDE * 3f)  // as if larger, so fine patterns look the way they will on screen
                put("uTime", 1.37f)
                put("uFxA", fx.toFloat()); put("uAmtA", 0.75f)
                put("uPoseA", 0.5f, 0.5f, 1f, 0f); put("uPoseB", 0.5f, 0.5f, 1f, 0f)
                put("uTrans", transition.toFloat()); put("uPhase", if (transition > 0) 0.45f else 0f); put("uSide", if (transition > 0) 1f else 0f); put("uQ", 0.45f)
                var out: Bitmap? = null
                target.use {
                    p.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    buffer.rewind()
                    GLES20.glReadPixels(0, 0, SIDE, SIDE, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
                    buffer.rewind()
                    val raw = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(buffer) }
                    out = Bitmap.createBitmap(raw, 0, 0, SIDE, SIDE, Matrix().apply { postScale(1f, -1f) }, false)
                }
                p.delete()
                out!!
            }
            target.release()
        } finally {
            EGL14.eglDestroySurface(display, surface)
            GlUtil.destroyEglContext(display, context)
        }
    }

}
