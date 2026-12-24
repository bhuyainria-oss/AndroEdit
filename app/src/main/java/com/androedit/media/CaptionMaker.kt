package com.androedit.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import androidx.annotation.Keep
import com.androedit.model.CaptionStyle
import com.androedit.model.Captions
import com.androedit.model.Layer
import com.androedit.model.Project
import com.androedit.model.Word
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

@Keep
internal fun interface CaptionProgress { fun onProgress(percent: Int): Boolean }

internal object NativeCaptions {
    init { System.loadLibrary("captions") }

    external fun transcribe(libraryDir: String, model: String, audio: FloatArray, language: String, threads: Int, listener: CaptionProgress): ByteArray
}

/** Writes captions from speech, entirely on the phone. Only the model is downloaded, once. */
object CaptionMaker {
    private const val MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin"
    private const val MODEL_SHA = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"
    const val MODEL_BYTES = 59_707_625L

    val supported = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()

    val languages = listOf(
        "auto" to "Detect", "en" to "English", "de" to "Deutsch", "hi" to "हिन्दी", "bn" to "বাংলা", "as" to "অসমীয়া", "es" to "Español", "fr" to "Français",
        "it" to "Italiano", "pt" to "Português", "tr" to "Türkçe", "ar" to "العربية", "ru" to "Русский", "uk" to "Українська", "pl" to "Polski", "nl" to "Nederlands",
        "ja" to "日本語", "ko" to "한국어", "zh" to "中文", "id" to "Indonesia", "vi" to "Tiếng Việt", "ur" to "اردو", "ta" to "தமிழ்", "te" to "తెలుగు",
    )

    private fun model(context: Context) = File(File(context.filesDir, "models").apply { mkdirs() }, "speech-base-q5_1.bin")
    fun hasModel(context: Context) = model(context).length() == MODEL_BYTES

    suspend fun download(context: Context, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val target = model(context)
        if (hasModel(context)) return@withContext
        val part = File(target.path + ".part")
        try {
            val c = URL(MODEL_URL).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            try {
                if (c.responseCode != 200) throw IOException("The speech model couldn't be downloaded (error ${c.responseCode}). Try again later.")
                val hash = MessageDigest.getInstance("SHA-256")
                c.inputStream.use { i ->
                    part.outputStream().use { o ->
                        val buffer = ByteArray(1 shl 16)
                        var done = 0L
                        while (true) {
                            ensureActive()
                            val n = i.read(buffer)
                            if (n < 0) break
                            o.write(buffer, 0, n)
                            hash.update(buffer, 0, n)
                            done += n
                            onProgress((done.toFloat() / MODEL_BYTES).coerceAtMost(1f))
                        }
                    }
                }
                if (hash.digest().joinToString("") { "%02x".format(it) } != MODEL_SHA) throw IOException("The speech model arrived damaged. Try the download again.")
                if (!part.renameTo(target)) throw IOException("The speech model couldn't be saved.")
            } finally { c.disconnect() }
        } catch (e: java.net.UnknownHostException) {
            throw IOException("Connect to the internet to download the speech model. It's only needed once.")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("The download timed out. Check your connection and try again.")
        } finally { part.delete() }
    }

    /** Captions for the voices in the clips and voice-overs. Music is left out, because it confuses recognition. */
    suspend fun make(context: Context, project: Project, language: String, style: CaptionStyle, onProgress: (Float) -> Unit): List<Layer> {
        val needsModel = !hasModel(context)
        val start = if (needsModel) 0.4f else 0f
        if (needsModel) download(context) { onProgress(it * start) }
        val mix = Exporter.tempFile(context, "m4a")
        try {
            val speech = withContext(Dispatchers.Default) { Compositor.speech(project) }
            Exporter.run(context, speech, mix, 128_000, onProgress = { onProgress(start + (1 - start) * 0.15f * it) })
            val words = words(context, Uri.fromFile(mix), language) { onProgress(start + (1 - start) * (0.15f + 0.85f * it)) }
            return Captions.layers(words, style, project.durationMs)
        } finally { mix.delete() }
    }

    suspend fun words(context: Context, audio: Uri, language: String, onProgress: (Float) -> Unit): List<Word> = withContext(Dispatchers.Default) {
        val pcm = Pcm.mono16k(context, audio)
        if (pcm.size < 16_000 / 2) return@withContext emptyList()
        val scope = this
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
        val raw = NativeCaptions.transcribe(context.applicationInfo.nativeLibraryDir, model(context).path, pcm, language, threads) { percent ->
            onProgress(percent / 100f)
            scope.isActive
        }
        ensureActive()
        raw.decodeToString().lineSequence().mapNotNull { line ->
            val p = line.split('\t', limit = 3)
            if (p.size < 3) null else Word(p[2], p[0].toLong(), p[1].toLong())
        }.toList()
    }
}

/** Decodes sound to the form speech recognition expects. */
object Pcm {
    suspend fun mono16k(context: Context, uri: Uri): FloatArray = withContext(Dispatchers.Default) {
        val x = MediaExtractor()
        var codec: MediaCodec? = null
        val out = FloatList()
        try {
            x.setDataSource(context, uri, null)
            val t = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return@withContext FloatArray(0)
            x.selectTrack(t)
            val f = x.getTrackFormat(t)
            val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(f, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var fed = false
            var bucket = 0.0
            var count = 0
            var phase = 0.0
            var idle = System.nanoTime()
            while (true) {
                coroutineContext.ensureActive()
                if (System.nanoTime() - idle > 20_000_000_000) throw IOException("This phone's audio decoder stopped responding.")
                if (!fed) {
                    val i = c.dequeueInputBuffer(0)
                    if (i >= 0) {
                        val n = x.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { c.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = c.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = c.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                if (o < 0) continue
                idle = System.nanoTime()
                val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                val step = 16_000.0 / rate
                for (s in 0 until info.size / 2 / channels) {
                    var v = 0
                    for (ch in 0 until channels) v += b.get(s * channels + ch)
                    bucket += v / (32768.0 * channels)
                    count++
                    phase += step
                    // Averaging each group of samples is filter enough for speech.
                    if (phase >= 1) { out.add((bucket / count).toFloat()); bucket = 0.0; count = 0; phase -= 1 }
                }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            x.release()
        }
        out.toArray()
    }

    private class FloatList {
        private var a = FloatArray(1 shl 16)
        private var n = 0
        fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
        fun toArray() = a.copyOf(n)
    }
}
