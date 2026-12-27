package com.metrolist.music.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import timber.log.Timber
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

@UnstableApi
@Suppress("DEPRECATION")
class VolumeNormalizationAudioProcessor : AudioProcessor {

    private var sampleRate = 0
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID
    private var bytesPerSample = 0
    private var isActive = false

    @Volatile
    var enabled = false
        set(value) {
            if (field != value) {
                field = value
                Timber.tag(TAG).d("Normalization processor enabled: $value")
            }
        }

    private var outputBuffer: ByteBuffer = EMPTY_BUFFER
    private var inputEnded = false

    private data class GainState(val targetGainMb: Int, val linearGain: Double)

    @Volatile
    private var currentGain: GainState = GainState(0, 1.0)

    // Brick-wall limiter after the gain (Prism NormalizerProcessor pattern): instant
    // attack, ~100 ms release, -1 dBFS ceiling. Catches EQ boosts now that the custom EQ
    // sits before this processor in the chain, without hard-clamp distortion.
    private var limiterEnvelope = 1.0
    private var releaseCoeff = 0.0
    private var frameScratch = DoubleArray(0)

    companion object {
        private const val TAG = "VolumeNormalizationProcessor"
        private const val LIMITER_CEILING = 0.89
        private val EMPTY_BUFFER: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }

    @Synchronized
    fun setTargetGain(gainMb: Int) {
        if (currentGain.targetGainMb != gainMb) {
            val linearGain = 10.0.pow(gainMb / 2000.0)
            currentGain = GainState(gainMb, linearGain)
            Timber.tag(TAG).d("Target gain set to $gainMb mB (Linear multiplier: $linearGain)")
        }
    }

    /** Gain reduction for a frame peaking at [peakNorm] (1.0 = full scale), linked across channels. */
    private fun limitGain(peakNorm: Double): Double {
        val target = if (peakNorm > LIMITER_CEILING) LIMITER_CEILING / peakNorm else 1.0
        limiterEnvelope = if (target < limiterEnvelope) {
            target
        } else {
            limiterEnvelope + (target - limiterEnvelope) * (1.0 - releaseCoeff)
        }
        return limiterEnvelope
    }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding

        bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT -> 4
            C.ENCODING_PCM_FLOAT -> 4
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }

        releaseCoeff = if (sampleRate > 0) exp(-1.0 / (0.1 * sampleRate)) else 0.0
        if (frameScratch.size < channelCount) frameScratch = DoubleArray(channelCount)

        Timber.tag(TAG).d("Configured: sampleRate=$sampleRate, channels=$channelCount, encoding=$encoding")

        isActive = true
        return AudioProcessor.AudioFormat(sampleRate, channelCount, encoding)
    }

    override fun isActive(): Boolean = isActive

    override fun queueInput(inputBuffer: ByteBuffer) {
        val gain = currentGain
        val applyGain = enabled && gain.targetGainMb != 0

        val inputSize = inputBuffer.remaining()
        if (inputSize == 0) return

        val sampleCount = inputSize / bytesPerSample
        val out = replaceOutputBuffer(sampleCount * bytesPerSample)

        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)

        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                val channels = channelCount.coerceAtLeast(1)
                repeat(sampleCount / channels) {
                    var peak = 0.0
                    for (ch in 0 until channels) {
                        val gained = inputBuffer.getShort() * if (applyGain) gain.linearGain else 1.0
                        frameScratch[ch] = gained
                        peak = maxOf(peak, abs(gained) / 32768.0)
                    }
                    val gr = limitGain(peak)
                    for (ch in 0 until channels) {
                        out.putShort((frameScratch[ch] * gr).coerceIn(-32768.0, 32767.0).toInt().toShort())
                    }
                }
            }

            C.ENCODING_PCM_24BIT -> {
                val channels = channelCount.coerceAtLeast(1)
                repeat(sampleCount / channels) {
                    var peak = 0.0
                    for (ch in 0 until channels) {
                        val b0 = inputBuffer.get().toInt() and 0xFF
                        val b1 = inputBuffer.get().toInt() and 0xFF
                        val b2 = inputBuffer.get().toInt()
                        val sample = (b2 shl 16) or (b1 shl 8) or b0
                        val gained = sample * if (applyGain) gain.linearGain else 1.0
                        frameScratch[ch] = gained
                        peak = maxOf(peak, abs(gained) / 8388608.0)
                    }
                    val gr = limitGain(peak)
                    for (ch in 0 until channels) {
                        val processed = (frameScratch[ch] * gr).coerceIn(-8388608.0, 8388607.0).toInt()
                        out.put((processed and 0xFF).toByte())
                        out.put(((processed shr 8) and 0xFF).toByte())
                        out.put(((processed shr 16) and 0xFF).toByte())
                    }
                }
            }

            C.ENCODING_PCM_32BIT -> {
                val channels = channelCount.coerceAtLeast(1)
                repeat(sampleCount / channels) {
                    var peak = 0.0
                    for (ch in 0 until channels) {
                        val gained = inputBuffer.getInt() * if (applyGain) gain.linearGain else 1.0
                        frameScratch[ch] = gained
                        peak = maxOf(peak, abs(gained) / 2147483648.0)
                    }
                    val gr = limitGain(peak)
                    for (ch in 0 until channels) {
                        out.putInt((frameScratch[ch] * gr).coerceIn(-2147483648.0, 2147483647.0).toLong().toInt())
                    }
                }
            }

            C.ENCODING_PCM_FLOAT -> {
                val channels = channelCount.coerceAtLeast(1)
                repeat(sampleCount / channels) {
                    var peak = 0.0
                    for (ch in 0 until channels) {
                        val gained = inputBuffer.getFloat().toDouble() * if (applyGain) gain.linearGain else 1.0
                        frameScratch[ch] = gained
                        peak = maxOf(peak, abs(gained))
                    }
                    val gr = limitGain(peak)
                    for (ch in 0 until channels) {
                        out.putFloat((frameScratch[ch] * gr).toFloat().coerceIn(-1.0f, 1.0f))
                    }
                }
            }
        }

        out.flip()
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val buffer = outputBuffer
        outputBuffer = EMPTY_BUFFER
        return buffer
    }

    override fun isEnded(): Boolean {
        return inputEnded && outputBuffer === EMPTY_BUFFER
    }

    @Deprecated("Deprecated in AudioProcessor")
    override fun flush() {
        outputBuffer = EMPTY_BUFFER
        inputEnded = false
        limiterEnvelope = 1.0
    }

    @Deprecated("Deprecated in AudioProcessor")
    override fun reset() {
        flush()
        sampleRate = 0
        channelCount = 0
        encoding = C.ENCODING_INVALID
        bytesPerSample = 0
        isActive = false
        // DO NOT reset enabled or currentGain, as they are controlled by the service
    }

    private fun replaceOutputBuffer(size: Int): ByteBuffer {
        if (outputBuffer.capacity() < size) {
            outputBuffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        } else {
            outputBuffer.clear()
        }
        return outputBuffer
    }

    private fun read24Bit(buffer: ByteBuffer): Int {
        val b0 = buffer.get().toInt() and 0xFF
        val b1 = buffer.get().toInt() and 0xFF
        val b2 = buffer.get().toInt()
        return (b2 shl 16) or (b1 shl 8) or b0
    }
}
