/*
 * Spotify Canvas support in Metrolist.
 *
 * Copyright (C) 2026 The Metrolist Group
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, using
 * the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * ---------------------------------------------------------------------------
 * Ported from upstream Metrolist's `DirectCanvasProvider.matches()` /
 * `trustedMedia()` (shared/.../api/artwork/DirectCanvasProvider.kt), which
 * exists for the no-login Canvas path: when the track ID comes from an
 * anonymous search, the ID is only trustworthy if the found track really is
 * the song the user is playing. A wrong ID would fetch a different song's
 * Canvas from a public index, so the match is deliberately strict.
 *
 * Per the 2026-12-26 user decision this matcher gates BOTH the anonymous
 * and the logged-in search. That supersedes the previous SimpMusic
 * verbatim candidate selection in SpotifyCanvasRepository (spec 14.1e),
 * whose duration branch compared milliseconds against seconds and always
 * fell through to the first search hit.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.utils.spotify

import java.net.URI
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Whether a Spotify search result is confidently the same song as the one requested.
 *
 * Ported from upstream `DirectCanvasProvider.matches`. Artist must match exactly
 * (either the full requested artist word-set against all found artists, or the
 * primary artist against the first found artist); title word similarity must be
 * at least 0.75; duration, when both sides know it, must be within 10 seconds;
 * album, when both sides know it, must have word similarity at least 0.5.
 * Missing album/duration on either side never rejects a candidate.
 */
internal fun matchesCanvasTrack(
    title: String,
    artist: String,
    album: String?,
    durationMs: Long?,
    foundTitle: String?,
    foundArtist: String?,
    foundAlbum: String?,
    foundDurationMs: Long?,
    primaryArtist: String? = null,
    foundPrimaryArtist: String? = null,
): Boolean {
    fun words(value: String?): Set<String> =
        Normalizer
            .normalize(value.orEmpty(), Normalizer.Form.NFKD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() && it !in setOf("feat", "ft", "featuring", "official", "video", "audio") }
            .toSet()

    fun similarity(
        left: String?,
        right: String?,
    ): Double {
        val a = words(left)
        val b = words(right)
        return if (a.isEmpty() || b.isEmpty()) 0.0 else a.intersect(b).size.toDouble() / maxOf(a.size, b.size)
    }

    val requestedArtist = words(artist)
    val actualArtist = words(foundArtist)
    val requestedPrimary = words(primaryArtist)
    val actualPrimary = words(foundPrimaryArtist)
    val completeMatch = requestedArtist == actualArtist
    val primaryMatch = requestedPrimary.isNotEmpty() && requestedPrimary == actualPrimary
    if (requestedArtist.isEmpty() || !(completeMatch || primaryMatch)) return false
    return similarity(title, foundTitle) >= 0.75 &&
        (durationMs == null || durationMs <= 0 || foundDurationMs == null || abs(durationMs - foundDurationMs) <= 10_000) &&
        (album.isNullOrBlank() || foundAlbum.isNullOrBlank() || similarity(album, foundAlbum) >= 0.5)
}

/**
 * Whether [url] is safe to hand to the player/cache as a Canvas: HTTPS on
 * port 443, no embedded credentials, host `scdn.co` or a subdomain of it.
 *
 * Ported from upstream `DirectCanvasProvider.trustedMedia`. Public canvas
 * indexes are third-party servers; without this check an index (or anyone
 * who compromises one) could feed arbitrary URLs into the player.
 */
internal fun isTrustedCanvasUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val parsed = runCatching { URI(url) }.getOrNull() ?: return false
    if (!parsed.scheme.equals("https", ignoreCase = true)) return false
    if (parsed.userInfo != null) return false
    // URI reports -1 when no port is written; HTTPS default port 443 is the only other accept.
    if (parsed.port != -1 && parsed.port != 443) return false
    val host = parsed.host?.lowercase(Locale.ROOT) ?: return false
    return host == "scdn.co" || host.endsWith(".scdn.co")
}
