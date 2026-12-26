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
 * Order: the listener's picked source for the song, then the user's provider
 * order, then quality (word-synced > line-synced > plain), then most recently
 * fetched. The provider order outranks quality on purpose (2026-12-26 user
 * decision): a correct line-synced result from the source the user ranked
 * first must not be displaced mid-song by a word-synced result from a source
 * they ranked lower - quality-first did exactly that (a wrong KuGou word-
 * synced row silently replaced a correct BetterLyrics one). Quality still
 * breaks ties between sources the order does not separate (e.g. both absent
 * from the saved order).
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
        return successes.minWithOrNull(
            compareBy<LyricsEntity>(
                { orderIndex(it.provider, orderedProviderNames) },
                { -LyricsUtils.getLyricsQuality(it.lyrics) },
                { -it.fetchedAt },
            )
        )
    }

    private fun orderIndex(provider: String, orderedProviderNames: List<String>): Int =
        orderedProviderNames.indexOf(provider).takeIf { it >= 0 } ?: Int.MAX_VALUE
}
