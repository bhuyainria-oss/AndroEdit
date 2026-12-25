package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

/** Removes painted areas from a video, entirely on the phone. */
object RegionRemover {
    class Result(val file: File, val lostSound: Boolean)

    /** Scales a painted mask to the size of the picture and grows it to catch soft edges. */
    fun scaleMask(mask: Bitmap, w: Int, h: Int): BooleanArray {
        val s = Bitmap.createScaledBitmap(mask, w, h, true)
        val px = IntArray(w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        return MaskRegions.grow(BooleanArray(w * h) { (px[it] ushr 24) > 40 }, w, h, max(2, min(w, h) / 360))
    }

    suspend fun video(
        context: Context, source: Uri, mask: Bitmap, fromMs: Long, toMs: Long, onProgress: (Float) -> Unit,
    ): Result = withContext(Dispatchers.Default) {
        // The engine works on 8-bit frames.
        val standard = standardCopy(context, source) { onProgress(it * 0.15f) }
        val input = standard?.let(Uri::fromFile) ?: source
        val base = if (standard != null) 0.15f else 0f
        val out = Exporter.tempFile(context, "mp4")
        try {
            val lost = clean(context, input, mask, fromMs * 1000, toMs * 1000, out) { onProgress(base + it * (1 - base)) }
            Result(out, lost)
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally { standard?.delete() }
    }

    /** An ordinary-range copy of an HDR video, or null when it isn't HDR. */
    suspend fun standardCopy(context: Context, source: Uri, onProgress: (Float) -> Unit): File? {
        val probe = MediaProbe.video(context, source)
        if (!probe.isHdr) return null
        val out = Exporter.tempFile(context, "mp4")
        val item = EditedMediaItem.Builder(MediaItem.fromUri(source)).build()
        val c = Composition.Builder(EditedMediaItemSequence.withAudioAndVideoFrom(listOf(item)))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL).build()
        Exporter.run(context, c, out, max(probe.bitrate, 20_000_000), onProgress = onProgress)
        return out
    }

    private class Worker(val region: MaskRegion, window: Int) {
        val handle = NativeFill.create(region.w, region.h, region.mask, window)
        val buffer: ByteBuffer = ByteBuffer.allocateDirect(region.w * region.h * 3 / 2)
    }

    private suspend fun clean(
        context: Context, input: Uri, mask: Bitmap, fromUs: Long, toUs: Long, out: File, onProgress: (Float) -> Unit,
    ): Boolean {
        val info = MediaProbe.video(context, input)
        // One reader runs ahead to feed the engine; the other supplies the frames being finished.
        FrameReader(context, input).use { ahead ->
            FrameReader(context, input).use { behind ->
                val w = ahead.width
                val h = ahead.height
                val side = info.rotation % 180 != 0
                val shown = scaleMask(mask, if (side) h else w, if (side) w else h)
                val stored = MaskRegions.unrotate(shown, if (side) h else w, if (side) w else h, info.rotation)
                val regions = MaskRegions.split(stored, w, h)
                require(regions.isNotEmpty()) { "Paint over something first." }
                val window = MaskRegions.window(regions)
                val workers = mutableListOf<Worker>()
                var writer: FrameWriter? = null
                try {
                    regions.forEach { workers += Worker(it, window) }
                    val frame = ByteBuffer.allocateDirect(ahead.frameBytes)
                    val total = max(1L, info.durationMs * 1000)
                    var more = true
                    while (true) {
                        coroutineContext.ensureActive()
                        if (more) {
                            val t = ahead.read(frame)
                            if (t < 0) {
                                more = false
                                workers.forEach { NativeFill.finish(it.handle) }
                            } else workers.forEach {
                                val r = it.region
                                NativeFill.cropOut(frame, w, h, it.buffer, r.x, r.y, r.w, r.h)
                                NativeFill.push(it.handle, it.buffer, t in fromUs..toUs)
                            }
                        }
                        // Every engine has the same window, so they are all ready at the same time.
                        val ready = workers.map { NativeFill.pop(it.handle, it.buffer) }
                        if (ready.any { !it }) { if (more) continue else break }
                        val t = behind.read(frame)
                        if (t < 0) break
                        workers.forEach {
                            val r = it.region
                            if (t in fromUs..toUs) NativeFill.pasteIn(frame, w, h, it.buffer, r.mask, r.x, r.y, r.w, r.h)
                        }
                        val sink = writer ?: FrameWriter(
                            context, out, w, h, info.rotation,
                            max((info.bitrate * 1.25f).toInt(), Exporter.bitrate(w, h, info.frameRate, ExportOptions(quality = Quality.BEST))),
                            info.frameRate, behind.outputFormat, if (info.hasAudio) input else null,
                        ).also { writer = it }
                        sink.write(frame, t)
                        onProgress((t.toFloat() / total).coerceIn(0f, 0.99f))
                    }
                    val sink = writer ?: throw java.io.IOException("No frames could be read from this video.")
                    sink.finish()
                    onProgress(1f)
                    return sink.lostSound
                } finally {
                    workers.forEach { NativeFill.destroy(it.handle) }
                    writer?.close()
                }
            }
        }
    }

    /** Cleans a photo. Only one picture exists, so everything under the mask is synthesised. */
    suspend fun photo(picture: Bitmap, mask: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val out = picture.copy(Bitmap.Config.ARGB_8888, true)
        val w = out.width
        val h = out.height
        for (r in MaskRegions.split(scaleMask(mask, w, h), w, h)) {
            val part = Bitmap.createBitmap(out, r.x, r.y, r.w, r.h)
            val buffer = ByteBuffer.allocateDirect(r.w * r.h * 4)
            part.copyPixelsToBuffer(buffer)
            NativeFill.fillImage(buffer, r.w, r.h, r.mask)
            buffer.rewind()
            val done = Bitmap.createBitmap(r.w, r.h, Bitmap.Config.ARGB_8888)
            done.copyPixelsFromBuffer(buffer)
            val px = IntArray(r.w * r.h)
            done.getPixels(px, 0, r.w, 0, 0, r.w, r.h)
            out.setPixels(px, 0, r.w, r.x, r.y, r.w, r.h)
        }
        out
    }
}
