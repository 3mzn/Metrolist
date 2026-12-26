/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import com.metrolist.music.db.entities.LyricsEntity
import com.metrolist.music.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND

/**
 * Chooses which cached per-source lyrics row to display.
 *
 * Order: the listener's picked source for the song, then quality (word-synced >
 * line-synced > plain), then the user's provider order, then most recently fetched.
 */
object LyricsSelection {

    fun isSuccess(row: LyricsEntity): Boolean =
        row.lyrics.isNotBlank() && row.lyrics != LYRICS_NOT_FOUND

    fun isMiss(row: LyricsEntity): Boolean =
        row.lyrics.isBlank() || row.lyrics == LYRICS_NOT_FOUND

    fun pick(
        rows: List<LyricsEntity>,
        chosenProvider: String?,
        orderedProviderNames: List<String>,
    ): LyricsEntity? {
        val successes = rows.filter(::isSuccess)
        if (successes.isEmpty()) {
            // Nothing real cached: surface a not-found row (if any) so the UI keeps its
            // "not found" state, rather than pretending there are no rows at all.
            return rows.firstOrNull { it.lyrics == LYRICS_NOT_FOUND } ?: rows.firstOrNull()
        }
        chosenProvider?.let { chosen ->
            successes.firstOrNull { it.provider == chosen }?.let { return it }
        }
        return successes.maxWithOrNull(
            compareBy<LyricsEntity>(
                { LyricsUtils.getLyricsQuality(it.lyrics) },
                { -orderIndex(it.provider, orderedProviderNames) },
                { it.fetchedAt },
            )
        )
    }

    private fun orderIndex(provider: String, orderedProviderNames: List<String>): Int =
        orderedProviderNames.indexOf(provider).takeIf { it >= 0 } ?: Int.MAX_VALUE
}
