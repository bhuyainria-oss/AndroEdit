package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Small pictures out of a video, many at once. Android's own thumbnails start a decoder for each one; here everything a filmstrip
 * asks for at about the same time goes through a single decoder, and only the frames that stand by themselves are decoded.
 */
object FilmFrames {
    private class Ask(val ms: Long) { val done = CompletableDeferred<Bitmap?>() }

    private val waiting = LinkedHashMap<String, ArrayList<Ask>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var working = false

    /** The nearest frame that stands by itself, at most [SIDE] pixels long, or null if this video needs another way. */
    suspend fun get(context: Context, uri: String, ms: Long): Bitmap? {
        val ask = Ask(ms)
        synchronized(waiting) {
            waiting.getOrPut(uri) { ArrayList() } += ask
            if (!working) { working = true; scope.launch { work(context.applicationContext) } }
        }
        try { return ask.done.await() } finally { ask.done.cancel() }  // scrolled past: nobody needs it any more
    }

    private suspend fun work(context: Context) {
        while (true) {
            delay(6)  // the rest of the strip asks within the same moment
            var uri = ""
            var asks = emptyList<Ask>()
            synchronized(waiting) {
                waiting.values.forEach { l -> l.removeAll { it.done.isCompleted } }
                waiting.entries.removeAll { it.value.isEmpty() }
                val next = waiting.entries.lastOrNull()
                if (next == null) { working = false; return }
                uri = next.key
                asks = next.value.takeLast(BATCH)
                next.value.removeAll(asks.toSet())
            }
            try { decode(context, Uri.parse(uri), asks) } catch (e: Exception) { Log.i("AndroEdit", "Filmstrip the slow way: ${e.message}") } catch (e: OutOfMemoryError) { Log.w("AndroEdit", "Filmstrip", e) }
            asks.forEach { it.done.complete(null) }
        }
    }

    private fun decode(context: Context, uri: Uri, asks: List<Ask>) {
        val x = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            x.setDataSource(context, uri, null)
            val track = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw IOException("no video")
            x.selectTrack(track)
            val f = x.getTrackFormat(track)
            fun int(k: String) = if (f.containsKey(k)) f.getInteger(k) else 0
            val transfer = int(MediaFormat.KEY_COLOR_TRANSFER)
            if (transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084) throw IOException("HDR")
            val turn = int(MediaFormat.KEY_ROTATION)
            val hd = min(int(MediaFormat.KEY_WIDTH), int(MediaFormat.KEY_HEIGHT)) >= 720
            // Frames that several places on the strip share are decoded once.
            val wanted = sortedMapOf<Long, MutableList<Ask>>()
            for (a in asks) {
                x.seekTo(a.ms * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                if (x.sampleTime >= 0) wanted.getOrPut(x.sampleTime) { mutableListOf() } += a
            }
            if (wanted.isEmpty()) throw IOException("no frames")
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            f.setInteger(MediaFormat.KEY_ROTATION, 0)
            val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(f, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            val times = wanted.keys.toList()
            var fed = 0
            var full = int(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL
            var last = System.nanoTime()
            while (true) {
                if ((System.nanoTime() - last) / 1_000_000 > 2_500) throw IOException("the decoder stalled")
                if (fed <= times.size) {
                    val i = c.dequeueInputBuffer(0)
                    if (i >= 0) {
                        if (fed == times.size) c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM) else {
                            x.seekTo(times[fed], MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            c.queueInputBuffer(i, 0, max(0, x.readSampleData(c.getInputBuffer(i)!!, 0)), times[fed], 0)
                        }
                        fed++
                        last = System.nanoTime()
                    }
                }
                val o = c.dequeueOutputBuffer(info, 4_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) c.outputFormat.let { if (it.containsKey(MediaFormat.KEY_COLOR_RANGE)) full = it.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL }
                if (o < 0) continue
                last = System.nanoTime()
                val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val whose = if (info.size > 0) wanted[info.presentationTimeUs] else null
                if (whose != null && whose.any { !it.done.isCompleted }) {
                    val image = c.getOutputImage(o) ?: throw IOException("no access to frames")
                    val b = image.use { small(it, hd, full, turn) }
                    whose.forEach { it.done.complete(b) }
                }
                c.releaseOutputBuffer(o, false)
                if (end) return
            }
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            x.release()
        }
    }

    private fun small(image: android.media.Image, hd: Boolean, full: Boolean, turn: Int): Bitmap {
        if (image.format != ImageFormat.YUV_420_888) throw IOException("an unusual kind of frame")
        val r = image.cropRect
        val k = min(1f, SIDE / max(r.width(), r.height()))
        val b = Bitmap.createBitmap(max(2, (r.width() * k).roundToInt()), max(2, (r.height() * k).roundToInt()), Bitmap.Config.ARGB_8888)
        val (y, u, v) = image.planes
        NativePhoto.small(y.buffer, y.rowStride, y.pixelStride, u.buffer, v.buffer, u.rowStride, u.pixelStride, r.left, r.top, r.width(), r.height(), b, hd, full)
        return if (turn == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
    }

    private const val SIDE = 240f
    private const val BATCH = 24
}
