package com.metrolist.lyricsmatch

import java.text.Normalizer
import kotlin.math.abs

/**
 * Whether a lyric source's hit is the song playing: its title, its artist and its
 * length, the one check every source that says those uses. Ported from Prism's
 * SongMatch (GPL-3.0), trimmed to what Metrolist's providers need.
 *
 * Lenient where the same song is written another way: case, accents, punctuation,
 * "(feat. …)", "(Remastered)" and " - Live" tails, full-width letters. A title in
 * another script (romanized or translated) can't be compared: it passes when the
 * artist is the song's and the length isn't off. A different title in the same
 * script is refused, and so is another artist. What a source doesn't say isn't
 * held against it.
 */
object SongMatch {
    /** How far (s) a source's edition may differ in length from the song playing. */
    const val MAX_LENGTH_GAP_SEC = 8.0
    /** A title in another script and an artist that can't be compared either: only this close in length. */
    private const val BLIND_LENGTH_GAP_SEC = 2.0

    enum class Verdict { MATCH, ABSENT, OTHER_SCRIPT, MISMATCH }

    private val bracketed = Regex("[(\\[（【「『〔][^)\\]）】」』〕]*[)\\]）】」』〕]")
    private val featTail = Regex("\\s+(?:feat|ft|featuring|with|prod)\\.?\\s.*$", RegexOption.IGNORE_CASE)
    private val dashTail = Regex("\\s+[-–—~|]\\s+.*$")
    private val notWord = Regex("[^\\p{L}\\p{N}]+")
    private val marks = Regex("\\p{M}+")
    private val artistSplit = Regex("\\s*(?:,|&|、|/|;|\\+|\\bx\\b|\\band\\b|\\bfeat\\.?|\\bft\\.?|\\bwith\\b)\\s*", RegexOption.IGNORE_CASE)

    /** [s] for comparing: one case, no accents, marks or punctuation, full-width letters as ASCII. */
    fun key(s: String): String {
        val folded = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        val plain = Normalizer.normalize(folded, Normalizer.Form.NFD).replace(marks, "")
        return Normalizer.normalize(plain, Normalizer.Form.NFC).replace(notWord, "")
    }

    /** The title without what editions and guests add: brackets, "feat. …", " - Remastered 2011". */
    fun bareTitle(s: String): String = s.replace(bracketed, " ").replace(featTail, "").replace(dashTail, "").trim()

    private enum class ScriptBucket { LATIN, HAN, HIRAGANA, KATAKANA, HANGUL, CYRILLIC, ARABIC, HEBREW, DEVANAGARI, OTHER }

    private fun bucketOf(c: Char): ScriptBucket = when (c.code) {
        in 0x0041..0x005A, in 0x0061..0x007A, in 0x00C0..0x024F, in 0x1E00..0x1EFF -> ScriptBucket.LATIN
        in 0x3040..0x309F -> ScriptBucket.HIRAGANA
        in 0x30A0..0x30FF -> ScriptBucket.KATAKANA
        in 0x1100..0x11FF, in 0xAC00..0xD7AF -> ScriptBucket.HANGUL
        in 0x0400..0x04FF -> ScriptBucket.CYRILLIC
        in 0x0590..0x05FF -> ScriptBucket.HEBREW
        in 0x0600..0x06FF, in 0x0750..0x077F, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> ScriptBucket.ARABIC
        in 0x0900..0x097F -> ScriptBucket.DEVANAGARI
        in 0x3400..0x4DBF, in 0x4E00..0x9FFF -> ScriptBucket.HAN
        else -> ScriptBucket.OTHER
    }

    private fun scripts(s: String): Set<ScriptBucket> =
        s.filter { it.isLetter() }.map { bucketOf(it) }.toSet()

    private val quoted = Regex("[\"“”„«»]([^\"“”„«»]{3,})[\"“”„«»]")

