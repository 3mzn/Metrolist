/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import com.metrolist.music.db.entities.LyricsEntity
import com.metrolist.music.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import com.metrolist.music.db.entities.LyricsEntity.Companion.USER_PROVIDER

/** How closely a lyrics text is timed. Ordering is the priority order. */
enum class LyricsTimingKind {
    UNSYNCED,
    LINE_SYNCED,
    WORD_SYNCED,
}

/**
 * Upstream Metrolist's lyrics selection rules (`LyricsRepository.prefersLyrics`),
 * adapted to this fork's per-name provider order. Pure logic, unit-tested.
 *
 * - The listener's own lyrics (`User`) always win, and are never displaced.
 * - With the "prefer word-synced" setting ON (upstream default), timing quality
 *   decides first: word-synced > line-synced > unsynced.
 * - With it OFF, any synced lyrics beat unsynced ones, then provider order decides.
 * - Remaining ties go to the better-ranked provider in the user's order, then
 *   to the better timing kind.
 */
object LyricsPriority {
    /**
     * Timing kind from the PARSED entries (upstream `lyricsTimingKind`). Parsing
     * matters now that rows can hold MLX documents: raw-text pattern checks
     * would call every MLX document word-synced, since its timestamps contain
     * colons and angle brackets.
     */
    fun timingKind(lyrics: String): LyricsTimingKind {
        if (lyrics.isBlank() || lyrics == LYRICS_NOT_FOUND) return LyricsTimingKind.UNSYNCED
        val entries = runCatching { LyricsUtils.parseLyrics(lyrics) }.getOrDefault(emptyList())
        return timingKind(entries)
    }

    fun timingKind(entries: List<LyricsEntry>): LyricsTimingKind {
        if (entries.any { entry -> entry.words.orEmpty().any { !it.isLineTimed && it.endTime > it.startTime } }) {
            return LyricsTimingKind.WORD_SYNCED
        }
        val lines = entries.filter { it.text.isNotBlank() || !it.backgroundText.isNullOrBlank() || !it.words.isNullOrEmpty() }
        val hasLineTiming =
            if (lines.size == 1) {
                lines.single().let { it.time > 0L || (it.endTime ?: 0L) > 0L }
            } else {
                lines.any { it.time != lines.first().time }
            }
        return if (hasLineTiming) LyricsTimingKind.LINE_SYNCED else LyricsTimingKind.UNSYNCED
    }

    fun isSuccess(row: LyricsEntity): Boolean =
        row.lyrics.isNotBlank() && row.lyrics != LYRICS_NOT_FOUND

    fun isMiss(row: LyricsEntity): Boolean =
        row.lyrics.isBlank() || row.lyrics == LYRICS_NOT_FOUND

    fun isUserProvider(provider: String?): Boolean =
        provider == USER_PROVIDER || provider == "METROLIST_LOCAL" || provider == "Local"

    /** Rows automatic fetching must never overwrite: picked, legacy-protected, or carrying the listener's own text. */
    fun isProtected(row: LyricsEntity?): Boolean =
        row != null &&
            (row.isUserSelected || row.isLegacyProtected || !row.userLyrics.isNullOrBlank() || isUserProvider(row.provider))

    /** What the player should show for [row]: the listener's own lyrics when present, else the saved copy. */
    fun displayText(row: LyricsEntity): String =
        row.userLyrics?.takeIf { it.isNotBlank() } ?: row.lyrics

    fun providerIndex(
        provider: String?,
        orderedNames: List<String>,
    ): Int = orderedNames.indexOf(provider).takeIf { it >= 0 } ?: Int.MAX_VALUE

    /**
     * Whole-text usability gate for a provider answer (upstream `usableProviderLyrics`):
     * at least one real line, and not placeholder filler.
     */
    private val placeholderLine = Regex("(?:test|sample|placeholder) (?:line|lyrics?)(?: \\d+)?[.!]?", RegexOption.IGNORE_CASE)

    fun isUsableLyrics(text: String): Boolean {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
        return lines.isNotEmpty() && !lines.all { placeholderLine.matches(it) }
    }

    /** Whether [candidate] should replace [current] on screen, upstream `prefersLyrics` rules. */
    fun prefers(
        candidate: LyricsEntity,
        current: LyricsEntity,
        orderedNames: List<String>,
        preferWordSynced: Boolean,
    ): Boolean {
        val candidateUser = isUserProvider(candidate.provider)
        val currentUser = isUserProvider(current.provider)
        if (candidateUser && !currentUser) return true
        if (currentUser && !candidateUser) return false

        val candidateTiming = timingKind(candidate.lyrics)
        val currentTiming = timingKind(current.lyrics)
        if (preferWordSynced && candidateTiming != currentTiming) return candidateTiming > currentTiming
        if ((candidateTiming == LyricsTimingKind.UNSYNCED) != (currentTiming == LyricsTimingKind.UNSYNCED)) {
            return candidateTiming != LyricsTimingKind.UNSYNCED
        }
        val candidatePriority = providerIndex(candidate.provider, orderedNames)
        val currentPriority = providerIndex(current.provider, orderedNames)
        if (candidatePriority != currentPriority) return candidatePriority < currentPriority
        return candidateTiming > currentTiming
    }
}
