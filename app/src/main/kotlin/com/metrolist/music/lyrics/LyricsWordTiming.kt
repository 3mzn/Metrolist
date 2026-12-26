/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import java.text.Normalizer
import kotlin.math.abs

/**
 * Lines up word-by-word timings with the same song's line-timed lyrics. Word sources
 * are timed to their own master's audio; some copies start a little sooner or later,
 * which shows as every line disagreeing by one steady amount. When that difference
 * is consistent, [offsetAgainst] finds it and [shifted] moves the words by it.
 * Adapted from Prism's WordTiming (GPL-3.0).
 */
object LyricsWordTiming {
    /** How many lines must match, and what share of the word-timed lines, to trust a difference. */
    private const val MIN_MATCHES = 6
    private const val MIN_MATCHED_SHARE = 0.4
    /** How far the matched lines may scatter round their difference (median absolute deviation), in ms. */
    private const val MAX_SPREAD_MS = 250L
    /** Smaller differences are left alone: line stamps lead the singing on purpose. */
    const val MIN_SHIFT_MS = 400L
    /** Larger ones aren't the same recording. */
    const val MAX_SHIFT_MS = 30_000L
    private const val LOOK_AHEAD = 4

    /**
     * How much later [words]' lines come than the same lines in the line-timed
     * [reference], when they agree on one steady difference; null when they don't.
     */
    fun offsetAgainst(words: List<LyricsEntry>, reference: List<LyricsEntry>): Long? {
        val mine = words.filter { !it.isBackground && it.text.isNotBlank() && it.time >= 0 && key(it.text).isNotEmpty() }
        val theirs = reference.filter { !it.isBackground && it.text.isNotBlank() && it.time >= 0 && key(it.text).isNotEmpty() }
        if (mine.size < MIN_MATCHES || theirs.isEmpty()) return null
        val diffs = ArrayList<Long>()
        var from = 0
        for (line in mine) {
            val k = key(line.text)
            val at = (from until minOf(theirs.size, from + LOOK_AHEAD))
                .firstOrNull { same(k, key(theirs[it].text)) } ?: continue
            diffs += line.time - theirs[at].time
            from = at + 1
        }
        if (diffs.size < MIN_MATCHES || diffs.size < mine.size * MIN_MATCHED_SHARE) return null
        val median = median(diffs)
        val spread = median(diffs.map { abs(it - median) })
        if (spread > MAX_SPREAD_MS || abs(median) < MIN_SHIFT_MS || abs(median) > MAX_SHIFT_MS) return null
        return median
    }

    /**
     * Share of [words]' lines found in the line-timed [reference] (nearly word for
     * word), or null when they can't be compared. Below 0.4 the word lyrics are
     * another song's.
     */
    fun linesInCommon(words: List<LyricsEntry>, reference: List<LyricsEntry>): Double? {
        fun lineKey(e: LyricsEntry) = key(e.text).joinToString(" ")
        val mine = words.filter { !it.isBackground && it.text.isNotBlank() }.map(::lineKey).filter { it.length >= 2 }
        val theirs = reference.filter { !it.isBackground && it.text.isNotBlank() }.map(::lineKey).filter { it.length >= 2 }
        if (mine.size < 4 || theirs.size < 4) return null
        val theirBigrams = theirs.map { bigrams(it) }
        val found = mine.count { m ->
            val b = bigrams(m)
            theirBigrams.any { diceScore(b, it) >= 0.6 } ||
                (m.length >= 4 && theirs.any { it.contains(m) }) ||
                theirs.filter { it.length >= 4 }.any { m.contains(it) }
        }
        return found.toDouble() / mine.size
    }

    /** [entries] moved [byMs] later (earlier when negative), words included, clamped at 0. */
    fun shifted(entries: List<LyricsEntry>, byMs: Long): List<LyricsEntry> {
        if (byMs == 0L) return entries
        fun t(ms: Long) = if (ms < 0) ms else (ms + byMs).coerceAtLeast(0)
        fun w(list: List<WordTimestamp>) = list.map {
            it.copy(
                startTime = millisecondsToSeconds(t((it.startTime * 1000).toLong())),
                endTime = millisecondsToSeconds(t((it.endTime * 1000).toLong())),
            )
        }
        return entries.map { entry ->
            entry.copy(
                time = t(entry.time),
                words = entry.words?.let(::w),
            )
        }
    }

    private fun millisecondsToSeconds(ms: Long): Double = ms / 1000.0

    private fun key(text: String): List<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(ACCENTS, "")
            .split(NOT_WORD)
            .filter { it.isNotEmpty() }

    private fun same(a: List<String>, b: List<String>): Boolean {
        if (a == b) return true
        if (a.size < 3 || b.size < 3) return false
        val shared = a.toSet().intersect(b.toSet()).size
        return shared >= 0.8 * maxOf(a.toSet().size, b.toSet().size)
    }

    private fun median(values: List<Long>): Long {
        val sorted = values.sorted()
        return if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
    }

    private fun bigrams(s: String): Map<String, Int> =
        if (s.length < 2) mapOf(s to 1) else s.windowed(2).groupingBy { it }.eachCount()

    private fun diceScore(a: Map<String, Int>, b: Map<String, Int>): Double {
        val shared = a.entries.sumOf { (k, n) -> minOf(n, b[k] ?: 0) }
        val total = a.values.sum() + b.values.sum()
        return if (total == 0) 0.0 else 2.0 * shared / total
    }

    private val ACCENTS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
}
