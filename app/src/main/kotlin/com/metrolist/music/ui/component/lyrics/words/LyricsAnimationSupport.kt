/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Support definitions ported from upstream Metrolist's shared layer for the
 * word-animation package: the line horizontal padding and deadline helper
 * (ui/components/lyrics/Lines.kt + LyricsDeadlinePosition.kt), the visual-
 * work visibility local (ui/components/VisualWork.kt), the playback
 * animation frame origin/delay (ui/components/PlaybackAnimationFrame.kt),
 * the Android image-shader actuals (ui/utils/CoilImageBitmap.android.kt),
 * and the Android platform constants (utils/PlatformUtils.android.kt:
 * not desktop, no desktop frame pacing). Playback speed becomes a
 * composition local this app provides from the player, instead of upstream
 * Settings.shared.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.ui.component.lyrics.words

import android.graphics.BitmapShader
import android.graphics.Shader
import android.graphics.Shader.TileMode
import android.os.Build
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.TimeSource

/** Upstream `LYRICS_LINE_HORIZONTAL_PADDING` (Lines.kt). */
internal val LYRICS_LINE_HORIZONTAL_PADDING = 12.dp

/** Index of the first deadline strictly after [positionMs] (upstream LyricsDeadlinePosition). */
internal fun nextLyricsDeadlineIndex(
    deadlines: List<Long>,
    positionMs: Long,
): Int {
    val index = deadlines.binarySearch(positionMs)
    return if (index >= 0) index + 1 else -index - 1
}

private val alwaysVisible: StateFlow<Boolean> = MutableStateFlow(true)

/** Upstream `LocalVisualWorkActive`: visibility of the host window for animation work. */
val LocalVisualWorkActive = compositionLocalOf { alwaysVisible }

/** Playback speed for animation pacing; provided by the lyrics line from the player (default realtime). */
val LocalLyricsPlaybackSpeed = compositionLocalOf { 1f }

/** Upstream `playbackAnimationOrigin` (PlaybackAnimationFrame.kt). */
internal val playbackAnimationOrigin = TimeSource.Monotonic.markNow()

/** Upstream `playbackAnimationDelayMillis` (PlaybackAnimationFrame.kt). */
internal fun playbackAnimationDelayMillis(
    nowMillis: Long,
    intervalMillis: Long,
): Long = if (intervalMillis > 0L) intervalMillis - nowMillis.mod(intervalMillis) else 0L

/** Android actuals are false (PlatformUtils.android.kt). */
internal val isDesktop: Boolean = false

/** Android actual is false: desktop-only frame pacing stays off (PlatformUtils.android.kt). */
internal val pacesLyricsFrames: Boolean = false

/** Android actual (CoilImageBitmap.android.kt): no-op on Android. */
internal fun ImageBitmap.markPixelsImmutable() = Unit

/**
 * Android actual (CoilImageBitmap.android.kt): from API 31 ComposeShader
 * rebuilds a default-mode child BitmapShader without the paint's filter
 * flag, so the mask is point-sampled. API 33 can force linear sampling;
 * API 31 and 32 cannot. Older versions filter through the paint.
 */
internal fun ImageBitmap.filteredImageShader(): Shader? =
    when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            BitmapShader(asAndroidBitmap(), TileMode.CLAMP, TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
            }
        }

        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            null
        }

        else -> {
            @Suppress("DEPRECATION")
            BitmapShader(asAndroidBitmap(), TileMode.CLAMP, TileMode.CLAMP)
        }
    }