    /**
     * The ways a title may be written shorter: whole, bare ([bareTitle]), and for a
     * classical work the piece itself ("Turandot, Act 3: \"Nessun dorma\" (Live)" is
     * "Nessun dorma" elsewhere): what's quoted, or after the last colon.
     */
    private fun forms(t: String): List<String> {
        val bare = bareTitle(t)
        val open = t.replace(bracketed, " ")
        val piece = listOfNotNull(quoted.find(open)?.groupValues?.get(1), open.substringAfterLast(": ", "").takeIf { it.isNotBlank() })
        return (listOf(t, bare) + piece).map(::key).filter { it.isNotEmpty() }.distinct()
    }

    /** The title [found] against the song [wanted]. */
    fun title(found: String?, wanted: String): Verdict {
        if (found.isNullOrBlank() || wanted.isBlank()) return Verdict.ABSENT
        val f = forms(found)
        val w = forms(wanted)
        if (f.isEmpty() || w.isEmpty()) return Verdict.ABSENT
        if (f.any { it in w }) return Verdict.MATCH
        if (scripts(bareTitle(found)) != scripts(bareTitle(wanted))) return Verdict.OTHER_SCRIPT
        for (a in f) for (b in w) if (close(a, b)) return Verdict.MATCH
        return Verdict.MISMATCH
    }

    /** Two keys of one title: nearly the same letters, or one is most of the other ("thriller" / "thriller25"). */
    private fun close(a: String, b: String): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        if (short.length >= 3 && long.contains(short) && short.length >= long.length * 0.6) return true
        if (ScriptBucket.HAN in scripts(a) && ScriptBucket.HAN in scripts(b) && abs(a.length - b.length) <= 1) {
            val pool = long.groupingBy { it }.eachCount().toMutableMap()
            var shared = 0
            for (ch in short) {
                val n = pool[ch] ?: 0
                if (n > 0) {
                    shared++
                    pool[ch] = n - 1
                }
            }
            if (shared >= long.length * 0.5) return true
        }
        return long.length >= 5 && 1.0 - editDistance(a, b).toDouble() / long.length >= 0.8
    }

    private fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** Each name in an artist line ("A & B", "A、B", "A feat. B"), and the whole line. */
    fun names(line: String): List<String> = (listOf(line) + line.split(artistSplit)).map { it.trim() }.filter { it.isNotEmpty() }

    /** The artists a source gives ([found], each may be a joined line) against the song's [wanted]. */
    fun artist(found: List<String>, wanted: List<String>): Verdict {
        val theirs = found.flatMap(::names).filter { key(it).isNotEmpty() }
        val ours = wanted.flatMap(::names).filter { key(it).isNotEmpty() }
        if (theirs.isEmpty() || ours.isEmpty()) return Verdict.ABSENT
        val comparable = theirs.any { t -> ours.any { o -> scripts(t) == scripts(o) } }
        for (t in theirs) for (o in ours) {
            val a = key(t)
            val b = key(o)
            if (a == b) return Verdict.MATCH
            val (short, long) = if (a.length <= b.length) a to b else b to a
            if (short.length >= 3 && long.contains(short)) return Verdict.MATCH
        }
        return if (comparable) Verdict.MISMATCH else Verdict.OTHER_SCRIPT
    }

    /** A length of [sec] seconds against the song's [wantedSec]. */
    fun length(wantedSec: Int, sec: Double?): Verdict = when {
        wantedSec <= 0 || sec == null || sec <= 0 -> Verdict.ABSENT
        abs(sec - wantedSec) <= MAX_LENGTH_GAP_SEC -> Verdict.MATCH
        else -> Verdict.MISMATCH
    }

    /**
     * Whether a hit titled [foundTitle] by [foundArtists], [foundSec] seconds long, is the
     * song wanted: [wantedTitle] / [wantedArtists] / [wantedDurationSec] (0 = unknown).
     * What the source doesn't say isn't held against it; what it says has to fit.
     */
    fun fits(
        wantedTitle: String,
        wantedArtists: List<String>,
        wantedDurationSec: Int,
        foundTitle: String?,
        foundArtists: List<String>,
        foundDurationSec: Double?,
    ): Boolean {
        val t = title(foundTitle, wantedTitle)
        val a = artist(foundArtists, wantedArtists)
        val l = length(wantedDurationSec, foundDurationSec)
        if (t == Verdict.MISMATCH || a == Verdict.MISMATCH || l == Verdict.MISMATCH) return false
        return when (t) {
            Verdict.MATCH, Verdict.ABSENT -> true
            // Romanized or translated: the artist has to be the song's, or the length all but the same.
            else -> a == Verdict.MATCH || (l == Verdict.MATCH && foundDurationSec != null && abs(foundDurationSec - wantedDurationSec) <= BLIND_LENGTH_GAP_SEC)
        }
    }

    /**
     * Untimed lyrics under the wanted title by someone else (a cover's, as Bini and
     * LyricsPlus file a cover "under the song's own title"): the words are the song's,
     * and without timings the other recording doesn't matter. Taken only with no
     * length that's off.
     */
    fun sameWordsUntimed(wantedTitle: String, wantedDurationSec: Int, foundTitle: String?, foundDurationSec: Double?): Boolean =
        title(foundTitle, wantedTitle) == Verdict.MATCH && length(wantedDurationSec, foundDurationSec) != Verdict.MISMATCH

    fun fits(
        wantedTitle: String,
        wantedArtist: String?,
        wantedDurationSec: Int,
        foundTitle: String?,
        foundArtist: String?,
        foundDurationSec: Double?,
    ): Boolean = fits(
        wantedTitle,
        listOfNotNull(wantedArtist?.takeIf { it.isNotBlank() }),
        wantedDurationSec,
        foundTitle,
        listOfNotNull(foundArtist?.takeIf { it.isNotBlank() }),
        foundDurationSec,
    )
}

