package com.androedit.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/** Volume with optional fades. Unlike Media3's own gain processor, it limits loud samples instead of letting them wrap. */
class LevelProcessor(
    private val volume: Float,
    private val fadeInUs: Long = 0,
    private val fadeOutUs: Long = 0,
    private val lengthUs: Long = 0,
) : BaseAudioProcessor() {
    private var frame = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return if (volume == 1f && fadeInUs == 0L && fadeOutUs == 0L) AudioProcessor.AudioFormat.NOT_SET else inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        frame = streamMetadata.positionOffsetUs * inputAudioFormat.sampleRate / 1_000_000
    }

    override fun onReset() { frame = 0 }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val channels = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate
        while (inputBuffer.remaining() >= 2 * channels) {
            val gain = gainAt(frame * 1_000_000 / rate, volume, fadeInUs, fadeOutUs, lengthUs)
            repeat(channels) {
                out.putShort(limit(inputBuffer.getShort() * gain).toInt().coerceIn(-32768, 32767).toShort())
            }
            frame++
        }
        out.flip()
    }

    companion object {
        /** Above four fifths of full volume, peaks are rounded off instead of cut, so boosted speech doesn't crackle. */
        fun limit(v: Float): Float {
            val a = kotlin.math.abs(v)
            if (a <= KNEE) return v
            return kotlin.math.sign(v) * (KNEE + (32767f - KNEE) * kotlin.math.tanh((a - KNEE) / (32767f - KNEE)))
        }
        private const val KNEE = 26_214f

        fun gainAt(us: Long, volume: Float, fadeInUs: Long, fadeOutUs: Long, lengthUs: Long): Float {
            var g = volume
            if (fadeInUs > 0 && us < fadeInUs) g *= us.toFloat() / fadeInUs
            if (fadeOutUs > 0 && lengthUs > 0 && us > lengthUs - fadeOutUs) {
                g *= ((lengthUs - us).toFloat() / fadeOutUs).coerceIn(0f, 1f)
            }
            return g
        }
    }
}
