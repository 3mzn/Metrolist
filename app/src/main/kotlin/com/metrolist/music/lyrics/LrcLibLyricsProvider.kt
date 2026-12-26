/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Adapted from upstream Metrolist's `LrcLibLyricsProvider`: candidate
 * search/identity stays in :lrclib (our SongMatch gate), and the winning
 * candidate converts to MLX here - word-synced Lyricsfile (YAML) first,
 * then line-synced LRC, then plain lyrics as unsynced MLX lines.
 * `lyricsfileToMlx` is ported from upstream.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.lyrics

import android.content.Context
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.metrolist.lrclib.LrcLib
import com.metrolist.lrclib.models.Track
import com.metrolist.music.constants.EnableLrcLibKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

object LrcLibLyricsProvider : LyricsProvider {
    override val name = "LrcLib"

    override fun isEnabled(context: Context): Boolean = context.dataStore[EnableLrcLibKey] ?: true

    override suspend fun getLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
    ): Result<String> =
        runCatching {
            val candidates = LrcLib.searchCandidates(title, artist, duration, album)
            candidates.firstNotNullOfOrNull { candidateToMlx(it, title, artist) }
                ?: throw IllegalStateException("Lyrics unavailable")
        }

    override suspend fun getAllLyrics(
        context: Context,
        id: String,
        title: String,
        artist: String,
        duration: Int,
        album: String?,
        callback: (String) -> Unit,
    ) {
        val candidates = LrcLib.searchCandidates(title, artist, duration, album)
        var sent = 0
        for (candidate in candidates) {
            if (sent >= 4) break
            val mlx = candidateToMlx(candidate, title, artist) ?: continue
            callback(mlx)
            sent++
        }
    }

    private fun candidateToMlx(
        candidate: Track,
        title: String,
        artist: String,
    ): String? {
        if (candidate.hasWordSync) {
            candidate.lyricsfile
                ?.let { runCatching { lyricsfileToMlx(it, title, artist, sourceId = candidate.id.toString()) }.getOrNull() }
                ?.takeIf(MlxParser::isMlxFormat)
                ?.let { return it }
        }
        candidate.syncedLyrics
            ?.takeIf { it.isNotBlank() }
            ?.let { lrcToMlx(it, title, artist, source = "LrcLib", sourceId = candidate.id.toString()) }
            ?.let { return it }
        val plain = candidate.plainLyrics?.takeIf { it.isNotBlank() } ?: return null
        return MlxBuilder()
            .meta("LrcLib", sourceId = candidate.id.toString())
            .song(title = title, artist = artist)
            .apply { plain.lines().forEach { line -> if (line.isNotBlank()) unsyncedLine(line.trim()) } }
            .build()
    }
}

@Serializable
private data class Lyricsfile(
    val version: String? = null,
    val metadata: LyricsfileMetadata? = null,
    val lines: List<LyricsfileLine>? = null,
)

@Serializable
private data class LyricsfileMetadata(
    val instrumental: Boolean = false,
)

@Serializable
private data class LyricsfileLine(
    val text: String? = null,
    @SerialName("start_ms") val startMs: Long? = null,
    @SerialName("end_ms") val endMs: Long? = null,
    val words: List<LyricsfileWord>? = null,
)

@Serializable
private data class LyricsfileWord(
    val text: String? = null,
    @SerialName("start_ms") val startMs: Long? = null,
    @SerialName("end_ms") val endMs: Long? = null,
)

private val lyricsfileYaml = Yaml(configuration = YamlConfiguration(strictMode = false))

/** Converts LRCLIB's YAML Lyricsfile; words without `end_ms` end where the next word or the line ends. */
internal fun lyricsfileToMlx(
    lyricsfile: String,
    title: String?,
    artist: String?,
    sourceId: String? = null,
): String? {
    val document = lyricsfileYaml.decodeFromString(Lyricsfile.serializer(), lyricsfile)
    // The draft spec forbids reading unknown versions as 1.0; returning null lets the caller use legacy LRC.
    if (document.version != "1.0" || document.metadata?.instrumental == true) return null
    val lines =
        document.lines
            .orEmpty()
            .filter { it.startMs != null }
            .sortedBy { it.startMs }
    val builder = MlxBuilder().meta("LrcLib", sourceId = sourceId).song(title = title, artist = artist)
    var hasLyrics = false
    lines.forEach { line ->
        val start = line.startMs ?: return@forEach
        // The spec allows overlapping lines, so a missing end comes from this line's words, never the next line.
        val lineEnd = line.endMs?.takeIf { it >= start }
        val timedWords = line.words.orEmpty().filter { !it.text.isNullOrEmpty() && it.startMs != null }
        val words = mutableListOf<MlxWord>()
        timedWords.forEachIndexed { wordIndex, word ->
            val raw = word.text!!
            // Spacing may be its own segment or sit before a word; MLX carries it as the previous word's trailing space.
            if (raw.first().isWhitespace() && words.isNotEmpty()) words[words.lastIndex] = words.last().copy(hasTrailingSpace = true)
            if (raw.isBlank()) return@forEachIndexed
            val wordStart = word.startMs!!
            val end =
                word.endMs?.takeIf { it >= wordStart }
                    ?: timedWords.getOrNull(wordIndex + 1)?.startMs?.takeIf { it > wordStart }
                    ?: lineEnd?.takeIf { it > wordStart }
                    ?: (wordStart + 500L)
            words += MlxWord(raw.trim(), wordStart, end, hasTrailingSpace = raw.last().isWhitespace())
        }
        val text = line.text?.trim().orEmpty()
        when {
            words.isNotEmpty() -> {
                builder.line(
                    minOf(start, words.minOf { it.startMs }),
                    maxOf(lineEnd ?: 0L, words.maxOf { it.endMs }),
                    words = words,
                )
            }

            text.isEmpty() -> {
                return@forEach
            }

            lineEnd != null -> {
                builder.line(start, lineEnd, text)
            }

            else -> {
                builder.line(start, text)
            }
        }
        hasLyrics = true
    }
    return if (hasLyrics) builder.build() else null
}
