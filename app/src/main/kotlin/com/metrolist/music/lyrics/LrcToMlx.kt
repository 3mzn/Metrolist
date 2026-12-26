/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Ported from upstream Metrolist's `lrcToMlx` (api/lyrics/KuGouLyricsProvider):
 * wraps plain timestamped LRC text into an MLX document, preserving the
 * source `[offset:]` tag as an MLX line for the parser to apply.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.lyrics

private val lrcTimestampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?\]""")

internal fun lrcToMlx(
    lrc: String,
    title: String?,
    artist: String?,
    source: String = "LRC",
    sourceId: String? = null,
): String? {
    val builder = MlxBuilder().meta(source, sourceId = sourceId).song(title = title, artist = artist)
    val sourceOffsetMs = lrcOffsetMs(lrc)
    if (sourceOffsetMs != 0L) builder.unsyncedLine("[offset:$sourceOffsetMs]")
    val timed = mutableListOf<Pair<Long, String>>()
    val plain = mutableListOf<String>()
    for (rawLine in lrc.lines()) {
        val line = rawLine.trim()
        var offset = 0
        val times = mutableListOf<Long>()
        while (true) {
            val match = lrcTimestampRegex.matchAt(line, offset) ?: break
            val minutes = match.groupValues[1].toLong()
            val seconds = match.groupValues[2].toLong()
            val millis = match.groupValues[3].padEnd(3, '0').toLong()
            times += minutes * 60_000L + seconds * 1_000L + millis
            offset = match.range.last + 1
        }
        val text = line.substring(offset).trim()
        if (text.isBlank()) continue
        if (times.isNotEmpty()) {
            times.forEach { timed += it to text }
        } else if (!line.startsWith("[")) {
            plain += line
        }
    }
    timed.sortedBy { it.first }.forEach { (time, text) -> builder.line(time, text) }
    plain.forEach(builder::unsyncedLine)
    return if (timed.isEmpty() && plain.isEmpty()) null else builder.build()
}
