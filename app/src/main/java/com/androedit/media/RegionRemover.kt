package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import com.androedit.model.CoverKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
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

    /**
     * One thing to remove. [mask] is painted on the upright picture. It counts from [fromMs] to [toMs].
     * With a [path], the mask follows it, starting from where it was painted at [paintedMs]. [whole] skips the search for the exact shape.
     */
    class Mark(val mask: Bitmap, val fromMs: Long = 0, val toMs: Long = FOREVER, val whole: Boolean = false, val path: List<CoverKey> = emptyList(), val paintedMs: Long = 0)

    const val FOREVER = Long.MAX_VALUE / 2000

    /** The picture model, loaded once and kept while anything still uses it. */
    private var net = 0L
    private var users = 0
    private fun borrow(context: Context): Long = synchronized(this) {
        if (net == 0L) net = NativeFill.netLoad(context.applicationContext.assets, Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        users++
        net
    }
    private fun giveBack() = synchronized(this) { if (--users == 0 && net != 0L) { NativeFill.netFree(net); net = 0L } }

    /** Everything learnt about the marks in one video. Made once, then used for previews and for the real thing. */
    class Study internal constructor(internal val context: Context, internal val input: Uri, private val copy: File?, internal val info: VideoInfo, internal val parts: List<Part>, internal val net: Long) : java.io.Closeable {
        /** How many marks were outlined exactly, out of how many. */
        val exact get() = parts.count { it.exact } to parts.size
        val seeThrough get() = parts.any { it.opacity < 1f }
        private var open = true

        /** One frame before and after. Quick, because only this frame is worked on. */
        suspend fun preview(atMs: Long): Pair<Bitmap, Bitmap>? = withContext(Dispatchers.Default) {
            synchronized(this@Study) { if (open) look(atMs) else null }
        }

        private fun look(atMs: Long): Pair<Bitmap, Bitmap>? =
            FrameReader(context, input).use { r ->
                if (atMs > 0) r.seek(atMs * 1000)
                val frame = ByteBuffer.allocateDirect(r.frameBytes)
                var t = r.read(frame)
                if (t < 0) { r.seek(0); t = r.read(frame) }
                if (t < 0) return@use null
                val before = picture(frame, r.width, r.height, info.rotation)
                for (p in parts) if (t in p.fromUs..p.toUs) {
                    val (x, y) = p.at(t)
                    val i420 = ByteBuffer.allocateDirect(p.region.w * p.region.h * 3 / 2)
                    val out = ByteBuffer.allocateDirect(p.region.w * p.region.h * 3)
                    NativeFill.cropOut(frame, r.width, r.height, i420, x, y, p.region.w, p.region.h)
                    if (NativeFill.finderGuess(p.finder, net, i420, p.region.w, p.region.h, out, true)) NativeFill.pasteIn(frame, r.width, r.height, i420, p.mask, x, y, p.region.w, p.region.h)
                }
                before to picture(frame, r.width, r.height, info.rotation)
            }

        @Synchronized override fun close() {
            if (!open) return
            open = false
            parts.forEach { NativeFill.finderFree(it.finder) }
            giveBack()
            copy?.delete()
        }
    }

    internal class Part(val region: MaskRegion, val finder: Long, val fromUs: Long, val toUs: Long, private val path: List<CoverKey>, private val from: CoverKey?, private val rotation: Int, private val shownW: Int, private val shownH: Int) {
        var mask = region.mask
        var exact = false
        var opacity = 1f

        /** Where the region sits at a time, in stored pixels. Always even, because colour is stored at half size. */
        fun at(us: Long): Pair<Int, Int> {
            if (from == null) return region.x to region.y
            val k = spot(path, us / 1000)
            val dx = ((k.x - from.x) * shownW).toInt()
            val dy = ((k.y - from.y) * shownH).toInt()
            val (sx, sy) = when (rotation) { 90 -> dy to -dx; 180 -> -dx to -dy; 270 -> -dy to dx; else -> dx to dy }
            return (region.x + sx and 1.inv()) to (region.y + sy and 1.inv())
        }
    }

    internal fun spot(path: List<CoverKey>, ms: Long): CoverKey {
        val i = path.indexOfFirst { it.atMs >= ms }
        if (i < 0) return path.last()
        if (i == 0) return path.first()
        val a = path[i - 1]
        val b = path[i]
        val k = (ms - a.atMs).toFloat() / max(1, b.atMs - a.atMs)
        return CoverKey(ms, a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k, a.w, a.h)
    }

    private fun picture(i420: ByteBuffer, w: Int, h: Int, rotation: Int): Bitmap {
        val rgba = ByteBuffer.allocateDirect(w * h * 4)
        NativeFill.toRgba(i420, w, h, rgba, min(w, h) >= 720)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(rgba) }
        return if (rotation == 0) b else Bitmap.createBitmap(b, 0, 0, w, h, Matrix().apply { postRotate(rotation.toFloat()) }, true)
    }

    /** The first picture worth looking at: many videos fade in from black, and some players' thumbnails come back empty. */
    suspend fun firstPicture(context: Context, source: Uri, lengthMs: Long): Pair<Long, Bitmap>? = withContext(Dispatchers.IO) {
        val times = listOf(0L, 500L, 1_500L, lengthMs / 5, lengthMs / 2).filter { it < max(1, lengthMs) }.distinct()
        var first: Pair<Long, Bitmap>? = null
        for (t in times) {
            val b = MediaProbe.frame(context, source, t, maxSide = 1600) ?: continue
            if (first == null) first = t to b
            if (!isBlank(b)) return@withContext t to b
        }
        // Everything was dark or missing, so ask the decoder itself.
        runCatching {
            val info = MediaProbe.video(context, source)
            FrameReader(context, source).use { r ->
                val f = ByteBuffer.allocateDirect(r.frameBytes)
                for (t in times) { if (t > 0) r.seek(t * 1000); if (r.read(f) >= 0) { val b = picture(f, r.width, r.height, info.rotation); if (!isBlank(b)) return@use t to b } }
                null
            }
        }.getOrNull() ?: first
    }

    fun isBlank(b: Bitmap): Boolean {
        val s = Bitmap.createScaledBitmap(b, 24, 24, true).let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
        val px = IntArray(24 * 24).also { s.getPixels(it, 0, 24, 0, 0, 24, 24) }
        return px.all { (it shr 16 and 255) < 14 && (it shr 8 and 255) < 14 && (it and 255) < 14 }
    }

    /** Looks at the video to learn the exact shape of each mark and whether anything shines through it. */
    suspend fun study(context: Context, source: Uri, marks: List<Mark>, onProgress: (Float) -> Unit = {}): Study = withContext(Dispatchers.Default) {
        val copy = standardCopy(context, source) { onProgress(it * 0.6f) }
        val base = if (copy != null) 0.6f else 0f
        val input = copy?.let(Uri::fromFile) ?: source
        val parts = mutableListOf<Part>()
        val net = borrow(context)
        try {
            val info = MediaProbe.video(context, input)
            FrameReader(context, input).use { reader ->
                val w = reader.width
                val h = reader.height
                val side = info.rotation % 180 != 0
                val sw = if (side) h else w
                val sh = if (side) w else h
                for (m in marks) {
                    val shown = scaleMask(m.mask, sw, sh).let { if (m.path.isEmpty()) it else MaskRegions.grow(it, sw, sh, min(sw, sh) / 90) }
                    val start = if (m.path.isEmpty()) null else spot(m.path, m.paintedMs)
                    for (r in MaskRegions.split(MaskRegions.unrotate(shown, sw, sh, info.rotation), w, h)) {
                        parts += Part(r, NativeFill.finderCreate(r.w, r.h, r.mask, min(w, h) / 720f), m.fromMs * 1000, m.toMs * 1000, m.path, start, info.rotation, sw, sh)
                            .also { it.exact = !m.whole && m.path.isEmpty() }  // until shown otherwise
                    }
                }
                require(parts.isNotEmpty()) { "Paint over something first." }
                val wanted = parts.filter { it.exact }
                val frame = ByteBuffer.allocateDirect(reader.frameBytes)
                val total = info.durationMs * 1000
                wanted.groupBy { it.fromUs to it.toUs }.values.forEachIndexed { g, group ->
                    val from = group[0].fromUs
                    val to = min(group[0].toUs, total)
                    val buffers = group.map { ByteBuffer.allocateDirect(it.region.w * it.region.h * 3 / 2) }
                    var seen = 0
                    fun look(t: Long) {
                        if (t < from || t > to) return
                        group.forEachIndexed { i, p -> NativeFill.cropOut(frame, w, h, buffers[i], p.region.x, p.region.y, p.region.w, p.region.h); NativeFill.finderSample(p.finder, buffers[i], p.region.w, p.region.h) }
                        seen++
                    }
                    // A few short looks all over the video tell more than one long one, and cost less than reading it all.
                    val fps = info.frameRate.coerceIn(10f, 120f)
                    val stops = 8
                    for (k in 0 until stops) {
                        coroutineContext.ensureActive()
                        val at = from + (to - from) * k / stops
                        if (k > 0 || at > 0) reader.seek(at)
                        val gap = max(1, min((fps * 0.2f).toInt(), ((to - from) / 1e6f * fps / stops / 5).toInt()))
                        for (n in 0 until 5 * gap) { val t = reader.read(frame); if (t < 0) break; if (n % gap == 0) look(t) }
                        onProgress(base + (1 - base) * (g + 0.7f * (k + 1) / stops) / max(1, wanted.size))
                    }
                    for (p in group) {
                        coroutineContext.ensureActive()
                        p.exact = seen >= 8 && NativeFill.finderAnalyse(p.finder, net)
                        if (p.exact) {
                            p.opacity = NativeFill.finderOpacity(p.finder)
                            val shape = NativeFill.finderShape(p.finder)
                            p.mask = ByteArray(shape.size) { if (shape[it] != 0.toByte()) MaskRegions.FILL else if (p.region.mask[it] == MaskRegions.AVOID) MaskRegions.AVOID else 0 }
                        }
                    }
                }
            }
            onProgress(1f)
            Study(context.applicationContext, input, copy, info, parts, net)
        } catch (e: Throwable) {
            parts.forEach { NativeFill.finderFree(it.finder) }
            giveBack()
            copy?.delete()
            throw e
        }
    }

    suspend fun video(study: Study, fast: Boolean, onProgress: (Float) -> Unit): Result = withContext(Dispatchers.Default) {
        val out = Exporter.tempFile(study.context, "mp4")
        try { Result(out, clean(study, if (fast) 3 else 1, out, onProgress)) } catch (e: Throwable) { out.delete(); throw e }
    }

    suspend fun video(context: Context, source: Uri, mask: Bitmap, fromMs: Long, toMs: Long, onProgress: (Float) -> Unit): Result =
        study(context, source, listOf(Mark(mask, fromMs, toMs))) { onProgress(it * 0.15f) }.use { s -> video(s, false) { onProgress(0.15f + it * 0.85f) } }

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

    private class Worker(val part: Part, window: Int) {
        val handle = NativeFill.create(part.region.w, part.region.h, part.mask, window)
        val fed: ByteBuffer = ByteBuffer.allocateDirect(part.region.w * part.region.h * 3 / 2)
        val done: ByteBuffer = ByteBuffer.allocateDirect(part.region.w * part.region.h * 3 / 2)
        /** Times of the frames handed over and not yet collected. */
        val times = ArrayDeque<Long>()
        var ended = false
    }

    /**
     * With [every] above 1, only some frames get the full treatment and those in between borrow from them.
     *
     * Three things run at the same time: one reader feeds the engines, their helpers fill in single frames, and the rest
     * collects finished frames, puts them back into the picture and saves it.
     */
    private suspend fun clean(study: Study, every: Int, out: File, onProgress: (Float) -> Unit): Boolean {
        val context = study.context
        val input = study.input
        val info = study.info
        val cores = Runtime.getRuntime().availableProcessors()
        val helpers = if (cores >= 6) 2 else 1
        val window = MaskRegions.window(study.parts.map { it.region })
        val slack = 6
        val began = System.currentTimeMillis()
        var frames = 0
        val lock = ReentrantLock()
        val changed = lock.newCondition()
        val workers = mutableListOf<Worker>()
        NativeFill.netThreads(study.net, if (helpers > 1) 2 else cores.coerceIn(1, 4))
        try {
            study.parts.forEach { p ->
                workers += Worker(p, window).also { if (study.net != 0L) NativeFill.setGuesser(it.handle, p.finder, study.net, helpers, every) }
            }
            // A mark that is only there for a while needs only the frames around that time.
            val lead = (window * 1_200_000f / info.frameRate.coerceIn(10f, 120f)).toLong()
            return coroutineScope {
                val feeder = launch(Dispatchers.IO) {
                    FrameReader(context, input).use { ahead ->
                        val frame = ByteBuffer.allocateDirect(ahead.frameBytes)
                        while (true) {
                            val t = ahead.read(frame)
                            for (k in workers) {
                                if (k.ended) continue
                                if (t < 0 || t > k.part.toUs + lead) {
                                    NativeFill.finish(k.handle)
                                    lock.withLock { k.ended = true; changed.signalAll() }
                                    continue
                                }
                                if (t < k.part.fromUs - lead) continue
                                lock.withLock { while (k.times.size > window + slack) { ensureActive(); changed.await(100, TimeUnit.MILLISECONDS) } }
                                val r = k.part.region
                                val (x, y) = k.part.at(t)
                                NativeFill.cropOut(frame, ahead.width, ahead.height, k.fed, x, y, r.w, r.h)
                                NativeFill.push(k.handle, k.fed, t in k.part.fromUs..k.part.toUs)
                                lock.withLock { k.times.addLast(t); changed.signalAll() }
                            }
                            if (t < 0 || workers.all { it.ended }) break
                            ensureActive()
                        }
                    }
                }
                var writer: FrameWriter? = null
                try {
                    FrameReader(context, input).use { behind ->
                        val w = behind.width
                        val h = behind.height
                        val frame = ByteBuffer.allocateDirect(behind.frameBytes)
                        val total = max(1L, info.durationMs * 1000)
                        while (true) {
                            ensureActive()
                            val t = behind.read(frame)
                            if (t < 0) break
                            for (k in workers) {
                                // Everything up to this moment is collected, so that the reader ahead never waits for nothing.
                                while (true) {
                                    val at = lock.withLock {
                                        while (k.times.isEmpty() && !k.ended && t >= k.part.fromUs) { ensureActive(); changed.await(100, TimeUnit.MILLISECONDS) }
                                        k.times.firstOrNull()?.takeIf { it <= t }
                                    } ?: break
                                    while (!NativeFill.pop(k.handle, k.done)) { ensureActive(); lock.withLock { changed.await(20, TimeUnit.MILLISECONDS) } }
                                    lock.withLock { k.times.removeFirst(); changed.signalAll() }
                                    if (at == t && t in k.part.fromUs..k.part.toUs) {
                                        val (x, y) = k.part.at(t)
                                        NativeFill.pasteIn(frame, w, h, k.done, k.part.mask, x, y, k.part.region.w, k.part.region.h)
                                    }
                                }
                            }
                            val sink = writer ?: FrameWriter(
                                context, out, w, h, info.rotation,
                                max((info.bitrate * 1.25f).toInt(), Exporter.bitrate(w, h, info.frameRate, ExportOptions(quality = Quality.BEST))),
                                info.frameRate, behind.outputFormat, if (info.hasAudio) input else null,
                            ).also { writer = it }
                            sink.write(frame, t)
                            frames++
                            onProgress((t.toFloat() / total).coerceIn(0f, 0.99f))
                        }
                    }
                    feeder.join()
                    android.util.Log.i("AndroEdit", "AndroEdit: removed ${workers.size} marks from $frames frames of ${info.width}x${info.height} in ${System.currentTimeMillis() - began} ms, on $cores cores")
                    val sink = writer ?: throw java.io.IOException("No frames could be read from this video.")
                    sink.finish()
                    onProgress(1f)
                    sink.lostSound
                } finally {
                    feeder.cancel()
                    writer?.close()
                }
            }
        } finally {
            // The reader has stopped by now, whatever happened.
            workers.forEach { NativeFill.destroy(it.handle) }
            NativeFill.netThreads(study.net, cores.coerceIn(1, 4))
        }
    }

    /** Cleans a photo. Only one picture exists, so everything under the mask is synthesised. */
    suspend fun photo(context: Context, picture: Bitmap, mask: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val net = borrow(context)
        try {
        val out = picture.copy(Bitmap.Config.ARGB_8888, true)
        val w = out.width
        val h = out.height
        for (r in MaskRegions.split(scaleMask(mask, w, h), w, h)) {
            val part = Bitmap.createBitmap(out, r.x, r.y, r.w, r.h)
            val buffer = ByteBuffer.allocateDirect(r.w * r.h * 4)
            part.copyPixelsToBuffer(buffer)
            if (net == 0L || !NativeFill.fillPicture(net, buffer, r.w, r.h, r.mask)) NativeFill.fillImage(buffer, r.w, r.h, r.mask)
            buffer.rewind()
            val done = Bitmap.createBitmap(r.w, r.h, Bitmap.Config.ARGB_8888)
            done.copyPixelsFromBuffer(buffer)
            val px = IntArray(r.w * r.h)
            done.getPixels(px, 0, r.w, 0, 0, r.w, r.h)
            out.setPixels(px, 0, r.w, r.x, r.y, r.w, r.h)
        }
        out
        } finally { giveBack() }
    }
}
