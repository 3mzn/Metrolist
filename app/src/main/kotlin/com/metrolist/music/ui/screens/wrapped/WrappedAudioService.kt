/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens.wrapped

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.metrolist.music.R
import com.metrolist.music.constants.AudioQuality
import com.metrolist.music.utils.YTPlayerUtils
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

class WrappedAudioService(
    private val context: Context,
) {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var player: ExoPlayer? = null
    private var playbackJob: Job? = null

    private val _isMuted = MutableStateFlow(false)
    val isMuted = _isMuted.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    private val _errorCount = MutableStateFlow(0L)
    val errorCount = _errorCount.asStateFlow()

    private fun initPlayer() {
        if (player == null) {
            player = ExoPlayer.Builder(context).build().apply {
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        Timber.tag("WrappedAudioService").e(error, "Player error")
                        _errorCount.value += 1
                        _isPlaying.value = false
                        playbackJob?.cancel()
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _isPlaying.value = isPlaying
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) onEnded?.invoke()
                    }
                })
            }
        }
    }

    fun setVolume(volume: Float) {
        player?.volume = volume.coerceIn(0f, 1f)
    }

    fun toggleMute() {
        _isMuted.value = !_isMuted.value
        player?.volume = if (_isMuted.value) 0f else 1f
    }

    suspend fun prepareTrack(songId: String?) {
        initPlayer()
        val songUri = getSongUri(songId)
        withContext(Dispatchers.Main) {
            val mediaItem = MediaItem.Builder()
                .setUri(songUri)
                .setMediaId(songId ?: "fallback")
                .build()
            player?.setMediaItem(mediaItem)
            player?.prepare()
        }
    }

    fun playTrack(songId: String?, startPositionMs: Long = 30_000L) {
        if (player?.currentMediaItem?.mediaId == songId) {
            Timber.tag("WrappedAudioService").d("Track $songId is already loaded or playing.")
            if (player?.isPlaying == false) player?.play()
            return
        }
        playbackJob?.cancel()

        playbackJob = scope.launch {
            try {
                prepareTrack(songId)
                withContext(Dispatchers.Main) {
                    player?.seekTo(startPositionMs)
                    player?.play()
                    player?.volume = if (_isMuted.value) 0f else 1f
                }
            } catch (e: Exception) {
                Timber.tag("WrappedAudioService").e(e, "Error during playback preparation")
            }
        }
    }

    var onEnded: (() -> Unit)? = null

    fun playUri(mediaId: String, uri: Uri, startPositionMs: Long = 0L, volume: Float = 1f) {
        initPlayer()
        player?.setMediaItem(
            MediaItem.Builder().setUri(uri).setMediaId(mediaId).build(),
        )
        player?.prepare()
        if (startPositionMs > 0) player?.seekTo(startPositionMs)
        player?.volume = volume.coerceIn(0f, 1f)
        player?.play()
    }

    /** Resolves (and caches) a song's stream URI without touching this instance's player. */
    suspend fun prepareUri(songId: String): Uri = prepareUri(context, songId)

    private suspend fun getSongUri(songId: String?): Uri {
        val fallbackUri = "android.resource://${context.packageName}/${R.raw.wrapped_theme}".toUri()
        if (songId == null) {
            Timber.tag("WrappedAudio").i("No song ID provided, using fallback audio.")
            return fallbackUri
        }

        return try {
            val audioQuality = context.dataStore.get(com.metrolist.music.constants.AudioQualityKey).let { value ->
                if (value == "VERY_HIGH") AudioQuality.HIGH
                else AudioQuality.entries.find { it.name == value } ?: AudioQuality.AUTO
            }
            val playbackData = withContext(Dispatchers.IO) {
                YTPlayerUtils.playerResponseForPlayback(
                    videoId = songId,
                    audioQuality = audioQuality,
                    connectivityManager = connectivityManager,
                ).getOrNull()
            }
            val streamUrl = playbackData?.streamUrl
            if (streamUrl.isNullOrBlank()) {
                Timber.tag("WrappedAudio")
                    .w("Resolved URL for $songId is null or blank. Using fallback.")
                fallbackUri
            } else {
                streamUrl.toUri()
            }
        } catch (e: Exception) {
            Timber.tag("WrappedAudio").e(e, "Failed to resolve URL for $songId. Using fallback.")
            fallbackUri
        }
    }

    fun pause() {
        player?.pause()
    }

    fun resume() {
        player?.play()
    }

    fun release() {
        playbackJob?.cancel()
        player?.release()
        player = null
        _isPlaying.value = false
        Timber.tag("WrappedAudioService").d("Player released.")
    }

    companion object {
        private val uriCache = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Uri>>()
        private val resolveScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        /**
         * Resolves a song's stream URI once per song (in-flight de-duplicated, cached for the
         * process), without touching any player — the soundtrack's preparation step, mirroring
         * upstream's audio-library prepare. Failures are not cached.
         */
        suspend fun prepareUri(context: Context, songId: String): Uri {
            val deferred =
                uriCache.getOrPut(songId) {
                    resolveScope.async { resolveSongUri(context, songId) }
                }
            return try {
                deferred.await()
            } catch (e: Exception) {
                uriCache.remove(songId, deferred)
                throw e
            }
        }

        private suspend fun resolveSongUri(context: Context, songId: String): Uri {
            val connectivityManager =
                context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val audioQuality = context.dataStore.get(com.metrolist.music.constants.AudioQualityKey).let { value ->
                if (value == "VERY_HIGH") AudioQuality.HIGH
                else AudioQuality.entries.find { it.name == value } ?: AudioQuality.AUTO
            }
            val playbackData =
                withContext(Dispatchers.IO) {
                    YTPlayerUtils.playerResponseForPlayback(
                        videoId = songId,
                        audioQuality = audioQuality,
                        connectivityManager = connectivityManager,
                    ).getOrNull()
                }
            val streamUrl = playbackData?.streamUrl
            if (streamUrl.isNullOrBlank()) {
                throw java.io.IOException("Could not resolve stream URL for $songId")
            }
            return streamUrl.toUri()
        }
    }
}
