package com.androedit.model

import kotlin.math.PI

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** [pitch] is applied by the resampler; the rest is done by [VoiceDsp]. */
enum class VoiceFx(val label: String, val pitch: Float = 1f) {
    NONE("Normal"), DEEP("Deep", 0.78f), HIGH("High", 1.32f), SQUEAKY("Squeaky", 1.8f), MONSTER("Monster", 0.6f), ROBOT("Robot"), ALIEN("Alien", 1.15f),
    PHONE("Phone"), MEGAPHONE("Megaphone"), RADIO("Old radio"), ECHO("Echo"), HALL("Hall"), CAVE("Cave", 0.95f), CHORUS("Chorus"), UNDERWATER("Underwater")
}

enum class Vocals(val label: String) { ALL("Everything"), WITHOUT("Less singing"), ONLY("Mostly singing") }

/** One channel of a voice effect. Samples run from -1 to 1. */
class VoiceDsp(private val fx: VoiceFx, private val rate: Int, channel: Int = 0) {
    private class Filter(var b0: Double, var b1: Double, var b2: Double, var a1: Double, var a2: Double) {
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
        fun run(x: Double): Double { val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x; y2 = y1; y1 = y; return y }
    }

    private fun pass(f: Double, high: Boolean, q: Double = 0.707): Filter {
        val w = 2 * PI * min(f, rate * 0.45) / rate
        val c = cos(w)
        val al = sin(w) / (2 * q)
        val a0 = 1 + al
        return if (high) Filter((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
        else Filter((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
    }

    private class Delay(size: Int) {
        val b = DoubleArray(max(1, size)); var i = 0
        fun put(v: Double) { b[i] = v; i = (i + 1) % b.size }
        fun back(n: Double): Double { val p = (i - n + b.size * 2) % b.size; val k = p.toInt(); val f = p - k; return b[k % b.size] * (1 - f) + b[(k + 1) % b.size] * f }
    }

    private val filters = when (fx) {
        VoiceFx.PHONE -> listOf(pass(320.0, true), pass(320.0, true), pass(3300.0, false), pass(3300.0, false))
        VoiceFx.MEGAPHONE -> listOf(pass(520.0, true), pass(3800.0, false, 1.4))
        VoiceFx.RADIO -> listOf(pass(250.0, true), pass(2600.0, false, 1.1))
        VoiceFx.UNDERWATER -> listOf(pass(620.0, false, 1.2), pass(700.0, false))
        VoiceFx.ROBOT -> listOf(pass(140.0, true))
        else -> emptyList()
    }
    private val long = Delay(rate)
    private val spread = 1 + channel * 0.037
    private val combs = if (fx == VoiceFx.HALL || fx == VoiceFx.CAVE) doubleArrayOf(0.0297, 0.0371, 0.0411, 0.0437, 0.0533, 0.0617).map { Delay((it * spread * rate * if (fx == VoiceFx.CAVE) 1.7 else 1.0).toInt()) } else emptyList()
    private val damp = DoubleArray(combs.size)
    private val alls = if (combs.isEmpty()) emptyList() else listOf(0.005, 0.0017).map { Delay((it * spread * rate).toInt()) }
    private var n = 0L
    private var seed = 7919 + channel

    fun run(input: Float): Float {
        var x = input.toDouble()
        val t = n++.toDouble() / rate
        when (fx) {
            VoiceFx.ROBOT -> {
                // A short repeating delay gives the metallic ring, a buzz takes away the melody of speech.
                val buzz = 0.55 + 0.45 * sin(2 * PI * 58 * t)
                val c = long.back(rate / 116.0)
                long.put(x + c * 0.62)
                x = tanh((filters[0].run(x * buzz) + c * 0.55) * 1.6)
            }
            VoiceFx.ALIEN -> { long.put(x); x = 0.65 * x * sin(2 * PI * 38 * t) * 1.3 + 0.6 * long.back(rate * (0.004 + 0.0025 * sin(2 * PI * 3.1 * t))) }
            VoiceFx.PHONE -> { filters.forEach { x = it.run(x) }; x = tanh(x * 3.2) * 0.62 }
            VoiceFx.MEGAPHONE -> { filters.forEach { x = it.run(x) }; x = tanh(x * 7) * 0.5; val e = long.back(rate * 0.09); long.put(x + e * 0.2); x += e * 0.22 }
            VoiceFx.RADIO -> {
                filters.forEach { x = it.run(x) }
                seed = seed * 1103515245 + 12345
                val hiss = (seed shr 16 and 0x7fff) / 32768.0 - 0.5
                x = tanh(x * 2.6) * 0.6 * (0.9 + 0.1 * sin(2 * PI * 0.7 * t)) + hiss * 0.018
            }
            VoiceFx.ECHO -> { val e = long.back(rate * 0.29); long.put(x + e * 0.46); x += e * 0.62 }
            VoiceFx.CHORUS -> {
                long.put(x)
                x = 0.6 * x + 0.32 * long.back(rate * (0.017 + 0.003 * sin(2 * PI * 0.8 * t))) + 0.32 * long.back(rate * (0.024 + 0.004 * sin(2 * PI * 0.53 * t + 2)))
            }
            VoiceFx.UNDERWATER -> { filters.forEach { x = it.run(x) }; long.put(x); x = 1.5 * long.back(rate * (0.006 + 0.004 * sin(2 * PI * 1.7 * t))) }
            VoiceFx.HALL, VoiceFx.CAVE -> {
                val keep = if (fx == VoiceFx.CAVE) 0.87 else 0.8
                var wet = 0.0
                combs.forEachIndexed { i, c ->
                    val e = c.back(c.b.size.toDouble() - 1)
                    damp[i] = e * 0.65 + damp[i] * 0.35
                    c.put(x + damp[i] * keep)
                    wet += e
                }
                wet /= combs.size
                for (a in alls) { val d = a.back(a.b.size.toDouble() - 1); val v = wet + d * -0.6; a.put(v); wet = d + v * 0.6 }
                x = x * 0.78 + wet * if (fx == VoiceFx.CAVE) 1.3 else 0.9
            }
            else -> Unit
        }
        return x.toFloat().coerceIn(-1f, 1f)
    }
}

/** In-place radix-2 transform of complex numbers. */
class Fft(private val n: Int) {
    private val c = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val s = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }

    fun run(re: FloatArray, im: FloatArray, inverse: Boolean = false) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val step = n / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
                val wr = c[k * step]
                val wi = if (inverse) -s[k * step] else s[k * step]
                val a = i + k
                val b = a + len / 2
                val xr = re[b] * wr - im[b] * wi
                val xi = re[b] * wi + im[b] * wr
                re[b] = re[a] - xr; im[b] = im[a] - xi
                re[a] += xr; im[a] += xi
            }
            len *= 2
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}

/**
 * Takes the singer out of stereo music, or leaves mostly the singer. Lead voices are nearly always mixed to the exact middle,
 * so what sounds the same on both sides, in the range of a voice, is taken for the voice. Mono music has no middle to find.
 */
class VocalSplit(private val keepVoice: Boolean, private val rate: Int) {
    private val fft = Fft(N)
    private val window = FloatArray(N) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val inL = FloatArray(N)
    private val inR = FloatArray(N)
    private val outL = FloatArray(N)
    private val outR = FloatArray(N)
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val last = FloatArray(N / 2 + 1)
    private var fill = N - HOP

    /** How many samples late the output is. */
    val latency get() = N

    /** Adds one stereo sample. [out] is called with finished samples, [HOP] at a time. */
    fun push(l: Float, r: Float, out: (Float, Float) -> Unit) {
        inL[fill] = l; inR[fill] = r
        if (++fill < N) return
        for (i in 0 until N) { re[i] = inL[i] * window[i]; im[i] = inR[i] * window[i] }
        fft.run(re, im)
        val lo = 110 * N / rate
        val hi = min(N / 2, 9000 * N / rate)
        for (k in 0..N / 2) {
            val m = (N - k) % N
            // Two real signals share one transform: their spectra are pulled apart here.
            val lr = (re[k] + re[m]) / 2; val li = (im[k] - im[m]) / 2
            val rr = (im[k] + im[m]) / 2; val ri = (re[m] - re[k]) / 2
            val a = hypot(lr, li); val b = hypot(rr, ri)
            val same = if (a + b < 1e-7f) 0f else 1 - hypot(lr - rr, li - ri) / (a + b)
            val voice = if (k in lo..hi) ((same - 0.62f) / 0.28f).coerceIn(0f, 1f) else 0f
            val smooth = max(voice, last[k] * 0.6f).also { last[k] = it }
            val g = if (keepVoice) smooth else 1 - smooth * 0.96f
            val xl = lr * g; val yl = li * g; val xr = rr * g; val yr = ri * g
            re[k] = xl - yr; im[k] = yl + xr
            if (m != k) { re[m] = xl + yr; im[m] = -yl + xr }
        }
        fft.run(re, im, inverse = true)
        for (i in 0 until N) { outL[i] += re[i] * window[i] * 2f * HOP / N; outR[i] += im[i] * window[i] * 2f * HOP / N }
        for (i in 0 until HOP) out(outL[i], outR[i])
        System.arraycopy(outL, HOP, outL, 0, N - HOP); outL.fill(0f, N - HOP)
        System.arraycopy(outR, HOP, outR, 0, N - HOP); outR.fill(0f, N - HOP)
        System.arraycopy(inL, HOP, inL, 0, N - HOP)
        System.arraycopy(inR, HOP, inR, 0, N - HOP)
        fill = N - HOP
    }

    companion object { const val N = 4096; const val HOP = 1024 }
}

/** Finds the beat of music: how strongly new sounds start, the most likely tempo, then the best chain of evenly spaced starts. */
object Beats {
    private const val RATE = 16_000
    private const val HOP = 160  // 10 ms

    /** [pcm] is mono at 16 kHz. Returns milliseconds. */
    fun find(pcm: FloatArray): List<Long> {
        val onset = onsets(pcm)
        val n = onset.size
        if (n < 300) return emptyList()
        // Tempo: how well the music matches itself, shifted by each candidate length of a beat.
        var best = 0.0
        var period = 0
        for (lag in 28..150) {  // 214 down to 40 beats a minute
            var s = 0.0
            for (i in lag until n) s += onset[i] * onset[i - lag]
            var s2 = 0.0
            for (i in 2 * lag until n) s2 += onset[i] * onset[i - 2 * lag]
            // People tap close to 120 a minute, which settles whether it's half or double time.
            val octave = ln(lag / 50.0) / ln(2.0)
            val v = (s / (n - lag) + 0.5 * s2 / max(1, n - 2 * lag)) * exp(-0.5 * (octave / 0.9) * (octave / 0.9))
            if (v > best) { best = v; period = lag }
        }
        if (period == 0 || best <= 1e-9) return emptyList()
        // The tempo is rarely a whole number of steps, so it's refined over many beats.
        val exact = refine(onset, period)
        val score = DoubleArray(n)
        val from = IntArray(n) { -1 }
        val tight = 120.0
        for (i in 0 until n) {
            var top = Double.NEGATIVE_INFINITY
            for (j in max(0, i - (exact * 2).toInt())..(i - (exact / 2).toInt())) {
                if (j < 0) continue
                val d = ln((i - j) / exact)
                val v = score[j] - tight * d * d
                if (v > top) { top = v; from[i] = j }
            }
            if (top < 0) { top = 0.0; from[i] = -1 }
            score[i] = onset[i] + top
        }
        var i = (max(0, n - (exact * 1.5).toInt()) until n).maxByOrNull { score[it] } ?: return emptyList()
        val out = ArrayList<Long>()
        while (i >= 0) { out += i * 10L + 14; i = from[i] }  // a start is noticed a little before it fills the window
        return out.reversed()
    }

    private fun refine(o: DoubleArray, lag: Int): Double {
        var best = lag.toDouble()
        var top = 0.0
        var p = lag - 1.0
        while (p <= lag + 1.0) {
            var s = 0.0
            for (k in 1..8) {
                val d = p * k
                val a = d.toInt()
                val f = d - a
                var v = 0.0
                for (i in a + 1 until o.size) v += o[i] * (o[i - a] * (1 - f) + o[i - a - 1] * f)
                s += v / max(1, o.size - a)
            }
            if (s > top) { top = s; best = p }
            p += 0.05
        }
        return best
    }

    private fun onsets(pcm: FloatArray): DoubleArray {
        val size = 512
        val fft = Fft(size)
        val w = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
        val n = max(0, (pcm.size - size) / HOP)
        val bands = 24
        val edges = IntArray(bands + 1) { (3 * Math.pow(size / 2.0 / 3, it / bands.toDouble())).toInt().coerceAtMost(size / 2) }
        var prev = DoubleArray(bands)
        val raw = DoubleArray(n)
        val re = FloatArray(size)
        val im = FloatArray(size)
        for (t in 0 until n) {
            for (i in 0 until size) { re[i] = pcm[t * HOP + i] * w[i]; im[i] = 0f }
            fft.run(re, im)
            val now = DoubleArray(bands)
            for (b in 0 until bands) { var s = 0.0; for (k in edges[b]..max(edges[b], edges[b + 1] - 1)) s += re[k] * re[k] + im[k] * im[k]; now[b] = ln(1 + 80 * s) }
            if (t > 0) for (b in 0 until bands) raw[t] += max(0.0, now[b] - prev[b])
            prev = now
        }
        // Loud and quiet passages count the same.
        val half = 50
        val out = DoubleArray(n)
        var mean = 0.0
        for (i in 0 until min(n, half)) mean += raw[i]
        for (i in 0 until n) {
            if (i + half < n) mean += raw[i + half]
            if (i - half - 1 >= 0) mean -= raw[i - half - 1]
            out[i] = max(0.0, raw[i] - mean / (min(n, i + half + 1) - max(0, i - half)))
        }
        val sd = sqrt(out.sumOf { it * it } / max(1, n)).coerceAtLeast(1e-9)
        return DoubleArray(n) { i -> (out[i] + 0.5 * (out.getOrElse(i - 1) { 0.0 } + out.getOrElse(i + 1) { 0.0 })) / sd }
    }

    /** Beats a minute, for showing. */
    fun tempo(beats: List<Long>): Int = if (beats.size < 3) 0 else beats.zipWithNext { a, b -> b - a }.sorted().let { (60_000.0 / max(1, it[it.size / 2])).toInt() }

}
