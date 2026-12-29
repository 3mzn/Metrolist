/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db.entities

import java.time.LocalDateTime

/**
 * Per-song play aggregates derived from the event table (no dedicated columns exist):
 * how many recorded plays a song has, and when its newest recorded play was.
 * Songs without any event row are absent from the stats list (treated as unplayed).
 */
data class SongPlayStat(
    val songId: String,
    val playCount: Long,
    val lastPlayedAt: LocalDateTime?,
)

/** Per-album aggregates over the album's songs (via song_album_map). */
data class AlbumPlayStat(
    val albumId: String,
    val totalPlayTime: Long,
    val lastPlayedAt: LocalDateTime?,
)

/** Per-playlist aggregates over its songs (via playlist_song_map). */
data class PlaylistPlayStat(
    val playlistId: String,
    val totalPlayTime: Long,
    val lastPlayedAt: LocalDateTime?,
)

/** Per-artist total listening time over its songs (via song_artist_map). */
data class ArtistPlayStat(
    val artistId: String,
    val totalPlayTime: Long,
)

/** One song's aggregated history in a period (upstream HistoryStatGroup, fork-adapted: no snapshot fields). */
data class HistoryStatGroup(
    val songId: String,
    val title: String,
    val artists: String,
    val album: String?,
    val albumId: String?,
    val thumbnailUrl: String?,
    val duration: Int?,
    val playCount: Int,
    val playTimeMs: Long,
    val measuredPlayCount: Int,
    val lastEventId: Long,
    val lastPlayedAt: LocalDateTime,
)

/** A song's credited artist (catalog row) used for artist statistics and Last.fm matching. */
data class HistoryArtistCredit(
    val songId: String,
    val id: String,
    val name: String,
    val thumbnailUrl: String?,
)

/** A day or hour bucket of play counts. */
data class HistoryBucket(
    val bucket: String,
    val playCount: Int,
)

/** A single measured play, for longest-session computation. */
data class HistoryPlay(
    val timestamp: LocalDateTime,
    val playTime: Long,
    val utcOffsetMinutes: Int?,
)

/** Title + credited artists of a podcast episode song, used to keep episode scrobbles out of Wrapped. */
data class HistoryEpisodeKey(
    val title: String,
    val artists: String,
)
