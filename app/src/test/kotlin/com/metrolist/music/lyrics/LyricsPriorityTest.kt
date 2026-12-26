/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import com.metrolist.music.db.entities.LyricsEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsPriorityTest {
    private val plain = "la la la"
    private val lineSynced = "[00:01.00]la la la"
    private val wordSynced =
        """
        [meta]
        lyric_source=Test

        [lyrics]
        [00:01.000~00:02.000]<00:01.000>la <00:01.500>la<00:02.000>
        """.trimIndent()

    private val order = listOf("BetterLyrics", "LrcLib", "KuGou")

    private fun row(
        provider: String,
        lyrics: String,
    ) = LyricsEntity(id = "song1", lyrics = lyrics, provider = provider)

    @Test
    fun `timing kinds rank word over line over plain`() {
        assertEquals(LyricsTimingKind.WORD_SYNCED, LyricsPriority.timingKind(wordSynced))
        assertEquals(LyricsTimingKind.LINE_SYNCED, LyricsPriority.timingKind(lineSynced))
        assertEquals(LyricsTimingKind.UNSYNCED, LyricsPriority.timingKind(plain))
        assertEquals(LyricsTimingKind.UNSYNCED, LyricsPriority.timingKind(""))
    }

    @Test
    fun `prefer-word on - word-synced beats higher-ranked line-synced`() {
        assertTrue(
            LyricsPriority.prefers(
                candidate = row("KuGou", wordSynced),
                current = row("BetterLyrics", lineSynced),
                orderedNames = order,
                preferWordSynced = true,
            ),
        )
    }

    @Test
    fun `prefer-word off - higher-ranked line-synced survives lower word-synced`() {
        // With the preference off, upstream falls back to synced-ness, then
        // provider order: both are synced, BetterLyrics ranks first.
        assertFalse(
            LyricsPriority.prefers(
                candidate = row("KuGou", wordSynced),
                current = row("BetterLyrics", lineSynced),
                orderedNames = order,
                preferWordSynced = false,
            ),
        )
    }

    @Test
    fun `synced beats unsynced even from a lower provider`() {
        assertTrue(
            LyricsPriority.prefers(
                candidate = row("KuGou", lineSynced),
                current = row("BetterLyrics", plain),
                orderedNames = order,
                preferWordSynced = false,
            ),
        )
    }

    @Test
    fun `same timing kind goes to the better-ranked provider`() {
        assertTrue(
            LyricsPriority.prefers(
                candidate = row("BetterLyrics", lineSynced),
                current = row("KuGou", lineSynced),
                orderedNames = order,
                preferWordSynced = true,
            ),
        )
        assertFalse(
            LyricsPriority.prefers(
                candidate = row("KuGou", lineSynced),
                current = row("BetterLyrics", lineSynced),
                orderedNames = order,
                preferWordSynced = true,
            ),
        )
    }

    @Test
    fun `user lyrics always win and are never displaced`() {
        val user = row(LyricsEntity.USER_PROVIDER, plain)
        assertTrue(
            LyricsPriority.prefers(user, row("BetterLyrics", wordSynced), order, preferWordSynced = true),
        )
        assertFalse(
            LyricsPriority.prefers(row("BetterLyrics", wordSynced), user, order, preferWordSynced = true),
        )
    }

    @Test
    fun `unlisted providers rank after listed ones`() {
        assertEquals(Int.MAX_VALUE, LyricsPriority.providerIndex("NetEase", order))
        assertEquals(0, LyricsPriority.providerIndex("BetterLyrics", order))
    }

    @Test
    fun `protected rows are picked, legacy, user-carrying and user-provider rows`() {
        assertTrue(LyricsPriority.isProtected(row("BetterLyrics", lineSynced).copy(isUserSelected = true)))
        assertTrue(LyricsPriority.isProtected(row("BetterLyrics", lineSynced).copy(isLegacyProtected = true)))
        assertTrue(LyricsPriority.isProtected(row("BetterLyrics", lineSynced).copy(userLyrics = "mine")))
        assertTrue(LyricsPriority.isProtected(row(LyricsEntity.USER_PROVIDER, lineSynced)))
        assertFalse(LyricsPriority.isProtected(row("BetterLyrics", lineSynced)))
        assertFalse(LyricsPriority.isProtected(null))
    }

    @Test
    fun `display text prefers the listener's own lyrics`() {
        val stored = row("BetterLyrics", lineSynced).copy(userLyrics = "my edit")
        assertEquals("my edit", LyricsPriority.displayText(stored))
        assertEquals(lineSynced, LyricsPriority.displayText(row("BetterLyrics", lineSynced)))
    }

    @Test
    fun `placeholder-only lyrics are not usable`() {
        assertFalse(LyricsPriority.isUsableLyrics("test line\nplaceholder lyrics!"))
        assertFalse(LyricsPriority.isUsableLyrics("   \n  "))
        assertTrue(LyricsPriority.isUsableLyrics(lineSynced))
        assertTrue(LyricsPriority.isUsableLyrics("real line\ntest line"))
    }
}
