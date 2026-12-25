package com.androedit.media

import android.content.Context
import android.net.Uri
import com.androedit.model.Clip
import com.androedit.model.CoverKey
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Pose
import com.androedit.model.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object NativeMotion {
    init { System.loadLibrary("motion") }

    external fun steadyNew(w: Int, h: Int): Long
    external fun steadyAdd(handle: Long, i420: ByteBuffer)
    external fun steadySolve(handle: Long, budget: Float): Float
    external fun steadyWarp(handle: Long, index: Int, from: ByteBuffer, to: ByteBuffer)
    external fun steadyFree(handle: Long)
    external fun followNew(gray: ByteBuffer, w: Int, h: Int, cx: Float, cy: Float, bw: Float, bh: Float): Long
    external fun followNext(handle: Long, gray: ByteBuffer, box: FloatArray): Float
    external fun followFree(handle: Long)
    external fun betweenNew(w: Int, h: Int): Long
    external fun betweenPair(handle: Long, first: ByteBuffer, second: ByteBuffer)
    external fun betweenMake(handle: Long, t: Float, out: ByteBuffer)
    external fun betweenFree(handle: Long)
    external fun small(i420: ByteBuffer, w: Int, h: Int, out: ByteBuffer, ow: Int, oh: Int)
}

enum class Steadiness(val label: String, val budget: Float) { LIGHT("Light", 0.025f), MEDIUM("Medium", 0.05f), STRONG("Strong", 0.09f) }

/** Tools that look at how the picture moves. Everything runs on the phone. */
object MotionTools {
    class Rendered(val file: File, val lengthMs: Long, val fps: Float, val hasSound: Boolean, val zoom: Float = 1f)

