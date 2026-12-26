package com.androedit.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.androedit.model.Project
import com.androedit.model.onlyCuts
import com.androedit.model.originalSide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class Quality(val label: String, val factor: Float) { SMALL("Smaller file", 0.55f), BALANCED("Balanced", 1f), BEST("Best quality", 1.8f), MAXIMUM("Maximum", 3f) }

/** [shortSide] of 0 matches the originals, copying them where possible. [fps] of 0 keeps the clips' own frame rate. */
data class ExportOptions(val shortSide: Int = 1080, val quality: Quality = Quality.BALANCED, val hevc: Boolean = false, val fps: Int = 0)

object Exporter {
    // YouTube's recommended upload rates for H.264 at up to 30 frames a second: pixels to bits per second.
    private val RATES = listOf(230_400 to 1.0e6, 409_920 to 2.5e6, 921_600 to 5.0e6, 2_073_600 to 8.0e6, 3_686_400 to 16.0e6, 8_294_400 to 40.0e6)

    fun bitrate(w: Int, h: Int, fps: Float, o: ExportOptions): Int {
        val px = w.toDouble() * h
        val i = RATES.indexOfLast { it.first <= px }.coerceIn(0, RATES.lastIndex - 1)
        val (p0, r0) = RATES[i]
        val (p1, r1) = RATES[i + 1]
        val base = r0 * (px / p0).pow(ln(r1 / r0) / ln(p1.toDouble() / p0))
        // High frame rates get half as much again, as YouTube advises, with a smooth step between 30 and 48.
        val rate = 1 + 0.5 * ((fps - 30) / 18.0).coerceIn(0.0, 1.0)
        return (base * rate * o.quality.factor * if (o.hevc) 0.65 else 1.0).toInt().coerceIn(400_000, 120_000_000)
    }

    suspend fun project(context: Context, project: Project, options: ExportOptions, onProgress: (Float) -> Unit): File = export(context, project, options, onProgress).file

    /** [copied] when the original pictures were passed on as they are. */
    class Exported(val file: File, val copied: Boolean, val note: String?)

    /** What "Same as original" will do with a project. */
    class Forecast(val plan: Splice.Plan?, val width: Int, val height: Int, val fps: Int, val bitrate: Int, val hevc: Boolean, val losesHdr: Boolean) {
        val copied get() = plan != null
    }

    suspend fun forecast(context: Context, project: Project): Forecast = withContext(Dispatchers.IO) {
        val videos = project.clips.filter { !it.isImage }.map { it.uri }.distinct().mapNotNull { u -> runCatching { MediaProbe.video(context, Uri.parse(u)) }.getOrNull() }
        val plan = if (!project.onlyCuts) null else try {
            Splice.plan(context, project.clips.map { Splice.Part(Uri.parse(it.uri), it.startMs, it.endMs) }, sound = project.clips.any { it.hasAudio && it.volume > 0f })
        } catch (e: IOException) { Log.i("AndroEdit", "Not copied: ${e.message}"); null }
        val (w, h) = project.canvasSize(project.originalSide)
        val fps = project.fps
        val hevc = videos.isNotEmpty() && videos.all { it.mime == MimeTypes.VIDEO_H265 }
        // Each generation needs some headroom to look the same, and older formats need more bits than newer ones.
        val matched = videos.maxOfOrNull { v ->
            val same = w.toDouble() * h * fps / (v.width.toDouble() * v.height * v.frameRate.coerceIn(10f, 120f))
            v.bitrate * same.coerceIn(0.5, 4.0) * 1.3 * if (!hevc && v.mime != MimeTypes.VIDEO_H264) 1.7 else 1.0
        } ?: 0.0
        val rate = max(matched, bitrate(w, h, fps.toFloat(), ExportOptions(quality = Quality.BEST, hevc = hevc)).toDouble()).toInt().coerceAtMost(120_000_000)
        Forecast(plan, w, h, fps, rate, hevc, plan == null && videos.any { it.isHdr })
    }

