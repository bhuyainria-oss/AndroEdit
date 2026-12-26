package com.androedit.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.androedit.media.MediaProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /** An open video. Opening one takes far longer than reading a frame, so it stays open while frames are being asked for. */
    private class Reader(val uri: String, val source: MediaMetadataRetriever) { val turn = Mutex(); var users = 0; var usedAt = 0L }
    private val readers = ArrayList<Reader>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sweeping = false

    fun cached(uri: String, ms: Long): Bitmap? = cache.get("$uri@$ms")

    suspend fun load(context: Context, uri: String, ms: Long, isImage: Boolean): Bitmap? {
        cached(uri, ms)?.let { return it }
        return withContext(Dispatchers.IO) {
            val made = if (isImage) pictures.withPermit { cached(uri, ms) ?: runCatching { MediaProbe.loadBitmap(context, Uri.parse(uri), 240) }.getOrNull() } else frame(context, uri, ms)
            made?.also { cache.put("$uri@$ms", it) }
        }
    }

    private suspend fun frame(context: Context, uri: String, ms: Long): Bitmap? {
        val r = synchronized(readers) {
            // Up to two for the same video, so that a filmstrip fills from two places at once.
            val same = readers.filter { it.uri == uri }
            same.firstOrNull { it.users == 0 } ?: same.takeIf { it.size >= 2 }?.minBy { it.users } ?: Reader(uri, MediaMetadataRetriever()).also { readers += it }
        }.also { synchronized(readers) { it.users++ } }
        try {
            return r.turn.withLock {
                cached(uri, ms) ?: runCatching {
                    if (r.usedAt == 0L) r.source.setDataSource(context, Uri.parse(uri))
                    r.usedAt = System.currentTimeMillis()
                    r.source.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)
                }.getOrNull()
            }
        } finally {
            synchronized(readers) { r.users--; if (r.usedAt == 0L && r.users == 0) { readers -= r; r.source.release() } else sweep() }
        }
    }

    /** Closes videos that nobody has asked about for a few seconds. */
    private fun sweep() {
        if (sweeping) return
        sweeping = true
        scope.launch {
            while (true) {
                delay(2_000)
                synchronized(readers) {
                    val old = readers.filter { it.users == 0 && System.currentTimeMillis() - it.usedAt > 4_000 }
                    readers -= old.toSet()
                    old.forEach { runCatching { it.source.release() } }
                    if (readers.isEmpty()) { sweeping = false; return@launch }
                }
            }
        }
    }
}
