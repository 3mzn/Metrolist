/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Lyprio is upstream's first-ranked lyrics source, but it needs a server
 * base URL and HMAC signing key from upstream's build config
 * (`LyprioLyricsProvider.createOrNull(BuildConfig.LYPRIO_BASE_URL,
 * BuildConfig.LYPRIO_HMAC_KEY)`), which public builds ship empty - so
 * upstream's own provider is unavailable there too. This fork has no
 * endpoint/key either, so Lyprio is present in the registry and order but
 * disabled: it never issues a request and never fails a lookup. Porting
 * the full signed/polling client waits until an endpoint + key exist to
 * configure it with.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.lyrics

import android.content.Context

object LyprioLyricsProvider : LyricsProvider {
    override val name = "Lyprio"

    override fun isEnabled(context: Context): Boolean = false

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> = Result.failure(IllegalStateException("Lyprio is not configured in this build"))
}
