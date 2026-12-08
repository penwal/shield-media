package com.logan.shieldmedia.player

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A copy of what the player is about to play, as 16 kHz mono floats (what commercial detection
 * listens to). Give one to [PlayerFactory.create]; [listener] then gets each piece on the
 * playback thread, so it must only hand the samples off. Decoded (PCM) audio only: with
 * passthrough, Dolby/DTS goes to the receiver untouched and nothing comes through here.
 */
class AudioTap {
    @Volatile var listener: ((samples: FloatArray, count: Int) -> Unit)? = null

    private var sampleRate = 0
    private var channels = 0
    private var encoding = C.ENCODING_INVALID
    private var step = 1.0
    private var phase = 0.0
    private var sum = 0f
    private var summed = 0

    internal val processor = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            this@AudioTap.sampleRate = sampleRateHz
            this@AudioTap.channels = channelCount
            this@AudioTap.encoding = encoding
            step = sampleRateHz / OUTPUT_RATE.toDouble()
            phase = 0.0
            sum = 0f
            summed = 0
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            val l = listener ?: return
            if (channels <= 0 || sampleRate < OUTPUT_RATE) return
            val bytesPerSample = when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_FLOAT -> 4
                else -> return
            }
            val b = buffer.duplicate().order(ByteOrder.nativeOrder())
            val frames = b.remaining() / (bytesPerSample * channels)
            val out = FloatArray((frames / step).toInt() + 2)
            var n = 0
            var at = b.position()
            repeat(frames) {
                // Down to mono, then averaged down to 16 kHz (a box filter: enough against aliasing here).
                var mono = 0f
                for (c in 0 until channels) {
                    mono += if (bytesPerSample == 2) b.getShort(at) / 32768f else b.getFloat(at)
                    at += bytesPerSample
                }
                sum += mono / channels
                summed++
                phase += 1.0
                if (phase >= step) {
                    if (n < out.size) out[n++] = sum / summed
                    sum = 0f
                    summed = 0
                    phase -= step
                }
            }
            if (n > 0) l(out, n)
        }
    })

    companion object {
        const val OUTPUT_RATE = 16_000
    }
}
