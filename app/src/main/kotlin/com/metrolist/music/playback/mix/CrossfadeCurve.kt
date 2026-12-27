/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

/**
 * Crossfade volume curve. Display labels/details are added with the settings UI;
 * the engine logic needs only the names and [gains].
 */
enum class CrossfadeCurve {
    EQUAL_POWER,
    LINEAR,
    S_CURVE,
    DJ_CUT;

    /** The (incoming, outgoing) volumes at [p] (0 … 1) of the way through the blend. */
    fun gains(p: Float): Pair<Float, Float> {
        val x = p.coerceIn(0f, 1f)
        return when (this) {
            EQUAL_POWER -> kotlin.math.sin(x * Math.PI / 2).toFloat() to kotlin.math.cos(x * Math.PI / 2).toFloat()
            LINEAR -> x to 1f - x
            S_CURVE -> (x * x * (3 - 2 * x)).let { it to 1f - it }
            DJ_CUT -> ((x - 0.42f) / 0.16f).coerceIn(0f, 1f).let {
                kotlin.math.sin(it * Math.PI / 2).toFloat() to kotlin.math.cos(it * Math.PI / 2).toFloat()
            }
        }
    }
}
