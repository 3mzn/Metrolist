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
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * ---------------------------------------------------------------------------
 * The no-login Canvas identity gate, ported from upstream
 * `DirectCanvasProvider.matches` / `trustedMedia`. A wrong track ID fetches a
 * different song's Canvas from a public index, so the rejection cases matter
 * as much as the acceptance ones. See CanvasTrackMatcher.kt.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.utils.spotify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasTrackMatcherTest {
    private fun matches(
        title: String = "Blinding Lights",
        artist: String = "The Weeknd",
        album: String? = "After Hours",
        durationMs: Long? = 202_000,
        foundTitle: String? = "Blinding Lights",
        foundArtist: String? = "The Weeknd",
        foundAlbum: String? = "After Hours",
        foundDurationMs: Long? = 202_000,
        primaryArtist: String? = null,
        foundPrimaryArtist: String? = null,
    ) =
        matchesCanvasTrack(
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            foundTitle = foundTitle,
            foundArtist = foundArtist,
            foundAlbum = foundAlbum,
            foundDurationMs = foundDurationMs,
            primaryArtist = primaryArtist,
            foundPrimaryArtist = foundPrimaryArtist,
        )

    @Test
    fun `identical metadata matches`() {
        assertTrue(matches())
    }

    @Test
    fun `a different song by the same artist is rejected`() {
        assertFalse(matches(foundTitle = "Save Your Tears"))
    }

    @Test
    fun `a different artist is rejected even with the same title`() {
        assertFalse(matches(foundArtist = "Some Cover Band", foundPrimaryArtist = "Some Cover Band"))
    }

    @Test
    fun `primary artist matches when the found track lists fewer artists`() {
        assertTrue(
            matches(
                artist = "The Weeknd, Ariana Grande",
                foundArtist = "The Weeknd",
                primaryArtist = "The Weeknd",
                foundPrimaryArtist = "The Weeknd",
            ),
        )
    }

    @Test
    fun `primary artist mismatch is rejected when full sets differ`() {
        assertFalse(
            matches(
                artist = "The Weeknd, Ariana Grande",
                foundArtist = "Ariana Grande",
                primaryArtist = "The Weeknd",
                foundPrimaryArtist = "Ariana Grande",
            ),
        )
    }

    @Test
    fun `duration more than ten seconds out is rejected`() {
        assertFalse(matches(foundDurationMs = 202_000 + 11_000))
        assertFalse(matches(foundDurationMs = 202_000 - 11_000))
    }

    @Test
    fun `duration within ten seconds matches`() {
        assertTrue(matches(foundDurationMs = 202_000 + 10_000))
        assertTrue(matches(foundDurationMs = 202_000 - 9_000))
    }

    @Test
    fun `unknown duration on either side never rejects`() {
        assertTrue(matches(foundDurationMs = null))
        assertTrue(matches(durationMs = null, foundDurationMs = 999_000))
        assertTrue(matches(durationMs = 0, foundDurationMs = 999_000))
    }

    @Test
    fun `a different album is rejected when both sides know it`() {
        assertFalse(matches(foundAlbum = "Dawn FM"))
    }

    @Test
    fun `unknown album on either side never rejects`() {
        assertTrue(matches(foundAlbum = null))
        assertTrue(matches(album = null, foundAlbum = "Anything"))
        assertTrue(matches(album = "  ", foundAlbum = "Anything"))
    }

    @Test
    fun `accents are folded before comparing`() {
        assertTrue(
            matches(
                title = "Formation",
                artist = "Beyoncé",
                foundTitle = "Formation",
                foundArtist = "Beyonce",
                foundPrimaryArtist = "Beyonce",
                primaryArtist = "Beyoncé",
            ),
        )
    }

    @Test
    fun `feat words do not break the artist comparison`() {
        assertTrue(
            matches(
                artist = "Calvin Harris feat. Rihanna",
                foundArtist = "Calvin Harris, Rihanna",
            ),
        )
    }

    @Test
    fun `blank requested artist never matches`() {
        assertFalse(matches(artist = ""))
        assertFalse(matches(foundArtist = null))
    }

    // ------------------------------------------------------------ trusted URL

    @Test
    fun `spotify CDN https urls are trusted`() {
        assertTrue(isTrustedCanvasUrl("https://canvaz.scdn.co/upload/licensor/x/video/y.cnvs.mp4"))
        assertTrue(isTrustedCanvasUrl("https://scdn.co/video.mp4"))
        assertTrue(isTrustedCanvasUrl("https://CANVAZ.SCDN.CO/video.mp4"))
        assertTrue(isTrustedCanvasUrl("https://canvaz.scdn.co:443/video.mp4"))
    }

    @Test
    fun `anything off the spotify CDN is rejected`() {
        assertFalse(isTrustedCanvasUrl(null))
        assertFalse(isTrustedCanvasUrl(""))
        assertFalse(isTrustedCanvasUrl("not a url"))
        assertFalse(isTrustedCanvasUrl("http://canvaz.scdn.co/video.mp4"))
        assertFalse(isTrustedCanvasUrl("https://canvaz.scdn.co:8443/video.mp4"))
        assertFalse(isTrustedCanvasUrl("https://user@canvaz.scdn.co/video.mp4"))
        assertFalse(isTrustedCanvasUrl("https://user:pass@canvaz.scdn.co/video.mp4"))
        assertFalse(isTrustedCanvasUrl("https://evil-scdn.co/video.mp4"))
        assertFalse(isTrustedCanvasUrl("https://scdn.co.evil.example/video.mp4"))
        assertFalse(isTrustedCanvasUrl("https://example.com/video.mp4"))
    }
}
