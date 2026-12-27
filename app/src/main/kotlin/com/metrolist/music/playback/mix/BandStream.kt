/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

class BandStream(sr: Int, private val onward: () -> Unit = {}) {
    private val hop = (sr / 100).coerceAtLeast(1)
    private val edges = IntArray(BANDS + 1) { b ->
        val f = 80.0 * (5000.0 / 80.0).pow(b.toDouble() / BANDS)
        (f * WINDOW / sr).toInt().coerceIn(1, WINDOW / 2)
    }
    private val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).toFloat() }
    private val re = FloatArray(WINDOW)
    private val im = FloatArray(WINDOW)
    private val buf = FloatArray(WINDOW + max(hop, 1024))
    private var bufLen = 0
    private val chunks = Array(BANDS) { ArrayList<FloatArray>() }
    private var chunkPos = CHUNK_FRAMES
    private var frames = 0

    fun add(pcm: FloatArray, length: Int = pcm.size) {
        var src = 0
        while (src < length) {
            val take = minOf(length - src, buf.size - bufLen)
            System.arraycopy(pcm, src, buf, bufLen, take)
            bufLen += take
            src += take
            var pos = 0
            while (bufLen - pos >= WINDOW + hop) {
                // (Every 5 s of the sound.)
                if (frames % 500 == 0) onward()
                for (i in 0 until WINDOW) { re[i] = buf[pos + i] * hann[i]; im[i] = 0f }
                radix2Fft(re, im)
                if (chunkPos == CHUNK_FRAMES) {
                    for (b in 0 until BANDS) chunks[b].add(FloatArray(CHUNK_FRAMES))
                    chunkPos = 0
                }
                val cIdx = chunks[0].size - 1
                for (b in 0 until BANDS) {
                    var e = 0f
                    for (k in edges[b] until max(edges[b] + 1, edges[b + 1])) e += re[k] * re[k] + im[k] * im[k]
                    chunks[b][cIdx][chunkPos] = ln(e + 1e-6f)
                }
                chunkPos++
                frames++
                pos += hop
            }
            if (pos > 0) {
                val rem = bufLen - pos
                System.arraycopy(buf, pos, buf, 0, rem)
                bufLen = rem
            }
        }
    }

    fun finish(): Array<FloatArray> = Array(BANDS) { b ->
        val dst = FloatArray(frames)
        val list = chunks[b]
        var at = 0
        for (i in list.indices) {
            val seg = list[i]
            val n = minOf(seg.size, frames - at)
            System.arraycopy(seg, 0, dst, at, n)
            at += n
        }
        list.clear()
        dst
    }

    companion object {
        const val CHUNK_FRAMES = 1024
        const val BANDS = 16
        const val WINDOW = 512
    }
}
