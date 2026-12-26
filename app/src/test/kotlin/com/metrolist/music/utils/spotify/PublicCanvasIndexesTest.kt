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
 * Response shapes of the two public Canvas indexes, captured from the live
 * services on 2026-12-26 (Spicy Lyrics canvasstore, Aura Music). Parsing is
 * pure so it can be pinned without a network; the repository decides what a
 * null result means (index said "no canvas" vs index unreachable) from the
 * HTTP outcome.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.utils.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicCanvasIndexesTest {
    private val trackId = "7qiZfU4dY1lWllzX7mPBI3"
    private val canvasUrl = "https://canvaz.scdn.co/upload/licensor/3ZBqv9LoqAZkFanJh73zcz/video/a4201a09839c41d291b9b7d43f3e1e30.cnvs.mp4"

    @Test
    fun `spicy returns the indexed canvas url`() {
        val body =
            """{"object":"canvaslist.entries","data":{"$trackId":{"url":"$canvasUrl","thumb":null}}}"""
        assertEquals(canvasUrl, parseSpicyCanvasUrl(body, trackId))
    }

    @Test
    fun `spicy indexes a track with no canvas as json null`() {
        val body = """{"object":"canvaslist.entries","data":{"$trackId":null}}"""
        assertNull(parseSpicyCanvasUrl(body, trackId))
    }

    @Test
    fun `spicy without the track or with garbage yields null`() {
        assertNull(parseSpicyCanvasUrl("""{"data":{}}""", trackId))
        assertNull(parseSpicyCanvasUrl("""{"data":{"other":"x"}}""", trackId))
        assertNull(parseSpicyCanvasUrl("not json", trackId))
        assertNull(parseSpicyCanvasUrl("", trackId))
    }

    @Test
    fun `aura returns canvasUrl`() {
        val body = """{"success":true,"canvasUrl":"$canvasUrl"}"""
        assertEquals(canvasUrl, parseAuraCanvasUrl(body))
    }

    @Test
    fun `aura error body and garbage yield null`() {
        assertNull(parseAuraCanvasUrl("""{"success":false,"error":"No canvas found for provided track(s)"}"""))
        assertNull(parseAuraCanvasUrl("not json"))
        assertNull(parseAuraCanvasUrl(""))
    }

    @Test
    fun `track id shape guard accepts spotify ids only`() {
        assertTrue(SPOTIFY_TRACK_ID_REGEX.matches(trackId))
        assertTrue(SPOTIFY_TRACK_ID_REGEX.matches("0VjIjW4GlUZAMYd2vXMi3b"))
        assertTrue(!SPOTIFY_TRACK_ID_REGEX.matches("too-short"))
        assertTrue(!SPOTIFY_TRACK_ID_REGEX.matches("7qiZfU4dY1lWllzX7mPBI3x"))
        assertTrue(!SPOTIFY_TRACK_ID_REGEX.matches("7qiZfU4dY1lWllzX7mPBI/"))
        assertTrue(!SPOTIFY_TRACK_ID_REGEX.matches("../etc/passwd-12345"))
        assertTrue(!SPOTIFY_TRACK_ID_REGEX.matches(""))
    }
}
