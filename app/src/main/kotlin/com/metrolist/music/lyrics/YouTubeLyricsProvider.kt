/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.metrolist.innertube.YouTube
import com.metrolist.music.constants.LyricsYouTubeMusicEnabledKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import com.metrolist.innertube.models.WatchEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object YouTubeLyricsProvider : LyricsProvider {
    override val name = "YouTube Music"

    override fun isEnabled(context: Context) = context.dataStore[LyricsYouTubeMusicEnabledKey] ?: true

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val nextResult = YouTube.next(WatchEndpoint(videoId = id)).getOrThrow()
            val endpoint = nextResult.lyricsEndpoint
                ?: throw IllegalStateException("Lyrics endpoint not found")
            // Time-synced (LyricFind) lyrics when YouTube has them; its plain text otherwise.
            val synced = YouTube.syncedLyrics(endpoint).getOrNull()?.takeIf { it.isNotBlank() }
            Result.success(
                synced ?: YouTube.lyrics(endpoint).getOrThrow()
                    ?: throw IllegalStateException("Lyrics unavailable")
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }
}
