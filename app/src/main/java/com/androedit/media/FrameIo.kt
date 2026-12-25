package com.androedit.media

import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

private const val WAIT_US = 10_000L
private const val STALL_MS = 20_000L

/** Some phone codecs stop responding instead of reporting an error. This turns that into a failure we can show. */
private class StallGuard(private val message: String) {
    private var last = System.nanoTime()
    fun progress() { last = System.nanoTime() }
    fun check() { if ((System.nanoTime() - last) / 1_000_000 > STALL_MS) throw IOException(message) }
}

private fun Image.copy(packed: ByteBuffer, w: Int, h: Int, x: Int, y: Int, toPacked: Boolean) = NativeFill.copyPlanes(
    packed, w, h, planes[0].buffer, planes[0].rowStride, planes[1].buffer, planes[2].buffer,
    planes[1].rowStride, planes[1].pixelStride, x, y, toPacked,
)

/** Decodes a video into packed I420 frames, in display order, without applying the rotation flag. */
class FrameReader(context: Context, uri: Uri) : Closeable {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false
    private var skipBeforeUs = Long.MIN_VALUE
    val format: MediaFormat
    val width: Int
    val height: Int

    /** Known once the first frame has been read. */
    var outputFormat: MediaFormat? = null
        private set

    init {
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: throw IOException("This file has no video.")
            extractor.selectTrack(track)
            format = extractor.getTrackFormat(track)
            width = format.getInteger(MediaFormat.KEY_WIDTH) and 1.inv()
            height = format.getInteger(MediaFormat.KEY_HEIGHT) and 1.inv()
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            // Frames are copied out at their stored orientation.
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
            } catch (e: Exception) {
                codec.release()
                throw IOException("This phone can't decode this video.", e)
            }
        } catch (e: Throwable) {
            extractor.release()
            throw e
        }
    }

    val frameBytes get() = width * height * 3 / 2

    /** The next frame's time in microseconds, or -1 at the end. */
    fun read(into: ByteBuffer): Long {
        val guard = StallGuard("This phone's video decoder stopped responding.")
        while (!outputDone) {
            guard.check()
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(0)
                if (i >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                        guard.progress()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, WAIT_US)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outputFormat = codec.outputFormat
            if (o < 0) continue
            guard.progress()
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            if (info.size == 0 || info.presentationTimeUs < skipBeforeUs) {
                codec.releaseOutputBuffer(o, false)
                continue
            }
            val image = codec.getOutputImage(o)
            if (image == null) {
                codec.releaseOutputBuffer(o, false)
                throw IOException("This phone's decoder doesn't give access to frames.")
            }
            try {
                image.copy(into, width, height, image.cropRect.left, image.cropRect.top, toPacked = true)
            } finally {
                image.close()
                codec.releaseOutputBuffer(o, false)
            }
            return info.presentationTimeUs
        }
        return -1
    }

    /** Continues from the first frame at or after [us]. */
    fun seek(us: Long) {
        extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        // A restart, not a flush: some decoders lose the stream's setup data or stall after flush().
        codec.stop()
        codec.configure(format, null, null, 0)
        codec.start()
        inputDone = false
        outputDone = false
        skipBeforeUs = us
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
    }
}

