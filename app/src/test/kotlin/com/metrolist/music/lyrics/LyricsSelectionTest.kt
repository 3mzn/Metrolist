/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import com.metrolist.music.db.entities.LyricsEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsSelectionTest {
    private val plain = "la la la"
    private val lineSynced = "[00:01.00]la la la"
    private val wordSynced = "[00:01.00]<00:01.00,200>la<00:01.20,200>la"

    private fun row(
        provider: String,
        lyrics: String,
        fetchedAt: Long = 0,
    ) = LyricsEntity(id = "song1", lyrics = lyrics, provider = provider, fetchedAt = fetchedAt)

    @Test
    fun `provider order beats word-sync quality`() {
        // The reported bug: correct line-synced BetterLyrics (ranked first) was
        // displaced by a wrong word-synced KuGou (ranked third) when KuGou's
        // parallel fetch landed a couple of seconds later.
        val picked =
            LyricsSelection.pick(
                rows =
                    listOf(
                        row("BetterLyrics", lineSynced),
                        row("KuGou", wordSynced),
                    ),
                chosenProvider = null,
                orderedProviderNames = listOf("BetterLyrics", "LrcLib", "KuGou"),
            )
        assertEquals("BetterLyrics", picked?.provider)
    }

    @Test
    fun `the listener's picked source beats provider order`() {
        val picked =
            LyricsSelection.pick(
                rows =
                    listOf(
                        row("BetterLyrics", lineSynced),
                        row("KuGou", wordSynced),
                    ),
                chosenProvider = "KuGou",
                orderedProviderNames = listOf("BetterLyrics", "LrcLib", "KuGou"),
            )
        assertEquals("KuGou", picked?.provider)
    }

    @Test
    fun `quality breaks ties when the order does not separate the sources`() {
        // Neither provider is in the saved order, so both sit at the same order
        // index and word-sync decides.
        val picked =
            LyricsSelection.pick(
                rows =
                    listOf(
                        row("NetEase", lineSynced),
                        row("QQ", wordSynced),
                    ),
                chosenProvider = null,
                orderedProviderNames = listOf("BetterLyrics"),
            )
        assertEquals("QQ", picked?.provider)
    }

    @Test
    fun `a listed source beats an unlisted one regardless of quality`() {
        val picked =
            LyricsSelection.pick(
                rows =
                    listOf(
                        row("QQ", wordSynced),
                        row("BetterLyrics", plain),
                    ),
                chosenProvider = null,
                orderedProviderNames = listOf("BetterLyrics"),
            )
        assertEquals("BetterLyrics", picked?.provider)
    }

    @Test
    fun `most recently fetched breaks a full tie`() {
        val picked =
            LyricsSelection.pick(
                rows =
                    listOf(
                        row("NetEase", lineSynced, fetchedAt = 100),
                        row("QQ", lineSynced, fetchedAt = 200),
                    ),
                chosenProvider = null,
                orderedProviderNames = emptyList(),
            )
        assertEquals("QQ", picked?.provider)
    }

    @Test
    fun `misses never beat a success`() {
        val picked =
            LyricsSelection.pick(
                rows =
                    listOf(
                        row("KuGou", LyricsEntity.LYRICS_NOT_FOUND, fetchedAt = 999),
                        row("BetterLyrics", plain),
                    ),
                chosenProvider = null,
                orderedProviderNames = listOf("KuGou", "BetterLyrics"),
            )
        assertEquals("BetterLyrics", picked?.provider)
    }

    @Test
    fun `nothing cached picks nothing, all misses surface a miss row`() {
        assertNull(LyricsSelection.pick(emptyList(), null, emptyList()))
        val missOnly =
            LyricsSelection.pick(
                rows = listOf(row("KuGou", LyricsEntity.LYRICS_NOT_FOUND)),
                chosenProvider = null,
                orderedProviderNames = listOf("KuGou"),
            )
        assertEquals("KuGou", missOnly?.provider)
    }
}
