package com.androedit.media

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.max

/** Plays a video backwards. It works from the end in short runs, so memory stays small. The result has no sound. */
object Reverser {
    suspend fun run(context: Context, source: Uri, fromMs: Long, toMs: Long, onProgress: (Float) -> Unit): File = withContext(Dispatchers.Default) {
        val info = MediaProbe.video(context, source)
        if (info.isHdr) throw IOException("Reverse doesn't support HDR videos yet.")
        val out = Exporter.tempFile(context, "mp4")
        var writer: FrameWriter? = null
        try {
            FrameReader(context, source).use { reader ->
                // First pass: when does each frame start?
                val probe = ByteBuffer.allocateDirect(reader.frameBytes)
                val times = ArrayList<Long>()
                reader.seek(fromMs * 1000)
                while (true) {
                    coroutineContext.ensureActive()
                    val t = reader.read(probe)
                    if (t < 0 || t > toMs * 1000) break
                    times += t
                    onProgress(0.25f * (t - fromMs * 1000) / max(1f, (toMs - fromMs) * 1000f))
                }
                if (times.isEmpty()) throw IOException("There are no frames in this range.")
                val run = (96L * 1024 * 1024 / reader.frameBytes).toInt().coerceIn(4, 60)
                val buffers = List(minOf(run, times.size)) { ByteBuffer.allocateDirect(reader.frameBytes) }
                val last = times.last()
                var end = times.size
                while (end > 0) {
                    val start = max(0, end - run)
                    reader.seek(times[start])
                    var n = 0
                    while (n < end - start) {
                        coroutineContext.ensureActive()
                        if (reader.read(buffers[n]) < 0) break
                        n++
                    }
                    val sink = writer ?: FrameWriter(
                        context, out, reader.width, reader.height, info.rotation,
                        max(info.bitrate, Exporter.bitrate(reader.width, reader.height, info.frameRate, ExportOptions())),
                        info.frameRate, reader.outputFormat, null,
                    ).also { writer = it }
                    for (i in n - 1 downTo 0) {
                        sink.write(buffers[i], last - times[start + i])
                    }
                    end = start
                    onProgress(0.25f + 0.75f * (times.size - end) / times.size)
                }
                writer?.finish()
            }
            out
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally { writer?.close() }
    }
}
