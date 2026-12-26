/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderMlxConversionTest {
    @Test
    fun `lyricsfile yaml converts to word-timed mlx`() {
        val yaml =
            """
            version: "1.0"
            metadata:
              instrumental: false
            lines:
              - text: "Good morning"
                start_ms: 1000
                end_ms: 3000
                words:
                  - text: "Good "
                    start_ms: 1000
                    end_ms: 2000
                  - text: "morning"
                    start_ms: 2000
                    end_ms: 3000
              - text: "Second line"
                start_ms: 5000
            """.trimIndent()
        val mlx = lyricsfileToMlx(yaml, "Song", "Artist", sourceId = "42")
        assertEquals(true, mlx?.let(MlxParser::isMlxFormat))
        val doc = MlxParser.parse(mlx.orEmpty())
        assertEquals("42", doc.meta.sourceId)
        assertEquals(2, doc.lines.size)
        val words = doc.lines[0].words.orEmpty()
        assertEquals(listOf("Good", "morning"), words.map { it.text })
        assertEquals(1.0, words[0].startTime, 0.001)
        assertEquals(3.0, words[1].endTime, 0.001)
        assertEquals("Second line", doc.lines[1].text)
    }

    @Test
    fun `lyricsfile unknown version is rejected`() {
        val yaml =
            """
            version: "2.0"
            lines:
              - text: "Nope"
                start_ms: 1000
            """.trimIndent()
        assertNull(lyricsfileToMlx(yaml, "Song", "Artist"))
    }

    @Test
    fun `limusic converts singers, backing vocals and romanization to mlx`() {
        val response =
            """
            {
              "video_id":"J42CQsVbEGU","authors":["alex","sam"],
              "singers":{"v2":"Guest"},
              "lines":[
                {"time_ms":16977,"end_time_ms":18821,"agent":"v2","text":"Good morning Echo","words":[
                  {"text":"Good ","start_ms":16977,"end_ms":17194},
                  {"text":"morn","start_ms":17327,"end_ms":17577},
                  {"text":"ing","start_ms":17577,"end_ms":18821},
                  {"text":"Echo","start_ms":17113,"end_ms":17930,"bg":true}
                ]},
                {"time_ms":19600,"agent":"v2","text":"Next line"}
              ]
            }
            """.trimIndent()
        val mlx = limusicToMlx(response, "J42CQsVbEGU", "Song", "Artist", isVideoContext = true)
        assertEquals(true, mlx?.let(MlxParser::isMlxFormat))
        val doc = MlxParser.parse(mlx.orEmpty())
        assertTrue(doc.meta.ignoreRetiming)
        assertEquals("alex, sam", doc.meta.lyricsCurator)
        assertEquals("Guest", doc.agents["v2"]?.name)
        val first = doc.lines.first()
        assertEquals("v2", first.agent)
        assertEquals("Good morning", first.text)
        assertEquals("Echo", first.backgroundText)
        assertTrue(first.words.orEmpty().last().isBackground)
        // Wrong video id is rejected.
        assertNull(limusicToMlx(response, "otherVideo1", "Song", "Artist", isVideoContext = true))
    }

    @Test
    fun `lrcred best match prefers exact title over remix variant`() {
        val results =
            listOf(
                LrcredResult(trackName = "Song (Remix)", artistName = "Artist", duration = 200.0, timingType = "word"),
                LrcredResult(trackName = "Song", artistName = "Artist", duration = 200.0, timingType = "line"),
            )
        val best =
            LrcredLyricsProvider.findBestMatch(
                results = results,
                title = "Song",
                artist = "Artist",
                durationSec = 200,
                album = null,
                isrc = null,
            )
        assertEquals("Song", best?.trackName)
    }

    @Test
    fun `lrc wraps into mlx keeping offset`() {
        val mlx = lrcToMlx("[offset:500]\n[00:01.00]Hello\n[00:03.00]World", "T", "A", source = "LrcLib")
        assertEquals(true, mlx?.let(MlxParser::isMlxFormat))
        val doc = MlxParser.parse(mlx.orEmpty())
        // MLX offset shifts later by the tag value (upstream convention).
        assertEquals(1_500L, doc.lines[0].time)
        assertEquals(listOf("Hello", "World"), doc.lines.map { it.text })
    }
}
