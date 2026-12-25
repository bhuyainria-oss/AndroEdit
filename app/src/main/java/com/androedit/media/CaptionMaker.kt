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

    external fun transcribe(libraryDir: String, model: String, audio: FloatArray, language: String, toEnglish: Boolean, threads: Int, listener: CaptionProgress): ByteArray
}

/** Writes captions from speech, entirely on the phone. Only the model is downloaded, once. */
object CaptionMaker {
    private const val HOST = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"

    enum class Model(val label: String, val file: String, val sha: String, val bytes: Long) {
        FAST("Fast", "ggml-base-q5_1.bin", "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898", 59_707_625L),
        ACCURATE("More accurate", "ggml-small-q5_1.bin", "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb", 190_000_000L)
    }

    val supported = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()

    val languages = listOf(
        "auto" to "Detect", "en" to "English", "de" to "Deutsch", "hi" to "हिन्दी", "bn" to "বাংলা", "as" to "অসমীয়া", "es" to "Español", "fr" to "Français",
        "it" to "Italiano", "pt" to "Português", "tr" to "Türkçe", "ar" to "العربية", "ru" to "Русский", "uk" to "Українська", "pl" to "Polski", "nl" to "Nederlands",
        "ja" to "日本語", "ko" to "한국어", "zh" to "中文", "id" to "Indonesia", "vi" to "Tiếng Việt", "ur" to "اردو", "ta" to "தமிழ்", "te" to "తెలుగు",
    )

    /** The other languages the model was trained on. Results vary. */
    val moreLanguages = listOf(
        "af" to "Afrikaans", "sq" to "Albanian", "am" to "Amharic", "hy" to "Armenian", "az" to "Azerbaijani", "ba" to "Bashkir", "eu" to "Basque",
        "be" to "Belarusian", "bs" to "Bosnian", "br" to "Breton", "bg" to "Bulgarian", "yue" to "Cantonese", "ca" to "Catalan", "hr" to "Croatian",
        "cs" to "Czech", "da" to "Danish", "et" to "Estonian", "fo" to "Faroese", "fi" to "Finnish", "gl" to "Galician", "ka" to "Georgian",
        "el" to "Greek", "gu" to "Gujarati", "ht" to "Haitian Creole", "ha" to "Hausa", "haw" to "Hawaiian", "he" to "Hebrew", "hu" to "Hungarian",
        "is" to "Icelandic", "jw" to "Javanese", "kn" to "Kannada", "kk" to "Kazakh", "km" to "Khmer", "lo" to "Lao", "la" to "Latin",
        "lv" to "Latvian", "ln" to "Lingala", "lt" to "Lithuanian", "lb" to "Luxembourgish", "mk" to "Macedonian", "mg" to "Malagasy",
        "ms" to "Malay", "ml" to "Malayalam", "mt" to "Maltese", "mi" to "Maori", "mr" to "Marathi", "mn" to "Mongolian", "my" to "Myanmar",
        "ne" to "Nepali", "no" to "Norwegian", "nn" to "Nynorsk", "oc" to "Occitan", "ps" to "Pashto", "fa" to "Persian", "pa" to "Punjabi",
        "ro" to "Romanian", "sa" to "Sanskrit", "sr" to "Serbian", "sn" to "Shona", "sd" to "Sindhi", "si" to "Sinhala", "sk" to "Slovak",
        "sl" to "Slovenian", "so" to "Somali", "su" to "Sundanese", "sw" to "Swahili", "sv" to "Swedish", "tl" to "Tagalog", "tg" to "Tajik",
        "tt" to "Tatar", "th" to "Thai", "bo" to "Tibetan", "tk" to "Turkmen", "uz" to "Uzbek", "cy" to "Welsh", "yi" to "Yiddish", "yo" to "Yoruba",
    )

    private fun file(context: Context, m: Model) = File(File(context.filesDir, "models").apply { mkdirs() }, if (m == Model.FAST) "speech-base-q5_1.bin" else "speech-small-q5_1.bin")
    /** A model only gets its final name once it has been checked. */
    fun hasModel(context: Context, m: Model = Model.FAST) = file(context, m).length() > 0

    suspend fun download(context: Context, m: Model = Model.FAST, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val target = file(context, m)
        if (hasModel(context, m)) return@withContext
        val part = File(target.path + ".part")
        try {
            val c = URL(HOST + m.file).openConnection() as HttpURLConnection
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
                            onProgress((done.toFloat() / (if (c.contentLengthLong > 0) c.contentLengthLong else m.bytes)).coerceAtMost(1f))
                        }
                    }
                }
                if (hash.digest().joinToString("") { "%02x".format(it) } != m.sha) throw IOException("The speech model arrived damaged. Try the download again.")
                if (!part.renameTo(target)) throw IOException("The speech model couldn't be saved.")
            } finally { c.disconnect() }
        } catch (e: java.net.UnknownHostException) {
            throw IOException("Connect to the internet to download the speech model. It's only needed once.")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("The download timed out. Check your connection and try again.")
        } finally { part.delete() }
    }

    /** Captions for the voices in the clips and voice-overs. Music is left out, because it confuses recognition. */
    suspend fun make(context: Context, project: Project, language: String, style: CaptionStyle, m: Model = Model.FAST, toEnglish: Boolean = false, onProgress: (Float) -> Unit): List<Layer> {
        val needsModel = !hasModel(context, m)
        val start = if (needsModel) 0.4f else 0f
        if (needsModel) download(context, m) { onProgress(it * start) }
        val mix = Exporter.tempFile(context, "m4a")
        try {
            val speech = withContext(Dispatchers.Default) { Compositor.speech(project) }
            Exporter.run(context, speech, mix, 128_000, onProgress = { onProgress(start + (1 - start) * 0.15f * it) })
            val words = words(context, Uri.fromFile(mix), language, m, toEnglish) { onProgress(start + (1 - start) * (0.15f + 0.85f * it)) }
            return Captions.layers(words, style, project.durationMs)
        } finally { mix.delete() }
    }

    suspend fun words(context: Context, audio: Uri, language: String, m: Model = Model.FAST, toEnglish: Boolean = false, onProgress: (Float) -> Unit): List<Word> = withContext(Dispatchers.Default) {
        val pcm = Pcm.mono16k(context, audio)
        if (pcm.size < 16_000 / 2) return@withContext emptyList()
        val scope = this
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
        val raw = NativeCaptions.transcribe(context.applicationInfo.nativeLibraryDir, file(context, m).path, pcm, language, toEnglish, threads) { percent ->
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
