/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One band of a parametric EQ, in EqualizerAPO / AutoEq terms. */
data class EqFilter(val type: Type, val hz: Double, val gainDb: Double, val q: Double) {
    enum class Type { PEAK, LOW_SHELF, HIGH_SHELF, LOW_PASS, HIGH_PASS }
}

/** A biquad's coefficients (normalized by a0), RBJ Audio EQ Cookbook. */
class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    /** Gain in dB at [hz] for a sample rate [rate]: for tests and drawing the curve. */
    fun responseDb(hz: Double, rate: Int): Double {
        val w = 2 * PI * hz / rate
        val cw = cos(w); val sw = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = b0 + b1 * cw + b2 * c2; val ni = -(b1 * sw + b2 * s2)
        val dr = 1 + a1 * cw + a2 * c2; val di = -(a1 * sw + a2 * s2)
        return 20 * log10(hypot(nr, ni) / hypot(dr, di))
    }

    companion object {
        /** [f] at a sample rate [rate], its gain scaled by [strength] (0..1). Null when it can't be applied there. */
        fun of(f: EqFilter, rate: Int, strength: Double = 1.0): Biquad? {
            // A band at or past the top of what this sample rate can carry can't be drawn there.
            if (f.hz >= rate * 0.49) return null
            val gain = f.gainDb * strength
            val a = 10.0.pow(gain / 40)
            val w0 = 2 * PI * f.hz / rate
            val cw = cos(w0)
            val alpha = sin(w0) / (2 * f.q)
            val (b0, b1, b2, a0, a1, a2) = when (f.type) {
                EqFilter.Type.PEAK -> listOf(1 + alpha * a, -2 * cw, 1 - alpha * a, 1 + alpha / a, -2 * cw, 1 - alpha / a)
                EqFilter.Type.LOW_SHELF -> {
                    val s = 2 * sqrt(a) * alpha
                    listOf(a * ((a + 1) - (a - 1) * cw + s), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - s),
                        (a + 1) + (a - 1) * cw + s, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - s)
                }
                EqFilter.Type.HIGH_SHELF -> {
                    val s = 2 * sqrt(a) * alpha
                    listOf(a * ((a + 1) + (a - 1) * cw + s), -2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) + (a - 1) * cw - s),
                        (a + 1) - (a - 1) * cw + s, 2 * ((a - 1) - (a + 1) * cw), (a + 1) - (a - 1) * cw - s)
                }
                // Pass filters aren't scaled by strength (half a cut-off doesn't mean anything); at 0 they're left out.
                EqFilter.Type.LOW_PASS -> if (strength <= 0) return null else
                    listOf((1 - cw) / 2, 1 - cw, (1 - cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
                EqFilter.Type.HIGH_PASS -> if (strength <= 0) return null else
                    listOf((1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
            }
            return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        private operator fun <T> List<T>.component6() = this[5]
    }
}
