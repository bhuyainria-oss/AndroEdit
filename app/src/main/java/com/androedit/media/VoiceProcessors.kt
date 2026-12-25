package com.androedit.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.androedit.model.Vocals
import com.androedit.model.VocalSplit
import com.androedit.model.VoiceDsp
import com.androedit.model.VoiceFx
import java.nio.ByteBuffer

/** The sound tools in the order that suits them: split the music, clean it, then change the voice. */
fun soundChain(denoise: Float, vocals: Vocals, voice: VoiceFx): List<AudioProcessor> = buildList {
    if (vocals != Vocals.ALL) add(VocalProcessor(vocals == Vocals.ONLY))
    if (denoise > 0f) { add(Resampler { setOutputSampleRateHz(DenoiseProcessor.RATE) }); add(DenoiseProcessor(denoise)) }
    if (voice.pitch != 1f) add(Resampler { setPitch(voice.pitch) })
    if (voice != VoiceFx.NONE && VoiceProcessor.changes(voice)) add(VoiceProcessor(voice))
}

/**
 * Media3's own pitch and rate changer, told only once that the sound is over. Its chain of processors repeats that message,
 * and each repeat makes the changer invent a little more sound, so some exports would never end.
 */
class Resampler private constructor(private val inner: SonicAudioProcessor) : AudioProcessor by inner {
    constructor(set: SonicAudioProcessor.() -> Unit) : this(SonicAudioProcessor().apply(set))
    private var told = false

    override fun queueEndOfStream() { if (!told) { told = true; inner.queueEndOfStream() } }
    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) { told = false; inner.flush(streamMetadata) }
    @Deprecated("Deprecated in Java") override fun flush() = flush(AudioProcessor.StreamMetadata.DEFAULT)
    override fun reset() { told = false; inner.reset() }
}

private fun pcm(f: AudioProcessor.AudioFormat) = if (f.encoding == C.ENCODING_PCM_16BIT) f else throw AudioProcessor.UnhandledAudioFormatException(f)
private fun ByteBuffer.put(v: Float) { putShort((v * 32767).toInt().coerceIn(-32768, 32767).toShort()) }

/** Robot, phone, hall and the other effects that shape a sound without shifting its pitch. */
class VoiceProcessor(private val fx: VoiceFx) : BaseAudioProcessor() {
    private var channels = emptyList<VoiceDsp>()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat) = pcm(inputAudioFormat)
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) { channels = List(inputAudioFormat.channelCount) { VoiceDsp(fx, inputAudioFormat.sampleRate, it) } }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return  // the last sound may still be waiting to be collected
        val out = replaceOutputBuffer(inputBuffer.remaining())
        while (inputBuffer.remaining() >= 2 * channels.size) for (c in channels) out.put(c.run(inputBuffer.getShort() / 32768f))
        out.flip()
    }

    companion object { fun changes(fx: VoiceFx) = fx !in setOf(VoiceFx.NONE, VoiceFx.DEEP, VoiceFx.HIGH, VoiceFx.SQUEAKY, VoiceFx.MONSTER) }
}

/** Splits stereo music into singing and the rest. Mono sound passes through, because there is nothing to tell them apart by. */
class VocalProcessor(private val keepVoice: Boolean) : BaseAudioProcessor() {
    private var split: VocalSplit? = null
    private var taken = 0L
    private var given = 0L
    private var late = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.channelCount != 2) AudioProcessor.AudioFormat.NOT_SET else pcm(inputAudioFormat)

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        split = VocalSplit(keepVoice, inputAudioFormat.sampleRate)
        taken = 0; given = 0
        late = (VocalSplit.N - VocalSplit.HOP).toLong()
    }

    private fun feed(l: Float, r: Float, out: ByteBuffer, limit: Long) = split!!.push(l, r) { a, b ->
        // The first samples only fill the window, so they are dropped to stay in step with the picture.
        if (late > 0) late-- else if (given < limit) { out.put(a); out.put(b); given++ }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return  // the last sound may still be waiting to be collected
        val out = replaceOutputBuffer(inputBuffer.remaining() + VocalSplit.HOP * 4)
        while (inputBuffer.remaining() >= 4) { val l = inputBuffer.getShort() / 32768f; taken++; feed(l, inputBuffer.getShort() / 32768f, out, Long.MAX_VALUE) }
        out.flip()
    }

    override fun onQueueEndOfStream() {
        if (split == null || given >= taken) return
        val out = replaceOutputBuffer(VocalSplit.N * 8)
        var guard = 0
        while (given < taken && guard++ < VocalSplit.N * 2) feed(0f, 0f, out, taken)
        out.flip()
    }

    override fun onReset() { split = null }
}
