package com.androedit.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cuts and joins videos by copying their compressed pictures, so nothing is lost.
 *
 * Most pictures in a video only store what changed since the one before, and a copy can only begin at a complete one. When a cut
 * falls in between, the few pictures up to the next complete one are encoded again in the same format, and the rest is copied.
 * The same goes for the last one to three pictures, when the ones they are built from lie beyond the cut.
 */
object Splice {
    class Part(val uri: Uri, val fromMs: Long, val toMs: Long)

    /** Times are in microseconds of the source. Pictures from [startUs] to [copyUs] and from [tailUs] to [endUs] are encoded again, the rest are copied. */
    internal class Piece(
        val uri: Uri, val startUs: Long, val copyUs: Long, val stopUs: Long, val tailUs: Long, val endUs: Long,
        val video: MediaFormat, val audio: MediaFormat?, val info: VideoInfo,
    ) {
        val headUs get() = min(copyUs, endUs) - startUs
        val rebuiltUs get() = headUs + if (copyUs < endUs) endUs - tailUs else 0
        val lengthUs get() = endUs - startUs
    }

    class Plan internal constructor(internal val pieces: List<Piece>) {
        val lengthMs get() = pieces.sumOf { it.lengthUs } / 1000
        val rebuiltMs get() = pieces.sumOf { it.rebuiltUs } / 1000
        /** What was or will be done, in plain words. */
        val summary get() = when {
            rebuiltMs < 1 -> "Copied exactly, with no quality loss."
            rebuiltMs * 2 < lengthMs -> "Copied, except for %.1f seconds at the cuts, rebuilt at very high quality.".format(max(0.1, rebuiltMs / 1000.0))
            else -> "This video can only be copied from a few places, so %.1f of %.1f seconds are rebuilt at very high quality.".format(rebuiltMs / 1000.0, lengthMs / 1000.0)
        }
        val bytes get() = pieces.sumOf { it.info.bitrate / 8L * (it.lengthUs / 1000) / 1000 }
    }