    suspend fun export(context: Context, project: Project, options: ExportOptions, onProgress: (Float) -> Unit): Exported {
        require(project.clips.isNotEmpty()) { "Add a clip first." }
        val opened = MediaVault.open(context, project)
        if (opened.missing.isNotEmpty()) throw IOException("Some files in this project can't be found. Replace or delete what's marked \"File missing\", then export again.")
        val p = opened.project
        if (options.shortSide > 0) {
            val (w, h) = p.canvasSize(options.shortSide)
            val fps = if (options.fps == 0) p.fps else options.fps
            return checked(context, render(context, p, w, h, fps, bitrate(w, h, fps.toFloat(), options), options.hevc, onProgress), w, h)
        }
        val f = forecast(context, p)
        if (f.plan != null && options.fps == 0) {
            val out = tempFile(context, "mp4")
            try {
                Splice.copy(context, f.plan, out, onProgress)
                return Exported(out, true, f.plan.summary)
            } catch (e: CancellationException) { out.delete(); throw e
            } catch (e: Exception) { out.delete(); Log.w("AndroEdit", "Copying failed, so it is rebuilt", e); onProgress(0f) }
        }
        // Rebuilding with effects turns HDR into standard colour. A plain trim doesn't have to.
        val only = p.clips.singleOrNull()
        if (f.losesHdr && only != null && p.onlyCuts && options.fps == 0) try {
            return Exported(QuickTools.trim(context, Uri.parse(only.uri), only.startMs, only.endMs, only.hasAudio && only.volume > 0f, onProgress), false, null)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("AndroEdit", "HDR trim failed", e); onProgress(0f) }
        val fps = if (options.fps == 0) f.fps else options.fps
        return checked(context, render(context, p, f.width, f.height, fps, f.bitrate, f.hevc, onProgress), f.width, f.height)
    }

    /** An encoder may quietly settle for a smaller picture. That is worth saying. */
    private suspend fun checked(context: Context, file: File, w: Int, h: Int): Exported = withContext(Dispatchers.IO) {
        val got = runCatching { MediaProbe.video(context, Uri.fromFile(file)) }.getOrNull()
        val less = got != null && min(got.width, got.height) < min(w, h) - 16
        Exported(file, false, if (less) "This phone can't save at $w × $h, so the video is ${got!!.width} × ${got.height}." else null)
    }

    private suspend fun render(context: Context, project: Project, w: Int, h: Int, fps: Int, bitrate: Int, hevc: Boolean, onProgress: (Float) -> Unit): File {
        val out = tempFile(context, "mp4")
        val composition = withContext(Dispatchers.Default) { Compositor.build(context, project, w, h, forPreview = false, fps = fps) }
        run(context, composition, out, bitrate, hevc, onProgress)
        return out
    }

    /** Runs a Media3 export and deletes the partial file if it fails or is cancelled. */
    suspend fun run(
        context: Context, composition: Composition, out: File, bitrate: Int?, hevc: Boolean = false,
        onProgress: (Float) -> Unit, configure: Transformer.Builder.() -> Unit = {},
    ) = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<Unit>()
        val builder = Transformer.Builder(context).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.complete(Unit) }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                done.completeExceptionally(IOException(explain(exportException), exportException))
            }
        })
        if (bitrate != null) {
            builder.setVideoMimeType(if (hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context).setEnableFallback(true)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build()).build(),
                )
        }
        // Heavy effects can take a slow phone a while to prepare, and that isn't a failure.
        builder.setMaxDelayBetweenMuxerSamplesMs(90_000)
        builder.configure()
        val transformer = builder.build()
        try {
            transformer.start(composition, out.absolutePath)
            coroutineScope {
                val poll = launch {
                    val holder = ProgressHolder()
                    while (true) {
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        delay(150)
                    }
                }
                try { done.await() } finally { poll.cancel() }
            }
            onProgress(1f)
        } catch (e: Throwable) {
            runCatching { transformer.cancel() }
            out.delete()
            throw e
        }
    }

    private fun explain(e: ExportException) = when (e.errorCode) {
        ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "This phone can't decode one of the clips."
        ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ->
            "This phone can't encode at that size. Try a lower resolution."
        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION ->
            "One of the files was moved, deleted or can't be opened any more."
        else -> "The export stopped (${e.errorCodeName})."
    }

    fun tempFile(context: Context, extension: String): File {
        val dir = File(context.cacheDir, "work").apply { mkdirs() }
        return File.createTempFile("render", ".$extension", dir)
    }

    fun clearTemp(context: Context) { File(context.cacheDir, "work").listFiles()?.forEach { it.delete() } }
}

