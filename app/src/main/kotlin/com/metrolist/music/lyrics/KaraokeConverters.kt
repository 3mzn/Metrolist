/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import com.metrolist.lyricsmatch.LyricsCredits
import java.util.Locale

/**
 * Converts word-timed karaoke formats (NetEase YRC, QQ QRC) into the rich-sync
 * enhanced-LRC string [LyricsUtils.parseLyrics] already understands:
 * `[mm:ss.cc]<mm:ss.cc>word <mm:ss.cc>word …`. Syllables are glued back into
 * words (a word ends where a syllable ends in a space). Adapted from Prism's
 * WordFormat (GPL-3.0).
 */
internal object KaraokeConverters {

    private val LINE_HEAD = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val YRC_TOKEN = Regex("\\((\\d+),(\\d+),-?\\d+\\)")
    private val QRC_TOKEN = Regex("\\((\\d+),(\\d+)\\)")

    fun formatLrcTime(ms: Long): String {
        val cs = ms / 10
        return "%02d:%02d.%02d".format(Locale.ROOT, cs / 6000, (cs / 100) % 60, cs % 100)
    }

    /** YRC (NetEase): `[start,dur](absStart,dur,0)text(absStart,dur,0)text…` */
    fun yrcToRichSync(body: String): String? = convert(body) { lineStart, rest ->
        val tokens = mutableListOf<Pair<Long, String>>()
        val matches = YRC_TOKEN.findAll(rest).toList()
        matches.forEachIndexed { i, m ->
            val text = rest.substring(m.range.last + 1, matches.getOrNull(i + 1)?.range?.first ?: rest.length)
            tokens += (m.groupValues[1].toLongOrNull() ?: 0L) to text
        }
        lineStart to tokens
    }

    /** QRC (QQ Music): `[start,dur]text(start,dur)text(start,dur)…` — text precedes its tag. */
    fun qrcToRichSync(body: String): String? = convert(body) { lineStart, rest ->
        val tokens = mutableListOf<Pair<Long, String>>()
        var last = 0
        for (m in QRC_TOKEN.findAll(rest)) {
            tokens += (m.groupValues[1].toLongOrNull() ?: 0L) to rest.substring(last, m.range.first)
            last = m.range.last + 1
        }
        lineStart to tokens
    }

    private fun convert(
        body: String,
        tokenize: (lineStart: Long, rest: String) -> Pair<Long, List<Pair<Long, String>>>,
    ): String? {
        val out = StringBuilder()
        var any = false
        for (raw in body.lines()) {
            val head = LINE_HEAD.find(raw.trim()) ?: continue
            val lineStart = head.groupValues[1].toLongOrNull() ?: continue
            val (_, tokens) = tokenize(lineStart, head.groupValues[3])
            val words = glue(tokens)
            if (words.isEmpty()) continue
            val text = words.joinToString("") { it.second }.trim()
            if (text.isBlank()) continue
            // Karaoke files carry credits ("Lyrics by: …", 作词：…) as timed lines, and
            // sometimes a "Title - Artist" card before the song starts: never sung.
            if (LyricsCredits.isCredit(text)) continue
            if (!any && lineStart < 1000 && text.contains(" - ")) continue
            out.append('[').append(formatLrcTime(lineStart)).append(']')
            words.forEach { (t, w) -> out.append('<').append(formatLrcTime(t)).append('>').append(w) }
            out.append('\n')
            any = true
        }
        return if (any) out.toString().trim() else null
    }

    /** Syllables glued into words; a space (on a syllable or on its own) ends a word. */
    private fun glue(tokens: List<Pair<Long, String>>): List<Pair<Long, String>> {
        val words = mutableListOf<Pair<Long, String>>()
        val cur = StringBuilder()
        var wordStart = 0L
        for ((absStart, text) in tokens) {
            if (text.isEmpty()) continue
            if (text.first().isWhitespace() && cur.isNotEmpty()) {
                words += wordStart to "$cur "
                cur.setLength(0)
            }
            val trimmed = text.trim()
            if (trimmed.isNotEmpty()) {
                if (cur.isEmpty()) wordStart = absStart
                cur.append(trimmed.replace("<", "").replace(">", ""))
            }
            if (text.last().isWhitespace() && cur.isNotEmpty()) {
                words += wordStart to "$cur "
                cur.setLength(0)
            }
        }
        if (cur.isNotEmpty()) words += wordStart to cur.toString()
        return words
    }
}

internal fun decodeLyricsEntities(text: String): String = text
    .replace("&amp;", "&")
    .replace("&apos;", "'")
    .replace("&#39;", "'")
    .replace("&quot;", "\"")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&nbsp;", " ")