    /** Takes the shake out of the part of [clip] that's in use. The picture is enlarged just enough to hide its moving edges. */
    suspend fun steady(context: Context, clip: Clip, level: Steadiness, onProgress: (Float) -> Unit): Rendered = withContext(Dispatchers.Default) {
        val copy = RegionRemover.standardCopy(context, Uri.parse(clip.uri)) { onProgress(it * 0.15f) }
        val start = if (copy == null) 0f else 0.15f
        fun step(v: Float) = onProgress(start + v * (1 - start))
        val source = copy?.let(Uri::fromFile) ?: Uri.parse(clip.uri)
        val info = MediaProbe.video(context, source)
        val from = clip.startMs * 1000
        val to = clip.endMs * 1000
        val out = Exporter.tempFile(context, "mp4")
        var writer: FrameWriter? = null
        var handle = 0L
        try {
            FrameReader(context, source).use { reader ->
                val frame = ByteBuffer.allocateDirect(reader.frameBytes)
                val done = ByteBuffer.allocateDirect(reader.frameBytes)
                handle = NativeMotion.steadyNew(reader.width, reader.height)
                val times = ArrayList<Long>()
                reader.seek(from)
                while (true) {
                    coroutineContext.ensureActive()
                    val t = reader.read(frame)
                    if (t < 0 || t >= to) break
                    NativeMotion.steadyAdd(handle, frame)
                    times += t
                    step(0.4f * (t - from) / (to - from))
                }
                if (times.size < 5) throw IOException("This clip is too short to steady.")
                val zoom = NativeMotion.steadySolve(handle, level.budget)
                reader.seek(from)
                for (i in times.indices) {
                    coroutineContext.ensureActive()
                    val t = reader.read(frame)
                    if (t < 0) break
                    NativeMotion.steadyWarp(handle, i, frame, done)
                    val sink = writer ?: FrameWriter(
                        context, out, reader.width, reader.height, info.rotation, rate(info, reader.width, reader.height, info.frameRate), info.frameRate,
                        reader.outputFormat, if (clip.hasAudio) source else null, from..to,
                    ).also { writer = it }
                    sink.write(done, if (i == 0) 0 else t - from)
                    step(0.4f + 0.6f * i / times.size)
                }
                writer?.finish()
                Rendered(out, clip.sourceSpanMs, info.frameRate, clip.hasAudio && writer?.lostSound == false, zoom)
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            if (handle != 0L) NativeMotion.steadyFree(handle)
            writer?.close()
            copy?.delete()
        }
    }

    private fun rate(info: VideoInfo, w: Int, h: Int, fps: Float) = max((info.bitrate * 1.2f).toInt(), Exporter.bitrate(w, h, fps, ExportOptions(quality = Quality.BEST)))

    /** Plays a slowed-down clip with new frames in between, so it glides instead of stuttering. */
    suspend fun smooth(context: Context, clip: Clip, onProgress: (Float) -> Unit): Rendered = withContext(Dispatchers.Default) {
        val copy = RegionRemover.standardCopy(context, Uri.parse(clip.uri)) { onProgress(it * 0.15f) }
        val start = if (copy == null) 0f else 0.15f
        fun step(v: Float) = onProgress(start + v * (1 - start))
        val source = copy?.let(Uri::fromFile) ?: Uri.parse(clip.uri)
        val info = MediaProbe.video(context, source)
        val fps = info.frameRate.coerceIn(30f, 60f)
        val length = clip.durationMs
        val count = max(2, (length * fps / 1000).roundToInt())
        val out = Exporter.tempFile(context, "mp4")
        var sound: File? = null
        var writer: FrameWriter? = null
        var handle = 0L
        try {
            // Android stretches the sound; only the picture needs new frames.
            if (clip.hasAudio) sound = Exporter.tempFile(context, "m4a").also { f ->
                Exporter.run(context, Compositor.clipSound(clip.copy(uri = source.toString())), f, 160_000, onProgress = { step(it * 0.08f) })
            }
            FrameReader(context, source).use { reader ->
                var a = ByteBuffer.allocateDirect(reader.frameBytes)
                var b = ByteBuffer.allocateDirect(reader.frameBytes)
                val made = ByteBuffer.allocateDirect(reader.frameBytes)
                handle = NativeMotion.betweenNew(reader.width, reader.height)
                reader.seek(clip.startMs * 1000)
                var ta = reader.read(a)
                if (ta < 0) throw IOException("No frames could be read from this video.")
                var tb = reader.read(b)
                var paired = false
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    val ms = (i * 1000.0 / fps).toLong()
                    val want = clip.sourceAt(min(ms, length)) * 1000
                    while (tb in 0..want) {
                        val t = a; a = b; b = t
                        ta = tb
                        tb = reader.read(b)
                        paired = false
                    }
                    val into = if (tb <= ta) 0f else ((want - ta).toFloat() / (tb - ta)).coerceIn(0f, 1f)
                    val slow = clip.sourceAt(min(length, ms + 200)) - clip.sourceAt(ms) < 190
                    val frame = when {
                        tb < 0 || into < 0.04f -> a
                        into > 0.96f -> b
                        // At normal speed and above there are enough real frames.
                        !slow -> if (into < 0.5f) a else b
                        else -> {
                            if (!paired) { NativeMotion.betweenPair(handle, a, b); paired = true }
                            NativeMotion.betweenMake(handle, into, made)
                            made
                        }
                    }
                    val sink = writer ?: FrameWriter(
                        context, out, reader.width, reader.height, info.rotation, rate(info, reader.width, reader.height, fps), fps, reader.outputFormat, sound?.let(Uri::fromFile),
                    ).also { writer = it }
                    sink.write(frame, (i * 1_000_000.0 / fps).toLong())
                    step(0.08f + 0.92f * i / count)
                }
                writer?.finish()
                Rendered(out, (count * 1000 / fps).toLong(), fps, sound != null && writer?.lostSound == false)
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            if (handle != 0L) NativeMotion.betweenFree(handle)
            writer?.close()
            sound?.delete()
            copy?.delete()
        }
    }

    /**
     * Follows what's inside [box] through the clip under [atMs], in both directions. The result is where it is on the canvas over
     * time, with [CoverKey.w] and [CoverKey.h] following its size.
     */
    suspend fun follow(context: Context, project: Project, box: CoverKey, atMs: Long, range: LongRange, onProgress: (Float) -> Unit): List<CoverKey> = withContext(Dispatchers.Default) {
        val index = project.clipIndexAt(atMs)
        val clip = project.clips.getOrNull(index) ?: throw IOException("Move the playhead onto a clip first.")
        if (clip.isImage) throw IOException("A photo doesn't move, so there is nothing to follow.")
        val start = project.clipStart(index)
        val source = Uri.parse(clip.uri)
        val rotation = MediaProbe.video(context, source).rotation
        val from = clip.sourceAt((range.first - start).coerceIn(0, clip.durationMs)) * 1000
        val to = clip.sourceAt((range.last - start).coerceIn(0, clip.durationMs)) * 1000
        val now = clip.sourceAt((atMs - start).coerceIn(0, clip.durationMs - 1)) * 1000
        val first = turn(ClipGeometry.toSource(clip, project, box, atMs - start), rotation, back = true)
        val path = track(context, source, first, now, from, to, onProgress).map { (t, b) ->
            val into = clip.time.toTimeline(t / 1000 - clip.startMs)
            val s = turn(CoverKey(0, b[0], b[1], b[2], b[3]), rotation, back = false)
            ClipGeometry.toCanvas(clip, project, s.x, s.y, s.w, s.h, start + into, into)
        }
        calm(path)
    }

    /** The same for a plain video, with everything measured on its own upright frame and in its own time. */
    suspend fun followIn(context: Context, source: Uri, box: CoverKey, atMs: Long, range: LongRange, onProgress: (Float) -> Unit): List<CoverKey> = withContext(Dispatchers.Default) {
        val rotation = MediaProbe.video(context, source).rotation
        calm(track(context, source, turn(box, rotation, back = true), atMs * 1000, range.first * 1000, range.last * 1000, onProgress).map { (t, b) -> turn(CoverKey(t / 1000, b[0], b[1], b[2], b[3]), rotation, back = false) })
    }

    /** Positions on the frame as it is stored, by time in microseconds. */
    private suspend fun track(context: Context, source: Uri, first: CoverKey, now: Long, from: Long, to: Long, onProgress: (Float) -> Unit): List<Pair<Long, FloatArray>> {
        val found = ArrayList<Pair<Long, FloatArray>>()
        FrameReader(context, source).use { reader ->
            val k = max(1f, max(reader.width, reader.height) / 640f)
            val w = max(16, (reader.width / k).toInt())
            val h = max(16, (reader.height / k).toInt())
            val frame = ByteBuffer.allocateDirect(reader.frameBytes)
            // The part before the playhead is kept, small, and then followed backwards.
            val room = (60L * 1024 * 1024 / (w * h)).toInt()
            val before = ArrayDeque<Pair<Long, ByteBuffer>>()
            var small = ByteBuffer.allocateDirect(w * h)
            var middle: ByteBuffer? = null
            var handle = 0L
            val seen = FloatArray(4)
            try {
                reader.seek(from)
                while (true) {
                    coroutineContext.ensureActive()
                    val t = reader.read(frame)
                    if (t < 0 || t > to) break
                    if (t < now - 8_000) {
                        val keep = if (before.size >= room) before.removeFirst().second else ByteBuffer.allocateDirect(w * h)
                        NativeMotion.small(frame, reader.width, reader.height, keep, w, h)
                        before += t to keep
                    } else {
                        NativeMotion.small(frame, reader.width, reader.height, small, w, h)
                        if (middle == null) {
                            middle = small
                            small = ByteBuffer.allocateDirect(w * h)
                            handle = NativeMotion.followNew(middle, w, h, first.x, first.y, first.w, first.h)
                            found += t to floatArrayOf(first.x, first.y, first.w, first.h)
                        } else if (NativeMotion.followNext(handle, small, seen) > 0.4f) found += t to seen.copyOf()
                    }
                    onProgress(0.85f * (t - from) / max(1, to - from))
                }
                val m = middle ?: throw IOException("That moment couldn't be read.")
                if (before.isNotEmpty()) {
                    NativeMotion.followFree(handle)
                    handle = NativeMotion.followNew(m, w, h, first.x, first.y, first.w, first.h)
                    before.reversed().forEachIndexed { i, (t, g) ->
                        coroutineContext.ensureActive()
                        if (NativeMotion.followNext(handle, g, seen) > 0.4f) found += t to seen.copyOf()
                        onProgress(0.85f + 0.15f * i / before.size)
                    }
                }
            } finally { if (handle != 0L) NativeMotion.followFree(handle) }
        }
        return found.sortedBy { it.first }
    }

    /** Turns a box between how a video is stored and how it's shown. */
    fun turn(b: CoverKey, rotation: Int, back: Boolean): CoverKey = when (if (back) (360 - rotation) % 360 else rotation) {
        90 -> CoverKey(b.atMs, 1 - b.y, b.x, b.h, b.w)
        180 -> CoverKey(b.atMs, 1 - b.x, 1 - b.y, b.w, b.h)
        270 -> CoverKey(b.atMs, b.y, 1 - b.x, b.h, b.w)
        else -> b
    }

    /** Evens out tiny errors, then keeps about fifteen positions a second, which is plenty once they're joined up. */
    fun calm(path: List<CoverKey>): List<CoverKey> {
        val k = floatArrayOf(1f, 3f, 4f, 3f, 1f)
        val smooth = path.mapIndexed { i, c ->
            var n = 0f; var x = 0f; var y = 0f; var w = 0f; var h = 0f
            val reach = minOf(2, i, path.lastIndex - i)
            for (d in -reach..reach) { val q = path[i + d]; val g = k[d + 2]; n += g; x += q.x * g; y += q.y * g; w += q.w * g; h += q.h * g }
            CoverKey(c.atMs, x / n, y / n, w / n, h / n)
        }
        val out = ArrayList<CoverKey>()
        for ((i, c) in smooth.withIndex()) if (out.isEmpty() || c.atMs - out.last().atMs >= 66 || i == smooth.lastIndex) out += c
        return out
    }

    /** Makes [layer] move along [path], keeping its place relative to what's being followed. */
    fun attach(layer: Layer, path: List<CoverKey>, atMs: Long, scale: Boolean): Layer {
        val ref = path.minByOrNull { kotlin.math.abs(it.atMs - atMs) } ?: return layer
        if (layer.kind == LayerKind.COVER) {
            val c = layer.coverAt(atMs)
            return layer.copy(keys = path.map { CoverKey(it.atMs, c.x + it.x - ref.x, c.y + it.y - ref.y, c.w * (if (scale) it.w / ref.w else 1f), c.h * (if (scale) it.h / ref.h else 1f)) })
        }
        val l = layer.at(atMs)
        return layer.copy(tracked = true, poses = path.map {
            val k = if (scale) it.w / ref.w else 1f
            Pose(it.atMs, it.x + (l.x - ref.x) * k, it.y + (l.y - ref.y) * k, l.size * k, l.rotation, l.opacity)
        })
    }
}
