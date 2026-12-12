/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.wallpaper

/**
 * Normalised positions of the small white snare strobes. All sit in the empty bands of
 * the measured four-widget layout: above the partner widget, in the gutter between
 * the 4×2 and 2×2 rows, and in the left/right margins. Anything drawn under a widget
 * is simply hidden by the launcher.
 */
object HomeEffects {

    /**
     * Normalised positions of the small white strobes.
     */
    val STROBE_ANCHORS: List<Pair<Float, Float>> = listOf(
        0.15f to 0.12f,
        0.85f to 0.12f,
        0.035f to 0.36f,
        0.965f to 0.36f,
        0.035f to 0.65f,
        0.965f to 0.65f,
    )
}
