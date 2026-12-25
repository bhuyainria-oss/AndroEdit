package com.androedit.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.androedit.model.Clip
import com.androedit.model.Project
import com.androedit.model.Sound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

class UnreadableMediaException(message: String) : Exception(message)

data class VideoInfo(
    /** Size as shown, after the rotation flag is applied. */
    val width: Int,
    val height: Int,
    val rotation: Int,
    val durationMs: Long,
    val hasAudio: Boolean,
    val isHdr: Boolean,
    val bitrate: Int,
    val frameRate: Float,
    /** The kind of video inside, such as video/avc. */
    val mime: String = "",
)

object MediaProbe {
    fun isImage(context: Context, uri: Uri) = context.contentResolver.getType(uri)?.startsWith("image/") == true ||
        listOf(".jpg", ".jpeg", ".png", ".webp", ".heic").any { uri.toString().lowercase().endsWith(it) }

    /** Keeps access to a picked file after the app restarts, where the provider allows it. */
    fun keepAccess(context: Context, uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun name(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0) ?: "File"
            }
        }
        return uri.lastPathSegment ?: "File"
    }

    /** Keeps a copy of a small file the user picked, and returns where it is. */
    fun copyIn(context: Context, uri: Uri, prefix: String, extension: String): String {
        val out = java.io.File(java.io.File(context.filesDir, "clips").apply { mkdirs() }, "${prefix}_${com.androedit.model.newId()}$extension")
        (context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("That file couldn't be opened.")).use { i -> out.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(out).toString()
    }

    fun video(context: Context, uri: Uri): VideoInfo {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            fun int(key: Int) = r.extractMetadata(key)?.toIntOrNull() ?: 0
            val w = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            if (w <= 0 || h <= 0 || ms <= 0) throw UnreadableMediaException("This file has no video that Android can read.")
            val rot = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            var hdr = false
            var fps = 30f
            var mime = ""
            val x = MediaExtractor()
            try {
                x.setDataSource(context, uri, null)
                for (i in 0 until x.trackCount) {
                    val f = x.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") != true) continue
                    mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (f.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                        val t = f.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
                        hdr = t == MediaFormat.COLOR_TRANSFER_HLG || t == MediaFormat.COLOR_TRANSFER_ST2084
                    }
                    if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) fps = f.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                }
            } finally { x.release() }
            // Counting frames is more reliable than the rate some cameras write.
            val counted = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
            if (counted > 10) fps = counted * 1000f / ms
            val side = rot % 180 != 0
            return VideoInfo(
                if (side) h else w, if (side) w else h, rot, ms,
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                hdr, int(MediaMetadataRetriever.METADATA_KEY_BITRATE), fps.coerceIn(1f, 240f), mime,
            )
        } catch (e: UnreadableMediaException) {
            throw e
        } catch (e: Exception) {
            throw UnreadableMediaException("Android couldn't open this video.")
        } finally { runCatching { r.release() } }
    }

    suspend fun clip(context: Context, uri: Uri): Clip = withContext(Dispatchers.IO) {
        keepAccess(context, uri)
        if (isImage(context, uri)) {
            val b = loadBitmap(context, uri, 512)
            // Only the shape matters here; the size is scaled up to a typical photo.
            val k = 2048f / max(b.width, b.height)
            Clip(
                uri = uri.toString(), isImage = true, sourceMs = Project.MAX_PHOTO_MS,
                width = (b.width * k).toInt(), height = (b.height * k).toInt(), endMs = Project.DEFAULT_PHOTO_MS,
            )
        } else {
            val v = video(context, uri)
            Clip(uri = uri.toString(), sourceMs = v.durationMs, width = v.width, height = v.height, hasAudio = v.hasAudio, fps = v.frameRate)
        }
    }

    suspend fun overlay(context: Context, uri: Uri, fromMs: Long, roomMs: Long): com.androedit.model.Layer {
        val c = clip(context, uri)
        return com.androedit.model.Layer(
            kind = com.androedit.model.LayerKind.VIDEO, startMs = fromMs, endMs = fromMs + minOf(roomMs, c.sourceMs), uri = c.uri, sourceMs = c.sourceMs,
            shape = c.width.toFloat() / c.height, size = 0.45f, x = 0.7f, y = 0.3f, corner = 0.08f, volume = if (c.hasAudio) 1f else 0f, shadow = false,
        )
    }

    suspend fun sound(context: Context, uri: Uri, atMs: Long, voice: Boolean = false): Sound = withContext(Dispatchers.IO) {
        keepAccess(context, uri)
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            if (ms <= 0) throw UnreadableMediaException("This file has no sound that Android can read.")
            val title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            Sound(uri = uri.toString(), name = if (voice) "Voice-over" else title ?: name(context, uri), sourceMs = ms, atMs = atMs, isVoice = voice)
        } catch (e: UnreadableMediaException) {
            throw e
        } catch (e: Exception) {
            throw UnreadableMediaException("Android couldn't open this sound.")
        } finally { runCatching { r.release() } }
    }

    fun loadBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.isMutableRequired = true
            val k = maxSide.toFloat() / max(info.size.width, info.size.height)
            if (k < 1f) d.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
        }

    fun frame(context: Context, uri: Uri, ms: Long, exact: Boolean = true, maxSide: Int = 0): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val option = if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            val f = r.getFrameAtTime(ms * 1000, option) ?: r.getFrameAtTime(ms * 1000)
            if (f == null || maxSide == 0 || max(f.width, f.height) <= maxSide) f
            else {
                val k = maxSide.toFloat() / max(f.width, f.height)
                Bitmap.createScaledBitmap(f, max(1, (f.width * k).toInt()), max(1, (f.height * k).toInt()), true)
            }
        } catch (e: Exception) { null } finally { runCatching { r.release() } }
    }
}
