package com.metrolist.music.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.metrolist.music.services.NowPlayingBridge
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

@UnstableApi
@Suppress("DEPRECATION")
class PlaybackStabilityAudioProcessor(
    private val bypassProcessing: Boolean = false,
) : AudioProcessor {

    private var sampleRate = 0
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID
    private var bytesPerSample = 0
    private var isActive = false

    private var outputBuffer: ByteBuffer = EMPTY_BUFFER
    private var inputEnded = false

    private val random = Random(System.nanoTime())

    private var framesLeft = 0L
    private var mode = MODE_PASS
    private var holdStep = 1
    private var holdCount = 0
    private var heldFrame = DoubleArray(0)
    private var frame = DoubleArray(0)

    companion object {
        private const val MODE_PASS = 0
        private const val MODE_HOLD = 1
        private const val MODE_GAP = 2
        private const val MODE_STALL = 3
        private val EMPTY_BUFFER: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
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

        frame = DoubleArray(channelCount.coerceAtLeast(1))
        heldFrame = DoubleArray(frame.size)
        framesLeft = 0
        mode = MODE_PASS
        holdCount = 0
        isActive = true
        return AudioProcessor.AudioFormat(sampleRate, channelCount, encoding)
    }

    override fun isActive(): Boolean = isActive

    override fun queueInput(inputBuffer: ByteBuffer) {
        val inputSize = inputBuffer.remaining()
        if (inputSize == 0) return

        val out = replaceOutputBuffer(inputSize)
        if (bypassProcessing || NowPlayingBridge.active) {
            out.put(inputBuffer)
            out.flip()
            framesLeft = 0
            mode = MODE_PASS
            holdCount = 0
            return
        }
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)

        val channels = frame.size
        val frameBytes = channels * bytesPerSample
        val frameCount = inputSize / frameBytes

        for (i in 0 until frameCount) {
            readFrame(inputBuffer)
            advanceSegment()
            when (mode) {
                MODE_GAP, MODE_STALL -> for (ch in 0 until channels) frame[ch] = 0.0
                MODE_HOLD -> {
                    if (holdCount == 0) for (ch in 0 until channels) heldFrame[ch] = frame[ch]
                    holdCount++
                    if (holdCount >= holdStep) holdCount = 0
                    for (ch in 0 until channels) frame[ch] = heldFrame[ch]
                }
            }
            writeFrame(out)
        }

        val rest = inputSize - frameCount * frameBytes
        for (i in 0 until rest) out.put(inputBuffer.get())

        out.flip()
    }

    private fun advanceSegment() {
        if (framesLeft <= 0L) {
            val rate = sampleRate.coerceAtLeast(1)
            val roll = random.nextInt(100)
            when {
                roll < 22 -> {
                    mode = MODE_HOLD
                    holdStep = random.nextInt(2, 10)
                    holdCount = 0
                    framesLeft = msToFrames(random.nextInt(60, 260), rate)
                }
                roll < 52 -> {
                    mode = MODE_GAP
                    framesLeft = msToFrames(random.nextInt(25, 180), rate)
                }
                roll < 62 -> {
                    mode = MODE_STALL
                    framesLeft = msToFrames(random.nextInt(260, 950), rate)
                }
                else -> {
                    mode = MODE_PASS
                    framesLeft = msToFrames(random.nextInt(40, 160), rate)
                }
            }
        }
        framesLeft--
    }

    private fun msToFrames(ms: Int, rate: Int): Long =
        (rate.toLong() * ms / 1000L).coerceAtLeast(1L)

    private fun readFrame(buffer: ByteBuffer) {
        when (encoding) {
            C.ENCODING_PCM_16BIT -> for (ch in frame.indices) frame[ch] = buffer.getShort() / 32768.0
            C.ENCODING_PCM_24BIT -> for (ch in frame.indices) {
                val b0 = buffer.get().toInt() and 0xFF
                val b1 = buffer.get().toInt() and 0xFF
                val b2 = buffer.get().toInt()
                frame[ch] = ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0
            }
            C.ENCODING_PCM_32BIT -> for (ch in frame.indices) frame[ch] = buffer.getInt() / 2147483648.0
            C.ENCODING_PCM_FLOAT -> for (ch in frame.indices) frame[ch] = buffer.getFloat().toDouble()
        }
    }

    private fun writeFrame(buffer: ByteBuffer) {
        when (encoding) {
            C.ENCODING_PCM_16BIT -> for (ch in frame.indices) {
                buffer.putShort((frame[ch] * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
            }
            C.ENCODING_PCM_24BIT -> for (ch in frame.indices) {
                val v = (frame[ch] * 8388607.0).toInt().coerceIn(-8388608, 8388607)
                buffer.put((v and 0xFF).toByte())
                buffer.put(((v shr 8) and 0xFF).toByte())
                buffer.put(((v shr 16) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT -> for (ch in frame.indices) {
                buffer.putInt((frame[ch] * 2147483647.0).toLong().coerceIn(-2147483648L, 2147483647L).toInt())
            }
            C.ENCODING_PCM_FLOAT -> for (ch in frame.indices) {
                buffer.putFloat(frame[ch].toFloat().coerceIn(-1f, 1f))
            }
        }
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val buffer = outputBuffer
        outputBuffer = EMPTY_BUFFER
        return buffer
    }

    override fun isEnded(): Boolean = inputEnded && outputBuffer === EMPTY_BUFFER

    @Deprecated("Deprecated in AudioProcessor")
    override fun flush() {
        outputBuffer = EMPTY_BUFFER
        inputEnded = false
        framesLeft = 0
        mode = MODE_PASS
        holdCount = 0
    }

    @Deprecated("Deprecated in AudioProcessor")
    override fun reset() {
        flush()
        sampleRate = 0
        channelCount = 0
        encoding = C.ENCODING_INVALID
        bytesPerSample = 0
        isActive = false
    }

    private fun replaceOutputBuffer(size: Int): ByteBuffer {
        if (outputBuffer.capacity() < size) {
            outputBuffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        } else {
            outputBuffer.clear()
        }
        return outputBuffer
    }
}