/** Moves finished work into the shared gallery. */
object Gallery {
    const val FOLDER = "AndroEdit"

    enum class Kind(val mime: String, val extension: String) { VIDEO("video/mp4", "mp4"), AUDIO("audio/mp4", "m4a"), IMAGE("image/jpeg", "jpg"), GIF("image/gif", "gif") }

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    suspend fun save(context: Context, file: File, kind: Kind, prefix: String = "AndroEdit"): Uri = withContext(Dispatchers.IO) {
        val external = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val (table, dir) = when (kind) {
            Kind.VIDEO -> MediaStore.Video.Media.getContentUri(external) to Environment.DIRECTORY_MOVIES
            Kind.AUDIO -> MediaStore.Audio.Media.getContentUri(external) to Environment.DIRECTORY_MUSIC
            else -> MediaStore.Images.Media.getContentUri(external) to Environment.DIRECTORY_PICTURES
        }
        val values = ContentValues().apply {
            // Photos come in a few formats, and the file's own ending says which.
            val other = if (kind == Kind.IMAGE && file.extension in setOf("png", "webp")) file.extension else null
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${prefix}_${stamp()}.${other ?: kind.extension}")
            put(MediaStore.MediaColumns.MIME_TYPE, other?.let { "image/$it" } ?: kind.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(table, values) ?: throw IOException("Android wouldn't create the file.")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Android wouldn't open the new file.")).use { o -> file.inputStream().use { it.copyTo(o) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
        file.delete()
        uri
    }

    data class Item(val uri: Uri, val name: String, val kind: Kind, val bytes: Long, val durationMs: Long, val addedAt: Long)

    /** Everything this app has saved, newest first. */
    suspend fun list(context: Context): List<Item> = withContext(Dispatchers.IO) {
        val external = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val found = mutableListOf<Item>()
        val tables = listOf(
            MediaStore.Video.Media.getContentUri(external) to Kind.VIDEO,
            MediaStore.Audio.Media.getContentUri(external) to Kind.AUDIO,
            MediaStore.Images.Media.getContentUri(external) to Kind.IMAGE,
        )
        for ((table, kind) in tables) {
            val timed = kind != Kind.IMAGE
            val columns = buildList {
                add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME)
                add(MediaStore.MediaColumns.SIZE); add(MediaStore.MediaColumns.DATE_ADDED); add(MediaStore.MediaColumns.MIME_TYPE)
                if (timed) add(MediaStore.MediaColumns.DURATION)
            }
            context.contentResolver.query(
                table, columns.toTypedArray(), "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%/$FOLDER/%"), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val k = if (c.getString(4) == "image/gif") Kind.GIF else kind
                    found += Item(
                        Uri.withAppendedPath(table, c.getLong(0).toString()), c.getString(1) ?: "File", k,
                        c.getLong(2), if (timed) c.getLong(5) else 0, c.getLong(3),
                    )
                }
            }
        }
        found.sortedByDescending { it.addedAt }
    }

    suspend fun rename(context: Context, item: Item, name: String) = withContext(Dispatchers.IO) {
        val clean = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), " ").ifEmpty { return@withContext }
        context.contentResolver.update(
            item.uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "$clean.${item.name.substringAfterLast('.', item.kind.extension)}") }, null, null,
        )
    }

    suspend fun delete(context: Context, item: Item) = withContext(Dispatchers.IO) { context.contentResolver.delete(item.uri, null, null) }
}
