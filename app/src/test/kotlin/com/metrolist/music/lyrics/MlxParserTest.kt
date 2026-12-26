/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MlxParserTest {
    private val textDocument =
        """
        [meta]
        mlx_version=1.0
        lyric_source=Limusic
        provider=Limusic
        source_id=dQw4w9WgXcQ
        lyrics_curator=alex, sam

        [song]
        title=Good Morning
        artist=The Singers
        youtube_id=dQw4w9WgXcQ

        [agents]
        v1=person,Alice
        v2=person,Guest

        [agentcolors]
        v1=#ff0000

        [colors]
        background=#000000
        text=#ffffff

        [lyrics]
        [part:00:00.000~00:20.000]Verse
        [00:01.000~00:03.000|v1]<00:01.000>Good <00:01.500>morning<00:02.500> [bg:<00:02.500>echo]
        [00:05.000]Plain second line
        [00:07.000|v2]Guest takes over

        [romanLyrics]
        [00:01.000]Guddo moningu
        [00:05.000]Plain second line
        """.trimIndent()

    @Test
    fun `text document parses meta, song, agents and colors`() {
        val doc = MlxParser.parse(textDocument)
        assertEquals("Limusic", doc.meta.lyricSource)
        assertEquals("Limusic", doc.meta.provider)
        assertEquals("dQw4w9WgXcQ", doc.meta.sourceId)
        assertEquals("alex, sam", doc.meta.lyricsCurator)
        assertEquals("Good Morning", doc.song.title)
        assertEquals("dQw4w9WgXcQ", doc.song.youtubeId)
        assertEquals("Alice", doc.agents["v1"]?.name)
        assertEquals(AgentType.PERSON, doc.agents["v1"]?.type)
        assertEquals("#ff0000", doc.agents["v1"]?.color)
        assertEquals("#000000", doc.colors?.background)
        assertEquals("#ffffff", doc.colors?.text)
    }

    @Test
    fun `text document parses agents, words, background vocals and parts`() {
        val doc = MlxParser.parse(textDocument)
        assertEquals(3, doc.lines.size)

        val first = doc.lines[0]
        assertEquals(1_000L, first.time)
        assertEquals(3_000L, first.endTime)
        assertEquals("v1", first.agent)
        assertEquals("Verse", first.songPart)
        assertEquals("Good morning", first.text)
        assertEquals("echo", first.backgroundText)
        val words = first.words.orEmpty()
        assertEquals(listOf("Good", "morning"), words.filterNot { it.isBackground }.map { it.text })
        assertEquals(listOf("echo"), words.filter { it.isBackground }.map { it.text })
        assertEquals("Guddo moningu", first.romanizedText)

        assertEquals("v2", doc.lines[2].agent)
        assertEquals(listOf("Verse"), doc.songParts.map { it.name })
        assertEquals(0L, doc.songParts[0].startMs)
        assertEquals(20_000L, doc.songParts[0].endMs)
    }

    @Test
    fun `detection accepts MLX and rejects plain LRC`() {
        assertTrue(MlxParser.isMlxFormat(textDocument))
        assertTrue(LyricsUtils.isMlxLyrics(textDocument))
        val lrc = "[00:01.00]hello\n[00:02.00]world"
        assertFalse(MlxParser.isMlxFormat(lrc))
        assertFalse(LyricsUtils.isMlxLyrics(lrc))
        assertNull(LyricsUtils.parseMlxDocument(lrc)?.lines?.takeIf { it.isEmpty() })
    }

    @Test
    fun `parseLyrics routes MLX through the rich parser and leaves LRC alone`() {
        val mlxLines = LyricsUtils.parseLyrics(textDocument)
        assertEquals(3, mlxLines.size)
        assertEquals("v1", mlxLines[0].agent)

        val lrcLines = LyricsUtils.parseLyrics("[00:01.00]hello\n[00:02.00]world")
        assertEquals(listOf("hello", "world"), lrcLines.map { it.text })
    }

    @Test
    fun `builder output round-trips through the parser`() {
        val built =
            MlxBuilder()
                .meta(source = "Limusic", sourceId = "abc123")
                .song(title = "T", artist = "A", youtubeId = "abc123")
                .agent("v1", AgentType.PERSON, "Alice")
                .agent("v1000", AgentType.GROUP)
                .line(
                    startMs = 1_000,
                    endMs = 3_000,
                    agentId = "v1",
                    words =
                        listOf(
                            MlxWord("Good", 1_000, 1_500),
                            MlxWord("morning", 1_500, 2_500),
                        ),
                    backgroundWords = listOf(MlxWord("echo", 2_500, 3_000, hasTrailingSpace = false)),
                )
                .line(startMs = 5_000, text = "Plain")
                .romanLine(startMs = 1_000, text = "Guddo")
                .build()

        assertTrue(MlxParser.isMlxFormat(built))
        val doc = MlxParser.parse(built)
        assertEquals("abc123", doc.meta.sourceId)
        assertEquals("Alice", doc.agents["v1"]?.name)
        assertEquals(AgentType.GROUP, doc.agents["v1000"]?.type)
        assertEquals("Good morning", doc.lines[0].text)
        assertEquals("echo", doc.lines[0].backgroundText)
        assertEquals("Guddo", doc.lines[0].romanizedText)
        assertEquals("Plain", doc.lines[1].text)
    }

    @Test
    fun `json v2 document parses`() {
        val json =
            """
            {
              "version": 2,
              "provider": "Lyprio",
              "subprovider": "KUGOU",
              "song": {"title": "Json Song", "artist": "Json Artist", "durationMs": 60000},
              "agents": {"v1": {"type": "person", "name": "Alice", "color": "#00ff00"}},
              "parts": [{"name": "Chorus", "startMs": 10000, "endMs": 20000}],
              "lines": [
                {"startMs": 1000, "endMs": 3000, "text": "Hello world", "agent": "v1", "part": 0,
                 "words": [{"text": "Hello ", "startMs": 1000, "endMs": 2000}, {"text": "world", "startMs": 2000, "endMs": 3000}],
                 "backgroundText": "echo"},
                {"startMs": 5000, "text": "Second line"}
              ]
            }
            """.trimIndent()
        assertTrue(MlxParser.isMlxFormat(json))
        val doc = MlxParser.parse(json)
        assertEquals("Lyprio", doc.meta.provider)
        assertEquals("Json Song", doc.song.title)
        assertEquals("Alice", doc.agents["v1"]?.name)
        assertEquals("#00ff00", doc.agents["v1"]?.color)
        assertEquals("Chorus", doc.lines[0].songPart)
        assertEquals("Hello world", doc.lines[0].text)
        assertEquals("echo", doc.lines[0].backgroundText)
        val bgWords = doc.lines[0].words.orEmpty().filter { it.isBackground }
        assertEquals(listOf("echo"), bgWords.map { it.text })
        assertTrue(bgWords.single().isLineTimed)
    }

    @Test
    fun `translated section drops when its language is not the device language`() {
        val docText =
            """
            [meta]
            lyric_source=Test

            [song]
            translation_language=xx

            [lyrics]
            [00:01.000]Hello

            [translatedLyrics]
            [00:01.000]Bonjour
            """.trimIndent()
        val doc = MlxParser.parse(docText)
        assertNull(doc.lines[0].translatedText)
    }

    @Test
    fun `lrc offset tag shifts MLX timings`() {
        val docText =
            """
            [meta]
            lyric_source=Test

            [lyrics]
            [offset:500]
            [00:01.000]Hello
            """.trimIndent()
        val doc = MlxParser.parse(docText)
        assertEquals(1_500L, doc.lines[0].time)
    }

    @Test
    fun `parseMlxDocument returns null for blank input`() {
        assertNull(LyricsUtils.parseMlxDocument(""))
        assertNotNull(LyricsUtils.parseMlxDocument(textDocument))
    }
}
