/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Ported from upstream's MacedonianRomanizationTest (fix #4294): stressed
 * vowels ѐ/ѝ are part of the Macedonian alphabet, and a whole song must be
 * romanized with one alphabet instead of re-detecting per line.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.lyrics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MacedonianRomanizationTest {
    /** "Everything I have, both a house and a field" - the accent sits on the first word. */
    private val lineWithGraveE = "Сѐ што имам и куќа и нива"

    /** "her" - the grave separates the pronoun from the conjunction. */
    private val lineWithGraveI = "Ги виде ѝ рече"

    @Test
    fun `a line carrying the grave accented e is still recognised as Macedonian`() {
        assertTrue(
            "expected Macedonian detection for a line spelled with the grave accent",
            LyricsUtils.isMacedonian(lineWithGraveE),
        )
    }

    @Test
    fun `a line carrying the grave accented i is still recognised as Macedonian`() {
        assertTrue(
            "expected Macedonian detection for a line spelled with the grave accent",
            LyricsUtils.isMacedonian(lineWithGraveI),
        )
    }

    @Test
    fun `lyrics containing a grave accent are romanised rather than dropped`() =
        runBlocking {
            val romanized = LyricsUtils.romanizeCyrillic(lineWithGraveE)

            assertNotNull("expected the line to be romanised", romanized)
            assertTrue(
                "expected latin output, got $romanized",
                romanized!!.none { it in 'Ѐ'..'ӿ' },
            )
        }

    @Test
    fun `the grave accented vowels romanise to their plain latin letters`() =
        runBlocking {
            assertEquals("Se shto imam i kukja i niva", LyricsUtils.romanizeCyrillic(lineWithGraveE, "Macedonian"))
        }

    private val macedonianSong =
        listOf(
            "Една цреша што мене ме чека",
            "Сѐ што имам и куќа и нива",
            "Но црешата да ја најдам жива",
            "Што е тоа во луѓето тажно",
        )

    @Test
    fun `every line of a song is read with the same alphabet`() =
        runBlocking {
            val lyrics = macedonianSong.joinToString(System.lineSeparator())
            val romanized =
                macedonianSong.map {
                    LyricsUtils.romanize(lyrics, it, listOf("Macedonian"), romanizeCyrillicByLine = false)
                }

            romanized.forEachIndexed { index, value ->
                assertNotNull("line ${index + 1} was left unromanised", value)
            }

            // Macedonian reads ц as "c"; reading the line as Russian would give "ts".
            assertTrue("got ${romanized[0]}", romanized[0]!!.contains("cresha"))
            // Macedonian reads ж as "zh"; reading the line as Serbian would give "ž".
            assertTrue("got ${romanized[2]}", romanized[2]!!.contains("zhiva"))
            assertTrue("got ${romanized[3]}", romanized[3]!!.contains("tazhno"))
        }
}
