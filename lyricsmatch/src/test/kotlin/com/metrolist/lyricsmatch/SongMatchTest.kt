package com.metrolist.lyricsmatch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongMatchTest {

    @Test
    fun exactTitleAndArtistMatch() {
        assertTrue(
            SongMatch.fits("Thriller", listOf("Michael Jackson"), 357, "Thriller", listOf("Michael Jackson"), 357.0)
        )
    }

    @Test
    fun featAndBracketTailsAreIgnored() {
        assertTrue(
            SongMatch.fits("Song (feat. Someone)", listOf("Artist"), 200, "Song", listOf("Artist"), 201.0)
        )
        assertTrue(
            SongMatch.fits("Song", listOf("Artist"), 200, "Song - Remastered 2011", listOf("Artist"), 199.0)
        )
    }

    @Test
    fun wrongArtistIsRejected() {
        assertFalse(
            SongMatch.fits("Thriller", listOf("Michael Jackson"), 357, "Thriller", listOf("Someone Else"), 357.0)
        )
    }

    @Test
    fun wrongTitleSameScriptIsRejected() {
        assertFalse(
            SongMatch.fits("Thriller", listOf("Michael Jackson"), 357, "Beat It", listOf("Michael Jackson"), 357.0)
        )
    }

    @Test
    fun lengthFarOffIsRejected() {
        assertFalse(
            SongMatch.fits("Thriller", listOf("Michael Jackson"), 357, "Thriller", listOf("Michael Jackson"), 400.0)
        )
    }

    @Test
    fun unknownFieldsPass() {
        assertTrue(
            SongMatch.fits("Thriller", listOf("Michael Jackson"), 0, "Thriller", listOf("Michael Jackson"), null)
        )
        assertTrue(
            SongMatch.fits("Thriller", listOf("Michael Jackson"), 357, null, emptyList(), null)
        )
    }

    @Test
    fun romanizedTitlePassesWithRightArtist() {
        assertTrue(
            SongMatch.fits("夜に駆ける", listOf("YOASOBI"), 258, "Yoru ni Kakeru", listOf("YOASOBI"), 258.0)
        )
    }

    @Test
    fun otherEditionDetection() {
        assertTrue(Editions.otherEdition("Thriller(Single Version)", "Thriller"))
        assertFalse(Editions.otherEdition("Thriller", "Thriller"))
        assertFalse(Editions.otherEdition(null, "Thriller"))
        assertFalse(Editions.otherEdition("Song (Taylor's Version)", "Song"))
    }

    @Test
    fun creditLinesAreDetected() {
        assertTrue(LyricsCredits.isCredit("Lyrics by: Rayshawn Bennett"))
        assertTrue(LyricsCredits.isCredit("Composed by: Rayshawn Bennett/Thomas"))
        assertTrue(LyricsCredits.isCredit("作词：张三"))
        assertTrue(LyricsCredits.isCredit("制作人：李四"))
        assertFalse(LyricsCredits.isCredit("I got my driver's license last week"))
        assertFalse(LyricsCredits.isCredit("Music is my life"))
    }

    @Test
    fun metaTagExtraction() {
        val text = "[ti:Thriller(Single Version)]\n[ar:Michael Jackson]\n[00:01.00]line"
        assertTrue(Editions.metaTag(text, "ti") == "Thriller(Single Version)")
    }
}
