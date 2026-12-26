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
 * Pins the anonymous-mint TOTP against independently computed values
 * (same algorithm computed outside Kotlin). If the key derivation ever
 * drifts from spotlib's, Spotify answers 400 to the anonymous mint and
 * signed-out Canvas silently stops - this test is what catches that
 * before a device does.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.spotify.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifyAnonymousTotpTest {
    @Test
    fun `code matches the reference computation at counter zero`() {
        assertEquals("204513", SpotifyAnonymousTotp.code(0L))
    }

    @Test
    fun `code matches the reference computation at a fixed timestamp`() {
        // 1_700_000_000_000 ms -> counter 56_666_666 (30s period).
        assertEquals("371599", SpotifyAnonymousTotp.code(1_700_000_000_000L))
    }

    @Test
    fun `version is the embedded-secret version spotlib ships`() {
        assertEquals(61, SpotifyAnonymousTotp.VERSION)
    }
}
