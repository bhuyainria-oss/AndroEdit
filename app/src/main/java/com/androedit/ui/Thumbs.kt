package com.androedit.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.androedit.media.MediaProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Small frames for the timeline and lists, shared across screens. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val pictures = Semaphore(3)
    private val videos = Semaphore(2)

    fun cached(uri: String, ms: Long): Bitmap? = cache.get("$uri@$ms")

    suspend fun load(context: Context, uri: String, ms: Long, isImage: Boolean): Bitmap? {
        cached(uri, ms)?.let { return it }
        return withContext(Dispatchers.IO) {
            val made = if (isImage) pictures.withPermit { cached(uri, ms) ?: runCatching { MediaProbe.loadBitmap(context, Uri.parse(uri), 240) }.getOrNull() } else com.androedit.media.FilmFrames.get(context, uri, ms) ?: frame(context, uri, ms)
            made?.also { cache.put("$uri@$ms", it) }
        }
    }

    private suspend fun frame(context: Context, uri: String, ms: Long): Bitmap? = videos.withPermit {
        val r = MediaMetadataRetriever()
        try {
            runCatching { r.setDataSource(context, Uri.parse(uri)); r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240) }.getOrNull()
        } finally { runCatching { r.release() } }
    }
}