/**
 * Telling editions of a song apart by their titles. Ported from Prism (GPL-3.0).
 */
object Editions {
    private val words = listOf(
        // Not "version" or "remaster" on their own: "Taylor's Version" and a remaster keep the song's timing.
        "single version", "single edit", "radio edit", "radio version", "edit", "live", "remix", "extended",
        "acoustic", "instrumental", "demo", "short version", "long version", "club mix", "unplugged", "sped up", "slowed",
    )

    private val bracketed = Regex("[(\\[]([^)\\]]*)[)\\]]")
    private val wordPatterns = words.map { it to Regex("(?<![\\p{L}])${Regex.escape(it)}(?![\\p{L}])") }

    /** The edition words in brackets or after " - " that name an edition ("Single Version", "Live at Wembley"). */
    private fun marks(title: String): Set<String> {
        val t = title.lowercase()
        val tails = bracketed.findAll(t).map { it.groupValues[1] } + t.substringAfter(" - ", "")
        val tail = tails.joinToString(" ")
        return wordPatterns.filter { (w, re) -> w in tail && re.containsMatchIn(tail) }.map { it.first }.toSet()
    }

    /**
     * Whether [found] (a lyric file's own title) names an edition the song [wanted] isn't,
     * like KuGou's "Thriller(Single Version)" for the album's "Thriller". Unknown titles pass.
     */
    fun otherEdition(found: String?, wanted: String): Boolean {
        if (found.isNullOrBlank()) return false
        val want = marks(wanted)
        return marks(found).any { m -> m !in want && want.none { it.contains(m) || m.contains(it) } }
    }

    /** An LRC-style tag's value ("[ti:Thriller(Single Version)]" → "Thriller(Single Version)"), or null. */
    fun metaTag(text: String, name: String): String? =
        Regex("^\\[${Regex.escape(name)}:(.*)]\\s*$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
            .find(text)?.groupValues?.get(1)?.trim()
}

/**
 * Credit lines that lyric files carry as timed lines ("Lyrics by: …", "Composed by: …",
 * 作词：…, 制作人：…) and that must never be sung along to. Ported from Prism (GPL-3.0).
 * Callers pass the line's text with any timing tags already removed.
 */
object LyricsCredits {
    // Verbatim from Prism's Lyrics.kt creditLine.
    private val creditLine = Regex(
        "^(\\s*(lyrics?|words|composed|composer|written|writer|produced|producer|arranged|music|mixed|mastered|vocals?)\\s*(by)?\\s*[:：]|.*(作词|作曲|编曲|制作人|制作|混音|母带|和声|吉他|贝斯|鼓)\\s*[:：]).*",
        RegexOption.IGNORE_CASE,
    )

    fun isCredit(text: String): Boolean = creditLine.matches(text.trim())
}