/** Encodes packed I420 frames, to H.264 unless told otherwise, and, optionally, copies the sound across from the original. */
class FrameWriter(
    private val context: Context,
    out: File,
    private val width: Int,
    private val height: Int,
    rotation: Int,
    bitrate: Int,
    frameRate: Float,
    colour: MediaFormat?,
    private val soundFrom: Uri?,
    /** The part of [soundFrom] to copy, in microseconds. */
    private val soundPart: LongRange = 0..Long.MAX_VALUE,
    private val mime: String = MediaFormat.MIMETYPE_VIDEO_AVC,
) : Closeable {
    private val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var videoTrack = -1
    private var audioTrack = -1
    private var sound: MediaExtractor? = null
    private var started = false

    init {
        muxer.setOrientationHint(rotation)
        val f = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate.toInt().coerceAtLeast(1))
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            for (k in listOf(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_RANGE, MediaFormat.KEY_COLOR_TRANSFER)) {
                if (colour?.containsKey(k) == true && colour.getInteger(k) > 0) setInteger(k, colour.getInteger(k))
            }
        }
        codec = open(f) ?: run {
            muxer.release()
            throw IOException("This phone can't encode video at this size.")
        }
        codec.start()
    }

    private fun open(f: MediaFormat): MediaCodec? {
        val names = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && !it.isAlias && it.supportedTypes.any { t -> t.equals(mime, true) } }
            .sortedBy { !it.isHardwareAccelerated }
            .map { it.name }
        for (name in names) {
            val c = runCatching { MediaCodec.createByCodecName(name) }.getOrNull() ?: continue
            try {
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return c
            } catch (e: Exception) { c.release() }
        }
        return null
    }

    fun write(frame: ByteBuffer, timeUs: Long) {
        val guard = StallGuard(ENCODER_STALL)
        while (true) {
            guard.check()
            val i = codec.dequeueInputBuffer(WAIT_US)
            if (i >= 0) {
                val image = codec.getInputImage(i) ?: throw IOException("This phone's encoder doesn't accept frames.")
                image.copy(frame, width, height, image.cropRect.left, image.cropRect.top, toPacked = false)
                codec.queueInputBuffer(i, 0, width * height * 3 / 2, timeUs, 0)
                drain(false)
                return
            }
            drain(false)
        }
    }

    private fun drain(untilEnd: Boolean) {
        val guard = StallGuard(ENCODER_STALL)
        while (true) {
            guard.check()
            val o = codec.dequeueOutputBuffer(info, if (untilEnd) WAIT_US else 0)
            when {
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEnd) return
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    videoTrack = muxer.addTrack(codec.outputFormat)
                    soundFrom?.let(::openSound)
                    muxer.start()
                    started = true
                }
                o >= 0 -> {
                    guard.progress()
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (info.size > 0 && !config) muxer.writeSampleData(videoTrack, codec.getOutputBuffer(o)!!, info)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private fun openSound(uri: Uri) {
        val x = MediaExtractor()
        try {
            x.setDataSource(context, uri, null)
            val t = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            if (t == null) { x.release(); return }
            x.selectTrack(t)
            if (soundPart.first > 0) x.seekTo(soundPart.first, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            audioTrack = muxer.addTrack(x.getTrackFormat(t))
            sound = x
        } catch (e: Exception) { x.release() }
    }

    /** True when the original had sound that could not be carried over. */
    val lostSound get() = soundFrom != null && sound == null

    fun finish() {
        val guard = StallGuard(ENCODER_STALL)
        while (true) {
            guard.check()
            val i = codec.dequeueInputBuffer(WAIT_US)
            if (i >= 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
            drain(false)
        }
        drain(true)
        sound?.let { x ->
            var buffer = ByteBuffer.allocateDirect(256 * 1024)
            val a = MediaCodec.BufferInfo()
            while (true) {
                if (x.sampleSize > buffer.capacity()) buffer = ByteBuffer.allocateDirect(x.sampleSize.toInt())
                val n = x.readSampleData(buffer, 0)
                if (n < 0) break
                // Encoders often start a few milliseconds before zero. Those samples are silence and are left out.
                val at = x.sampleTime - soundPart.first
                if (x.sampleTime > soundPart.last) break
                if (at >= 0) {
                    a.set(0, n, at, if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(audioTrack, buffer, a)
                }
                x.advance()
            }
        }
        if (started) muxer.stop()
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
        sound?.release()
        runCatching { muxer.release() }
    }

    private companion object { const val ENCODER_STALL = "This phone's video encoder stopped responding." }
}
