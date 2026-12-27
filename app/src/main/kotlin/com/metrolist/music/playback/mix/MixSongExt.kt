/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import androidx.media3.common.MediaItem
import com.metrolist.music.extensions.metadata

/** The album a [MixSong] belongs to, for same-album checks. */
data class MixAlbum(val id: String?)

/** What the engine needs to know about a song from its [MediaItem] alone. */
data class MixSong(
    val durationSec: Int,
    val isLive: Boolean,
    val isEpisode: Boolean,
    val album: MixAlbum?,
)

/**
 * Fork stub for Prism's `MediaItem.toSong()` (which looked the song up in its database):
 * metadata only until the Phase 2 DB lookup. Episode/live flags are therefore best-effort;
 * unset-duration streams are still refused by the engine's own duration checks.
 */
fun MediaItem.toSong(): MixSong? {
    val tagged = metadata
    return MixSong(
        durationSec = tagged?.duration?.takeIf { it > 0 }
            ?: (mediaMetadata.durationMs ?: 0L).div(1000).toInt(),
        isLive = tagged?.duration?.let { it <= 0 } ?: (mediaMetadata.durationMs == null),
        isEpisode = tagged?.isEpisode ?: false,
        album = tagged?.album?.let { MixAlbum(it.id) }
            ?: mediaMetadata.albumTitle?.toString()?.let { MixAlbum(it) },
    )
}

/** Prism's video-mode marker: the item's id when it is a music video, else null. */
val MediaItem.videoModeId: String?
    get() = metadata?.takeIf { it.isVideoSong }?.id

/**
 * Whether a song may cross into the next by their albums ([from] and [to] album ids): not while an album plays through
 * ([albumPlaying]), and with "Keep an album's songs whole" ([keepAlbums], #247) not wherever two of an album's songs
 * meet (a playlist, shuffle, a radio). An album played as a DJ set ([dj]) is a set: it blends.
 */
fun blendsAcrossAlbum(from: String?, to: String?, albumPlaying: Boolean, keepAlbums: Boolean, dj: Boolean): Boolean {
    val sameAlbum = from != null && from == to
    return dj || !(sameAlbum && (albumPlaying || keepAlbums))
}
