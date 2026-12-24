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
    private val cache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val gate = Semaphore(2)

    fun cached(uri: String, ms: Long): Bitmap? = cache.get("$uri@$ms")

    suspend fun load(context: Context, uri: String, ms: Long, isImage: Boolean): Bitmap? {
        cached(uri, ms)?.let { return it }
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                cached(uri, ms) ?: runCatching {
                    if (isImage) MediaProbe.loadBitmap(context, Uri.parse(uri), 240)
                    else {
                        val r = MediaMetadataRetriever()
                        try {
                            r.setDataSource(context, Uri.parse(uri))
                            r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)
                        } finally { r.release() }
                    }
                }.getOrNull()?.also { cache.put("$uri@$ms", it) }
            }
        }
    }
}
