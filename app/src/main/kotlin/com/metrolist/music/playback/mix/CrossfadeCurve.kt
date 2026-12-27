/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import androidx.annotation.StringRes
import com.metrolist.music.R

/** Crossfade volume curve: display label/detail plus the gain law itself. */
enum class CrossfadeCurve(
    @StringRes val labelRes: Int,
    @StringRes val detailRes: Int,
) {
    EQUAL_POWER(R.string.smooth, R.string.equal_power_the_loudness_holds_all),
    LINEAR(R.string.straight, R.string.one_goes_down_as_the_other),
    S_CURVE(R.string.gentle, R.string.slow_at_both_ends_quicker_in),
    DJ_CUT(R.string.dj_cut, R.string.both_play_at_full_then_a);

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
