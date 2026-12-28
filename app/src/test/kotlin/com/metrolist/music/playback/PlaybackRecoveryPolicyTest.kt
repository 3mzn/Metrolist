package com.metrolist.music.playback

import android.app.Application
import androidx.media3.common.PlaybackException
import com.metrolist.music.utils.YTPlayerUtils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Upstream #7 playback-recovery policy: network-wait give-up limits, healthy-playback re-arm,
 * the consecutive-failure budget, which error codes drop bad entries, and the per-client
 * failure exclusion used when re-resolving a rejected stream.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class PlaybackRecoveryPolicyTest {

    @After
    fun tearDown() {
        YTPlayerUtils.clearClientFailures()
    }

    @Test
    fun `network wait limit is 2 minutes if the song never started, 10 if it was playing`() {
        assertEquals(120_000L, MusicService.networkWaitLimitMs(hadProgress = false))
        assertEquals(600_000L, MusicService.networkWaitLimitMs(hadProgress = true))
    }

    @Test
    fun `network wait gives up exactly at the limit`() {
        assertFalse(MusicService.shouldGiveUpWaitingForNetwork(119_999L, hadProgress = false))
        assertTrue(MusicService.shouldGiveUpWaitingForNetwork(120_000L, hadProgress = false))
        assertFalse(MusicService.shouldGiveUpWaitingForNetwork(599_999L, hadProgress = true))
        assertTrue(MusicService.shouldGiveUpWaitingForNetwork(600_000L, hadProgress = true))
    }

    @Test
    fun `counters re-arm after 30 seconds healthy and skip budget is 3`() {
        assertEquals(30_000L, MusicService.HEALTHY_REARM_MS)
        assertEquals(3, MusicService.MAX_CONSECUTIVE_ERR)
    }

    @Test
    fun `decoding error codes drop bad entries, network and remote errors do not`() {
        assertTrue(PlaybackException.ERROR_CODE_DECODING_FAILED in MusicService.DECODING_ERROR_CODES)
        assertTrue(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED in MusicService.DECODING_ERROR_CODES)
        assertTrue(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED in MusicService.DECODING_ERROR_CODES)
        assertFalse(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED in MusicService.DECODING_ERROR_CODES)
        assertFalse(PlaybackException.ERROR_CODE_REMOTE_ERROR in MusicService.DECODING_ERROR_CODES)
        assertFalse(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS in MusicService.DECODING_ERROR_CODES)
    }

    @Test
    fun `failed client is excluded for that video only, any client`() {
        YTPlayerUtils.markClientFailed("video1", "TVHTML5")

        assertTrue(YTPlayerUtils.hasRecentClientFailure("video1", "TVHTML5"))
        assertFalse(YTPlayerUtils.hasRecentClientFailure("video1", "WEB_REMIX"))
        assertFalse(YTPlayerUtils.hasRecentClientFailure("video2", "TVHTML5"))
    }

    @Test
    fun `clearing client failures re-admits every client`() {
        YTPlayerUtils.markClientFailed("video1", "WEB_REMIX")
        YTPlayerUtils.markClientFailed("video1", "ANDROID_VR")

        YTPlayerUtils.clearClientFailures()

        assertFalse(YTPlayerUtils.hasRecentClientFailure("video1", "WEB_REMIX"))
        assertFalse(YTPlayerUtils.hasRecentClientFailure("video1", "ANDROID_VR"))
    }

    @Test
    fun `web remix failure helpers delegate to the general client failures`() {
        YTPlayerUtils.markWebRemixFailed("video9")

        assertTrue(YTPlayerUtils.hasRecentClientFailure("video9", "WEB_REMIX"))

        YTPlayerUtils.clearWebRemixFailures()

        assertFalse(YTPlayerUtils.hasRecentClientFailure("video9", "WEB_REMIX"))
    }
}
