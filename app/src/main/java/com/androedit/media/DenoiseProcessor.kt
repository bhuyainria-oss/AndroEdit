package com.androedit.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

internal object NativeDenoise {
    init { System.loadLibrary("denoise") }

    external fun create(): Long
    external fun destroy(handle: Long)
    external fun frame(handle: Long, samples: FloatArray)
}

/** Takes steady background noise out of speech with RNNoise. It needs 48 kHz input. */
class DenoiseProcessor(private val strength: Float) : BaseAudioProcessor() {
    private var handles = LongArray(0)
    private var input = emptyArray<FloatArray>()
    private var dry = emptyArray<FloatArray>()  // the previous input frame, to line up with the delayed output
    private var filled = 0
    private var skip = true
    private var taken = 0L
    private var given = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.sampleRate != RATE) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        free()
        val channels = inputAudioFormat.channelCount
        handles = LongArray(channels) { NativeDenoise.create() }
        input = Array(channels) { FloatArray(FRAME) }
        dry = Array(channels) { FloatArray(FRAME) }
        filled = 0
        skip = true
        taken = 0
        given = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return  // the last sound may still be waiting to be collected
        val channels = handles.size
        val out = replaceOutputBuffer(inputBuffer.remaining() + FRAME * 2 * channels)
        while (inputBuffer.remaining() >= 2 * channels) {
            for (c in 0 until channels) input[c][filled] = inputBuffer.getShort().toFloat()
            taken++
            if (++filled == FRAME) run(out)
        }
        out.flip()
    }

    private fun run(out: ByteBuffer, limit: Long = Long.MAX_VALUE) {
        val keep = Array(handles.size) { input[it].copyOf() }
        for (c in handles.indices) NativeDenoise.frame(handles[c], input[c])
        if (!skip) {
            var i = 0
            while (i < FRAME && given < limit) {
                for (c in handles.indices) out.putShort((input[c][i] * strength + dry[c][i] * (1 - strength)).toInt().coerceIn(-32768, 32767).toShort())
                given++
                i++
            }
        }
        skip = false
        dry = keep
        filled = 0
    }

    override fun onQueueEndOfStream() {
        if (handles.isEmpty() || given >= taken) return
        // Pushes the last samples through, so the result is exactly as long as the input.
        val total = taken
        val out = replaceOutputBuffer(FRAME * 4 * handles.size)
        repeat(2) {
            if (given < total) {
                for (c in handles.indices) input[c].fill(0f, filled)
                run(out, total)
            }
        }
        out.flip()
    }

    override fun onReset() = free()

    private fun free() {
        handles.forEach(NativeDenoise::destroy)
        handles = LongArray(0)
    }

    companion object {
        const val RATE = 48_000
        const val FRAME = 480
    }
}