    private class Track(context: Context, uri: Uri, kind: String) : Closeable {
        val x = MediaExtractor()
        val format: MediaFormat?
        init {
            try {
                x.setDataSource(context, uri, null)
                val i = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(kind) == true }
                format = i?.let { x.selectTrack(it); x.getTrackFormat(it) }
            } catch (e: Throwable) { x.release(); throw e }
        }
        val isKey get() = x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
        override fun close() = x.release()
    }

    private fun MediaFormat.int(key: String) = if (containsKey(key)) getInteger(key) else 0
    private fun MediaFormat.bytes(key: String) = getByteBuffer(key)?.duplicate()?.let { b -> b.rewind(); ByteArray(b.remaining()).also { b.get(it) } } ?: ByteArray(0)
    /** What a decoder needs to know before the first picture. */
    private fun MediaFormat.setup() = bytes("csd-0") + bytes("csd-1")

    /** Works out how to copy [parts] into one video. Throws an [IOException] that says why when it can't be done. */
    suspend fun plan(context: Context, parts: List<Part>, sound: Boolean): Plan = withContext(Dispatchers.IO) {
        val known = HashMap<Uri, VideoInfo>()
        val pieces = parts.map { p ->
            coroutineContext.ensureActive()
            try { piece(context, p, known.getOrPut(p.uri) { MediaProbe.video(context, p.uri) }, sound) } catch (e: UnreadableMediaException) { throw IOException(e.message) }
        }
        if (pieces.isEmpty()) throw IOException("nothing to copy")
        val a = pieces[0]
        for (b in pieces.drop(1)) {
            val keys = listOf(MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_ROTATION, MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_RANGE)
            if (a.video.getString(MediaFormat.KEY_MIME) != b.video.getString(MediaFormat.KEY_MIME) || keys.any { a.video.int(it) != b.video.int(it) }) throw IOException("the videos have different formats")
            if (a.video.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_HEVC && a.video.int(MediaFormat.KEY_PROFILE) != b.video.int(MediaFormat.KEY_PROFILE)) throw IOException("the videos have different formats")
            if (abs(a.info.frameRate - b.info.frameRate) > 1.5f) throw IOException("the videos have different frame rates")
            if ((a.audio == null) != (b.audio == null)) throw IOException("only some of the videos have sound")
            if (a.audio != null && b.audio != null && (listOf(MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT).any { a.audio.int(it) != b.audio.int(it) } || !a.audio.setup().contentEquals(b.audio.setup())))
                throw IOException("the sound has different formats")
        }
        Plan(pieces)
    }

    private fun piece(context: Context, p: Part, info: VideoInfo, sound: Boolean): Piece = Track(context, p.uri, "video/").use { t ->
        val x = t.x
        val f = t.format ?: throw IOException("no video")
        val mime = f.getString(MediaFormat.KEY_MIME)
        val hevc = mime == MediaFormat.MIMETYPE_VIDEO_HEVC
        if (!hevc && mime != MediaFormat.MIMETYPE_VIDEO_AVC) throw IOException("$mime can't be copied")
        val frame = (1_000_000 / info.frameRate).toLong()
        val from = p.fromMs * 1000
        val to = if (p.toMs >= info.durationMs - 40) Long.MAX_VALUE else p.toMs * 1000
        x.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var copy = x.sampleTime
        if (copy < 0) throw IOException("the start can't be found")
        val start = if (p.fromMs == 0L || abs(copy - from) <= frame / 2) copy else {
            x.seekTo(from, MediaExtractor.SEEK_TO_NEXT_SYNC)
            while (x.sampleTime >= 0 && (x.sampleTime <= from || !t.isKey)) x.advance()
            copy = if (x.sampleTime < 0) Long.MAX_VALUE else x.sampleTime
            from
        }
        var end: Long
        var tail: Long
        if (copy >= min(to, info.durationMs * 1000)) {
            copy = Long.MAX_VALUE
            end = min(to, info.durationMs * 1000)
            tail = end
        } else {
            val b = ByteBuffer.allocateDirect(max(1, x.sampleSize.toInt()))
            if (!startsFresh(b, x.readSampleData(b, 0), hevc)) throw IOException("its pictures depend on earlier ones")
            // Pictures are stored in decoding order. The copy ends before the first one that belongs after the cut, so no gap is left.
            // A few that belong before the cut can still follow it.
            x.seekTo(min(to, info.durationMs * 1000), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            if (x.sampleTime < copy) x.seekTo(copy, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var last = -1L
            while (x.sampleTime in 0 until to) { last = max(last, x.sampleTime); if (!x.advance()) break }
            tail = if (last < 0) to else last + frame
            var after = 0
            while (x.sampleTime >= 0 && after++ < 24) { if (x.sampleTime < to) last = max(last, x.sampleTime); if (!x.advance()) break }
            end = max(tail, if (last < 0) to else last + frame)
        }
        if (end - start < frame) throw IOException("the part is too short")
        if (copy != start || tail < end) {
            val profile = f.int(MediaFormat.KEY_PROFILE)
            val deep = info.isHdr || if (hevc) profile > CodecProfileLevel.HEVCProfileMain else profile in listOf(CodecProfileLevel.AVCProfileHigh10, CodecProfileLevel.AVCProfileHigh422, CodecProfileLevel.AVCProfileHigh444)
            val uneven = f.int(MediaFormat.KEY_WIDTH) % 2 != 0 || f.int(MediaFormat.KEY_HEIGHT) % 2 != 0
            if (copy != start && deep) throw IOException("the start can't be matched in this colour depth")
            if (copy != start && uneven) throw IOException("the size is uneven")
            // Ending a frame or two early is better than giving up the copy.
            if (deep || uneven) end = tail
        }
        val audio = if (!sound) null else Track(context, p.uri, "audio/").use { it.format }
        if (audio != null && audio.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_AAC) throw IOException("this kind of sound can't be copied")
        Piece(p.uri, start, copy, to, tail, end, f, audio, info)
    }

    /** Whether a picture stands entirely on its own, and so does everything after it. */
    private fun startsFresh(b: ByteBuffer, size: Int, hevc: Boolean): Boolean {
        for (i in 0 until size - 3) {
            if (b.get(i).toInt() != 0 || b.get(i + 1).toInt() != 0 || b.get(i + 2).toInt() != 1) continue
            val kind = if (hevc) b.get(i + 3).toInt() shr 1 and 63 else b.get(i + 3).toInt() and 31
            if (hevc && kind < 32) return kind in 16..20
            if (!hevc && kind in 1..5) return kind == 5
        }
        return false
    }

    suspend fun copy(context: Context, plan: Plan, out: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val heads = HashMap<Piece, File>()
        val tails = HashMap<Piece, File>()
        val total = plan.pieces.sumOf { it.lengthUs + 12 * it.rebuiltUs }.toFloat()
        var done = 0L
        try {
            for (p in plan.pieces) {
                if (p.headUs > 0) encode(context, p, p.startUs, min(p.copyUs, p.endUs), Exporter.tempFile(context, "mp4").also { heads[p] = it }) { onProgress((done + 12 * it) / total) }
                if (p.copyUs < p.endUs && p.tailUs < p.endUs) encode(context, p, p.tailUs, min(p.endUs, p.stopUs), Exporter.tempFile(context, "mp4").also { tails[p] = it }) {}
                done += 12 * p.rebuiltUs
            }
            join(context, plan, heads, tails, out) { onProgress(((done + it) / total).coerceAtMost(1f)) }
            val got = MediaProbe.video(context, Uri.fromFile(out)).durationMs
            if (abs(got - plan.lengthMs) > 400) throw IOException("The copy is $got ms long instead of ${plan.lengthMs}.")
        } finally { (heads.values + tails.values).forEach { it.delete() } }
    }

    private suspend fun encode(context: Context, p: Piece, fromUs: Long, untilUs: Long, out: File, onProgress: (Long) -> Unit) {
        FrameReader(context, p.uri).use { r ->
            // Half a frame early, so that a rounded time doesn't skip one.
            r.seek(fromUs - if (fromUs == p.tailUs) (500_000 / p.info.frameRate).toLong() else 0)
            val frame = ByteBuffer.allocateDirect(r.frameBytes)
            var writer: FrameWriter? = null
            try {
                while (true) {
                    coroutineContext.ensureActive()
                    val t = r.read(frame)
                    if (t < 0 || t >= untilUs) break
                    val w = writer ?: FrameWriter(
                        context, out, r.width, r.height, 0, max(p.info.bitrate * 2L, Exporter.bitrate(r.width, r.height, p.info.frameRate, ExportOptions(quality = Quality.MAXIMUM)).toLong()).coerceAtMost(120_000_000).toInt(),
                        p.info.frameRate, r.outputFormat, null, mime = p.video.getString(MediaFormat.KEY_MIME)!!,
                    ).also { writer = it }
                    w.write(frame, max(0, t - fromUs))
                    onProgress(t - fromUs)
                }
                (writer ?: throw IOException("No pictures were found at the cut.")).finish()
            } finally { writer?.close() }
        }
    }

    private class Output(val muxer: MediaMuxer) {
        var buffer: ByteBuffer = ByteBuffer.allocateDirect(1 shl 20)
        val info = MediaCodec.BufferInfo()
        fun write(track: Int, x: MediaExtractor, timeUs: Long, before: ByteArray?) {
            val lead = before?.size ?: 0
            val need = x.sampleSize.toInt() + lead
            if (need > buffer.capacity()) buffer = ByteBuffer.allocateDirect(need * 3 / 2)
            buffer.clear()
            val n = x.readSampleData(buffer, lead)
            if (n < 0) return
            if (before != null) { buffer.clear(); buffer.duplicate().put(before) }
            info.set(0, n + lead, timeUs, if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            muxer.writeSampleData(track, buffer, info)
        }
    }

    private suspend fun join(context: Context, plan: Plan, heads: Map<Piece, File>, tails: Map<Piece, File>, out: File, onProgress: (Long) -> Unit) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val first = plan.pieces[0]
            muxer.setOrientationHint(first.info.rotation)
            val v = muxer.addTrack(first.video)
            val a = first.audio?.let(muxer::addTrack) ?: -1
            muxer.start()
            val o = Output(muxer)
            var active = first.video.setup()
            var base = 0L
            var heard = -1L
            for (p in plan.pieces) {
                (if (p.audio != null) Track(context, p.uri, "audio/") else null).use { sound ->
                    sound?.x?.seekTo(p.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    // The sound is written just ahead of the pictures it belongs to, so players needn't jump around in the file.
                    fun soundUpTo(us: Long) {
                        val x = sound?.x ?: return
                        while (x.sampleTime >= 0 && x.sampleTime < min(us, p.endUs)) {
                            val at = base + x.sampleTime - p.startUs
                            if (x.sampleTime >= p.startUs && at > heard) { o.write(a, x, at, null); heard = at }
                            if (!x.advance()) break
                        }
                    }
                    suspend fun pictures(x: MediaExtractor, setup: ByteArray, from: Long, until: Long, shift: Long) {
                        var opening = true
                        while (x.sampleTime >= 0 && x.sampleTime < until) {
                            coroutineContext.ensureActive()
                            // After a cut, pictures that lead up to a complete one refer to something that is gone.
                            if (x.sampleTime >= from) {
                                soundUpTo(x.sampleTime + shift)
                                o.write(v, x, base + x.sampleTime + shift - p.startUs, if (opening && !setup.contentEquals(active)) setup else null)
                                if (opening) active = setup
                                opening = false
                                onProgress(base + x.sampleTime + shift - p.startUs)
                            }
                            if (!x.advance()) break
                        }
                    }
                    heads[p]?.let { h -> Track(context, Uri.fromFile(h), "video/").use { t -> pictures(t.x, t.format!!.setup(), 0, Long.MAX_VALUE, p.startUs) } }
                    if (p.copyUs < p.endUs) Track(context, p.uri, "video/").use { t ->
                        t.x.seekTo(p.copyUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        pictures(t.x, p.video.setup(), p.copyUs, p.stopUs, 0)
                    }
                    tails[p]?.let { h -> Track(context, Uri.fromFile(h), "video/").use { t -> pictures(t.x, t.format!!.setup(), 0, Long.MAX_VALUE, p.tailUs) } }
                    soundUpTo(Long.MAX_VALUE)
                }
                base += p.lengthUs
            }
            muxer.stop()
        } finally { runCatching { muxer.release() } }
    }
}
