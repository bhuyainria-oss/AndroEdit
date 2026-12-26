package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import com.androedit.model.Clip
import com.androedit.model.Looks
import com.androedit.model.MaskShape
import com.androedit.model.Project
import com.androedit.model.Samples
import com.androedit.model.StageGlsl
import com.androedit.model.Template
import com.androedit.model.Transition
import com.androedit.model.VideoFx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.max

/** The sample pictures as ordinary files, which every part of the app can open. */
object SampleFiles {
    private fun file(context: Context, name: String): File {
        val out = File(File(context.filesDir, "scenes").apply { mkdirs() }, "$name.webp")
        val asset = "scenes/$name.webp"
        if (out.length() == 0L) {
            val part = File.createTempFile(name, ".part", out.parentFile)
            context.assets.open(asset).use { i -> part.outputStream().use { i.copyTo(it) } }
            part.renameTo(out)
        }
        return out
    }

    suspend fun project(context: Context, t: Template): Project = withContext(Dispatchers.IO) {
        Samples.fill(t) { name ->
            val f = file(context, name)
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            Clip(uri = Uri.fromFile(f).toString(), isImage = true, sourceMs = Project.MAX_PHOTO_MS, width = o.outWidth, height = o.outHeight, endMs = Project.DEFAULT_PHOTO_MS)
        }
    }
}

/**
 * Plays a project made of pictures at a small size, with the same shaders as the editor and the finished video. All of them share
 * one thread, so a screen full of templates never takes more than that.
 */
class TemplateReel(private val context: Context, private val project: Project, private val width: Int, private val height: Int) {
    private val clock = StageClock(project)
    private var program: GlProgram? = null
    private var target: GlTarget? = null
    private var pictures = listOf<Int>()
    private val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
    // One is on screen, one may still be on its way there, and one is being drawn.
    private val frames = Array(3) { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
    private var turn = 0

    suspend fun open() = Gl.run {
        Gl.enter()
        try {
            val made = HashMap<Any, Int>()
            pictures = project.clips.map { c -> made.getOrPut(listOf(c.uri, c.look, c.lookStrength, c.adjust)) { GlUtil.createTexture(coloured(c)) } }
            program = quad(UPRIGHT, StageGlsl.fragment(project.clips.map { it.fx }.toSet() - VideoFx.NONE, project.clips.dropLast(1).map { it.transition }.toSet(), masks = project.clips.any { it.mask.shape != MaskShape.NONE }))
            target = GlTarget(width, height)
        } catch (e: Throwable) { free(); throw e }
    }

    /** The clip's picture in its colours, filling the frame. Upside down, because textures start at the bottom. */
    private fun coloured(c: Clip): Bitmap {
        val b = MediaProbe.loadBitmap(context, Uri.parse(c.uri), max(width, height) * 5 / 4)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val k = max(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * k
        val h = b.height * k
        Canvas(out).apply { scale(1f, -1f, 0f, height / 2f) }.drawBitmap(
            b, null, RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2),
            Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(Looks.matrixFor(c.look, c.lookStrength, c.adjust).toAndroid()) },
        )
        return out
    }

    /** The picture at [ms], without its text. It stays valid until two more have been drawn. */
    suspend fun draw(ms: Long): Bitmap = Gl.run {
        val p = program ?: error("The reel isn't open.")
        val t = target!!
        val m = clock.at(ms)
        p.use()
        p.setSamplerTexIdUniform("uTexA", pictures[m.clip], 0)
        // Written as if larger, so fine patterns look the way they will on the finished video.
        p.setFloatsUniformIfPresent("uSize", floatArrayOf(width * 2f, height * 2f))
        p.putMoment(m, ms * 1000)
        p.putPicture("A", project, project.clips[m.clip], m.into)
        if (project.clips.dropLast(1).any { it.transition.blends }) {
            val k = m.other
            if (k != null) p.putPicture("B", project, project.clips[k], if (m.side > 0) 0 else project.clips[k].durationMs - 1)
            p.setSamplerTexIdUniform("uTexB", pictures[k ?: m.clip], 1)
        }
        t.use {
            p.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            pixels.rewind()
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        }
        GlUtil.checkGlError()
        pixels.rewind()
        turn = (turn + 1) % frames.size
        frames[turn].also { it.copyPixelsFromBuffer(pixels) }
    }

    suspend fun close() = Gl.run { free() }

    private fun free() {
        runCatching { program?.delete(); target?.release(); pictures.toSet().forEach { GlUtil.deleteTexture(it) } }
        program = null
        target = null
        pictures = emptyList()
        Gl.leave()
    }

    private object Gl {
        private val thread = Executors.newSingleThreadExecutor { Thread(it, "templates").apply { priority = Thread.NORM_PRIORITY - 1 } }.asCoroutineDispatcher()
        private var users = 0
        private var display: EGLDisplay? = null
        private var egl: EGLContext? = null
        private var surface: EGLSurface? = null

        suspend fun <T> run(block: () -> T): T = withContext(thread) { block() }

        fun enter() {
            if (users++ > 0) return
            val d = GlUtil.getDefaultEglDisplay()
            val c = GlUtil.createEglContext(d)
            display = d
            egl = c
            surface = GlUtil.createFocusedPlaceholderEglSurface(c, d)
        }
        fun leave() {
            if (users == 0 || --users > 0) return
            runCatching { EGL14.eglDestroySurface(display, surface); GlUtil.destroyEglContext(display, egl) }
            display = null; egl = null; surface = null
        }
    }

    internal companion object {
        /** Turned over, so that the first row read back is the top one. */
        const val UPRIGHT = """
attribute vec4 aFramePosition;
varying highp vec2 vUv;
void main() { gl_Position = vec4(aFramePosition.x, -aFramePosition.y, aFramePosition.zw); vUv = aFramePosition.xy * 0.5 + 0.5; }
"""
    }
}
