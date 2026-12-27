/**
 * Ported from Prism (https://github.com/Yigder/Prism) at tag v1.9.1 (6a3a8ec90).
 * Licensed under GPL-3.0-or-later.
 */

package com.metrolist.music.playback.mix

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether two songs may blend by their albums (Prism #247): an album playing through stays gapless; with
 * "keep albums whole" on, two of an album's songs never blend wherever they meet; a DJ set always blends. */
class BlendsAcrossAlbumTest {
    @Test fun anAlbumPlayingThroughStaysGapless() {
        assertFalse(blendsAcrossAlbum("a", "a", albumPlaying = true, keepAlbums = false, dj = false))
        assertTrue(blendsAcrossAlbum("a", "b", albumPlaying = true, keepAlbums = false, dj = false))
    }

    @Test fun keepAlbumsWholeRefusesAnywhere() {
        assertFalse(blendsAcrossAlbum("a", "a", albumPlaying = false, keepAlbums = true, dj = false))
    }

    @Test fun aPlaylistPairBlendsByDefault() {
        assertTrue(blendsAcrossAlbum("a", "a", albumPlaying = false, keepAlbums = false, dj = false))
    }

    @Test fun aDjSetBlendsAcrossAnAlbum() {
        assertTrue(blendsAcrossAlbum("a", "a", albumPlaying = true, keepAlbums = true, dj = true))
    }

    @Test fun unknownAlbumsBlend() {
        assertTrue(blendsAcrossAlbum(null, null, albumPlaying = true, keepAlbums = true, dj = false))
        assertTrue(blendsAcrossAlbum("a", null, albumPlaying = true, keepAlbums = true, dj = false))
    }
}
