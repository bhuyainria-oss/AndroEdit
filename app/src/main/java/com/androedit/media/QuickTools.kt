package com.androedit.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.androedit.model.Clip
import com.androedit.model.CoverKey
import com.androedit.model.Layer
import com.androedit.model.LayerKind
import com.androedit.model.Project
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Single-purpose jobs that do not need the editor. */
object QuickTools {
    private fun clipped(uri: Uri, fromMs: Long, toMs: Long) = MediaItem.Builder().setUri(uri).setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(fromMs).setEndPositionMs(toMs).build(),
    ).build()

    private fun single(item: EditedMediaItem, audioOnly: Boolean = false) = Composition.Builder(
        if (audioOnly) EditedMediaItemSequence.withAudioFrom(listOf(item)) else EditedMediaItemSequence.withAudioAndVideoFrom(listOf(item)),
    )

    /** Trims without re-encoding, apart from the few frames around the start. */
    suspend fun trim(context: Context, uri: Uri, fromMs: Long, toMs: Long, hasAudio: Boolean, onProgress: (Float) -> Unit): File {
        val out = Exporter.tempFile(context, "mp4")
        val item = EditedMediaItem.Builder(clipped(uri, fromMs, toMs)).build()
        val c = Composition.Builder(if (hasAudio) EditedMediaItemSequence.withAudioAndVideoFrom(listOf(item)) else EditedMediaItemSequence.withVideoFrom(listOf(item))).build()
        Exporter.run(context, c, out, null, onProgress = onProgress) { experimentalSetTrimOptimizationEnabled(true) }
        return out
    }

    suspend fun compress(context: Context, uri: Uri, shortSide: Int, bitrate: Int, onProgress: (Float) -> Unit): File {
        val info = withContext(Dispatchers.IO) { MediaProbe.video(context, uri) }
        val target = min(shortSide, min(info.width, info.height)) and 1.inv()
        val out = Exporter.tempFile(context, "mp4")
        val item = EditedMediaItem.Builder(MediaItem.fromUri(uri)).setRemoveAudio(!info.hasAudio)
            .setEffects(Effects(emptyList(), listOf(Presentation.createForShortSide(target)))).build()
        val c = single(item).setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL).build()
        Exporter.run(context, c, out, bitrate, onProgress = onProgress)
        return out
    }

    suspend fun extractSound(context: Context, uri: Uri, fromMs: Long, toMs: Long, onProgress: (Float) -> Unit): File {
        val out = Exporter.tempFile(context, "m4a")
        val item = EditedMediaItem.Builder(clipped(uri, fromMs, toMs)).setRemoveVideo(true).build()
        Exporter.run(context, single(item, audioOnly = true).build(), out, 128_000, onProgress = onProgress)
        return out
    }

    suspend fun gif(context: Context, uri: Uri, fromMs: Long, toMs: Long, width: Int, fps: Int, onProgress: (Float) -> Unit): File = withContext(Dispatchers.Default) {
        val step = 1000L / fps
        val count = max(1, ((toMs - fromMs) / step).toInt())
        val info = MediaProbe.video(context, uri)
        val w = min(width, info.width) and 1.inv()
        val h = max(2, (w.toLong() * info.height / info.width).toInt())
        fun grab(i: Int): IntArray? {
            val f = MediaProbe.frame(context, uri, fromMs + i * step) ?: return null
            val s = Bitmap.createScaledBitmap(f, w, h, true)
            return IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }
        }
        val out = Exporter.tempFile(context, "gif")
        try {
            out.outputStream().buffered().use { o ->
                val g = GifEncoder(o, w, h)
                val samples = (0 until 5).mapNotNull { grab(it * (count - 1) / 4) }
                if (samples.isEmpty()) throw IOException("No frames could be read from this video.")
                g.start(samples)
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    grab(i)?.let { g.frame(it, step.toInt()) }
                    onProgress((i + 1f) / count)
                }
                g.finish()
            }
            out
        } catch (e: Throwable) { out.delete(); throw e }
    }

    suspend fun saveBitmap(context: Context, bitmap: Bitmap, prefix: String, kind: PhotoFile = PhotoFile.JPEG): Uri {
        val f = Exporter.tempFile(context, kind.ending)
        withContext(Dispatchers.IO) {
            val format = when (kind) { PhotoFile.JPEG -> Bitmap.CompressFormat.JPEG; PhotoFile.PNG -> Bitmap.CompressFormat.PNG; PhotoFile.WEBP -> if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP }
            f.outputStream().use { bitmap.compress(format, if (kind == PhotoFile.WEBP) 92 else 95, it) }
        }
        return Gallery.save(context, f, Gallery.Kind.IMAGE, prefix)
    }

    /** Loudness from 0 to 1 at even steps through a file, for drawing waveforms. */
    suspend fun peaks(context: Context, uri: Uri, count: Int): FloatArray = withContext(Dispatchers.Default) {
        val peaks = FloatArray(count)
        val x = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            x.setDataSource(context, uri, null)
            val t = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: return@withContext peaks
            x.selectTrack(t)
            val f = x.getTrackFormat(t)
            val total = max(1L, if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 1L)
            val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(f, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var fed = false
            while (true) {
                coroutineContext.ensureActive()
                if (!fed) {
                    val i = c.dequeueInputBuffer(0)
                    if (i >= 0) {
                        val n = x.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { c.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5_000)
                if (o < 0) continue
                if (info.size > 1) {
                    val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                    var top = 0
                    for (i in 0 until b.remaining() step 16) top = max(top, abs(b.get(i).toInt()))
                    val slot = (info.presentationTimeUs * count / total).toInt().coerceIn(0, count - 1)
                    peaks[slot] = max(peaks[slot], top / 32768f)
                }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            for (i in 1 until count) if (peaks[i] == 0f) peaks[i] = peaks[i - 1] * 0.9f
            peaks
        } catch (e: IOException) {
            peaks
        } catch (e: IllegalStateException) {
            peaks
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            x.release()
        }
    }

    // ---- Faces ----------------------------------------------------------------------------

    /** Finds faces in every clip and returns covers that follow them. */
    suspend fun coverFaces(context: Context, project: Project, onProgress: (Float) -> Unit): List<Layer> = withContext(Dispatchers.Default) {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(0.06f).build(),
        )
        val found = mutableListOf<Layer>()
        val total = max(1L, project.durationMs)
        try {
            project.clips.forEachIndexed { index, clip ->
                val start = project.clipStart(index)
                val seen = mutableListOf<Pair<Long, List<CoverKey>>>()
                val step = if (clip.isImage) clip.durationMs else 160L
                var at = 0L
                while (at < clip.durationMs) {
                    coroutineContext.ensureActive()
                    val uri = Uri.parse(clip.uri)
                    val picture = if (clip.isImage) MediaProbe.loadBitmap(context, uri, 960)
                    else MediaProbe.frame(context, uri, clip.sourceAt(at), maxSide = 960)
                    if (picture != null) {
                        val faces = Tasks.await(detector.process(InputImage.fromBitmap(picture, 0)))
                        seen += at to faces.map { f ->
                            val b = f.boundingBox
                            ClipGeometry.toCanvas(
                                clip, project, b.exactCenterX() / picture.width, b.exactCenterY() / picture.height,
                                b.width() * 1.25f / picture.width, b.height() * 1.35f / picture.height, start + at, at,
                            )
                        }
                    }
                    at += step
                    onProgress(((start + at).toFloat() / total).coerceIn(0f, 1f))
                }
                found += FaceTracks.link(seen, start, start + clip.durationMs, step)
            }
        } finally { detector.close() }
        found
    }
}

/** Removes the background of still pictures. */
object PictureCutout {
    /** Blocks, so call it from a worker thread. */
    fun apply(picture: Bitmap, cutout: com.androedit.model.Cutout): Bitmap {
        val w = picture.width
        val h = picture.height
        val px = IntArray(w * h)
        val source = if (picture.config == Bitmap.Config.ARGB_8888) picture else picture.copy(Bitmap.Config.ARGB_8888, false)
        source.getPixels(px, 0, w, 0, 0, w, h)
        if (cutout.mode == com.androedit.model.KeyMode.PERSON) people(source, px) else screen(px, cutout)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun people(picture: Bitmap, px: IntArray) {
        val keep = PhotoEngine.mask(picture)
        for (i in px.indices) fade(px, i, (keep[i].toInt() and 255) / 255f)
    }

    /** How sure the model is that each pixel shows a person, from 0 to 255. */
    fun sure(picture: Bitmap): ByteArray {
        val s = com.google.mlkit.vision.segmentation.Segmentation.getClient(
            com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions.Builder().setDetectorMode(com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build(),
        )
        try {
            val m = Tasks.await(s.process(InputImage.fromBitmap(picture, 0)))
            val v = m.buffer.order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
            val w = picture.width
            val h = picture.height
            return ByteArray(w * h) { i -> (v.get(i / w * m.height / h * m.width + i % w * m.width / w) * 255).toInt().coerceIn(0, 255).toByte() }
        } finally { s.close() }
    }

    /** The same colour distance the GPU uses for video. */
    fun screen(px: IntArray, cutout: com.androedit.model.Cutout) {
        fun cb(r: Float, g: Float, b: Float) = -0.1146f * r - 0.3854f * g + 0.5f * b
        fun cr(r: Float, g: Float, b: Float) = 0.5f * r - 0.4542f * g - 0.0458f * b
        val k = rgb(cutout.color)
        val kb = cb(k[0], k[1], k[2])
        val kr = cr(k[0], k[1], k[2])
        val near = 0.06f + cutout.reach * 0.3f
        val band = 0.02f + cutout.softness * 0.2f
        for (i in px.indices) {
            val r = (px[i] shr 16 and 255) / 255f
            val g = (px[i] shr 8 and 255) / 255f
            val b = (px[i] and 255) / 255f
            val t = ((kotlin.math.hypot(cb(r, g, b) - kb, cr(r, g, b) - kr) - near) / band).coerceIn(0f, 1f)
            fade(px, i, t * t * (3 - 2 * t))
        }
    }

    private fun fade(px: IntArray, i: Int, keep: Float) { px[i] = (px[i] and 0xFFFFFF) or (((px[i] ushr 24) * keep).toInt() shl 24) }
}

/** Maps positions in a source frame to positions on the project canvas. */
object ClipGeometry {
    /** [intoMs] is the time within the clip, for its keyframes. */
    fun toCanvas(clip: Clip, project: Project, cx: Float, cy: Float, w: Float, h: Float, atMs: Long, intoMs: Long = 0): CoverKey {
        var x = (cx - clip.crop.left) / clip.crop.width
        var y = (cy - clip.crop.top) / clip.crop.height
        var bw = w / clip.crop.width
        var bh = h / clip.crop.height
        if (clip.flipH) x = 1 - x
        if (clip.flipV) y = 1 - y
        when (clip.rotation) {
            90 -> { val t = x; x = 1 - y; y = t }
            180 -> { x = 1 - x; y = 1 - y }
            270 -> { val t = x; x = y; y = 1 - t }
        }
        if (clip.rotation % 180 != 0) { val t = bw; bw = bh; bh = t }
        val (fx, fy) = fit(clip, project)
        val p = clip.poseAt(intoMs)
        val a = Math.toRadians(p.rotation.toDouble())
        val dx = (x - 0.5f) * fx * project.aspect
        val dy = (y - 0.5f) * fy
        val rx = (dx * kotlin.math.cos(a) - dy * kotlin.math.sin(a)).toFloat() * p.size
        val ry = (dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)).toFloat() * p.size
        return CoverKey(atMs, p.x + rx / project.aspect, p.y + ry, bw * fx * p.size, bh * fy * p.size)
    }

    private fun fit(clip: Clip, project: Project): Pair<Float, Float> {
        val shape = clip.shownWidth.toFloat() / max(1, clip.shownHeight)
        val canvas = project.aspect
        val fill = project.backdrop == com.androedit.model.Backdrop.FILL
        return (if (fill) max(1f, shape / canvas) else min(1f, shape / canvas)) to (if (fill) max(1f, canvas / shape) else min(1f, canvas / shape))
    }

    /** From a place on the canvas back to the clip's own picture. */
    fun toSource(clip: Clip, project: Project, k: CoverKey, intoMs: Long): CoverKey {
        val (fx, fy) = fit(clip, project)
        val p = clip.poseAt(intoMs)
        val a = Math.toRadians(-p.rotation.toDouble())
        val dx = (k.x - p.x) * project.aspect
        val dy = k.y - p.y
        var x = ((dx * kotlin.math.cos(a) - dy * kotlin.math.sin(a)) / p.size / project.aspect / fx + 0.5).toFloat()
        var y = ((dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)) / p.size / fy + 0.5).toFloat()
        var w = k.w / p.size / fx
        var h = k.h / p.size / fy
        if (clip.rotation % 180 != 0) { val t = w; w = h; h = t }
        when (clip.rotation) {
            90 -> { val t = x; x = y; y = 1 - t }
            180 -> { x = 1 - x; y = 1 - y }
            270 -> { val t = x; x = 1 - y; y = t }
        }
        if (clip.flipH) x = 1 - x
        if (clip.flipV) y = 1 - y
        return CoverKey(k.atMs, clip.crop.left + x * clip.crop.width, clip.crop.top + y * clip.crop.height, w * clip.crop.width, h * clip.crop.height)
    }
}

/** Joins per-frame detections into one moving cover per face. */
object FaceTracks {
    fun link(seen: List<Pair<Long, List<CoverKey>>>, startMs: Long, endMs: Long, stepMs: Long): List<Layer> {
        class Track(val keys: MutableList<CoverKey>)
        val open = mutableListOf<Track>()
        val closed = mutableListOf<Track>()
        for ((_, faces) in seen) {
            val left = faces.toMutableList()
            val now = faces.firstOrNull()?.atMs
            for (t in open.sortedByDescending { it.keys.size }) {
                val last = t.keys.last()
                val match = left.minByOrNull { abs(it.x - last.x) + abs(it.y - last.y) } ?: continue
                if (abs(match.x - last.x) < last.w * 0.9f && abs(match.y - last.y) < last.h * 0.9f) { t.keys += match; left.remove(match) }
            }
            left.forEach { open += Track(mutableListOf(it)) }
            if (now != null) {
                // Detection flickers, so a track stays open for a while after its last sighting.
                val stale = open.filter { now - it.keys.last().atMs > 900 }
                open.removeAll(stale)
                closed += stale
            }
        }
        return (closed + open).map { t ->
            Layer(
                kind = LayerKind.COVER, round = true, keys = t.keys.toList(),
                startMs = max(startMs, t.keys.first().atMs - stepMs), endMs = min(endMs, t.keys.last().atMs + stepMs * 2),
                x = t.keys.first().x, y = t.keys.first().y, coverW = t.keys.first().w, coverH = t.keys.first().h,
            )
        }
    }
}

enum class PhotoFile(val label: String, val ending: String, val about: String) {
    JPEG("JPG", "jpg", "Opens everywhere"), PNG("PNG", "png", "Exact, and keeps see-through parts. Larger files"), WEBP("WebP", "webp", "The smallest files")
}
