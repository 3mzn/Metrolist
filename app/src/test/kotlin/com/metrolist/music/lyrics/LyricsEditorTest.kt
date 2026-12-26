/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsEditorTest {
    private val lrc =
        """
        [00:01.00]First line
        [00:05.00]Second line
        """.trimIndent()

    @Test
    fun `lrc opens as valid timestamped rows`() {
        val editor = LyricsEditor(lrc)
        assertTrue(editor.current.isValid)
        assertEquals(2, editor.current.text.lines().size)
        assertTrue(editor.current.text.startsWith("[00:01.00]"))
    }

    @Test
    fun `editing a timestamp shifts only that line`() {
        val editor = LyricsEditor(lrc)
        val edited = editor.current.text.replace("[00:05.00] Second", "[00:06.500]Second")
        editor.edit(edited, edited.length)
        // No word timings on the row: the typed form is kept verbatim.
        assertTrue(editor.current.text.contains("[00:06.500]Second"))
        assertTrue(editor.current.text.contains("[00:01.00] First"))
        assertTrue(editor.current.isValid)
    }

    @Test
    fun `undo and redo walk the history`() {
        val editor = LyricsEditor(lrc)
        val edited = editor.current.text.replace("First", "Changed")
        editor.edit(edited, 0)
        assertTrue(editor.canUndo)
        editor.undo()
        assertTrue(editor.current.text.contains("First"))
        assertTrue(editor.canRedo)
        editor.redo()
        assertTrue(editor.current.text.contains("Changed"))
    }

    @Test
    fun `invalid timestamp rows are flagged and keep the last valid recovery copy`() {
        val editor = LyricsEditor(lrc)
        val validJson = editor.current.json
        val broken = editor.current.text.replace("[00:05.00] Second", "not a timestamp")
        editor.edit(broken, broken.length)
        assertFalse(editor.current.isValid)
        assertTrue(editor.current.errors.isNotEmpty())
        // The recovery document is still the last valid one (autosave writes it
        // as the saved lyrics and the broken text only as draft).
        assertEquals(validJson, editor.current.recoveryJson)
    }

    @Test
    fun `shift moves selected lines and clamps at zero`() {
        val editor = LyricsEditor(lrc)
        editor.shift(-500)
        // Selection starts at 0, so line 1 moves 1000 -> 500.
        assertTrue(editor.current.text.contains("[00:00.50] First"))
        editor.shift(-5_000)
        assertTrue(editor.current.text.contains("[00:00.00] First"))
    }

    @Test
    fun `timestamp stamps the selected line at the given position`() {
        val editor = LyricsEditor("plain line one\nplain line two")
        editor.timestamp(12_345)
        assertTrue(editor.current.text.lines().first().startsWith("[00:12.345]"))
    }

    @Test
    fun `import accepts lrc and mlx json, rejects garbage`() {
        val editor = LyricsEditor(lrc)
        assertTrue(editor.import("[00:02.00]Imported"))
        assertTrue(editor.current.text.contains("Imported"))
        // Plain text imports as unsynced lines; a wrong-version JSON document is rejected.
        assertTrue(editor.import("just some words"))
        assertTrue(editor.current.text.contains("just some words"))
        assertFalse(editor.import("{\"version\":1}"))
        assertTrue(editor.current.text.contains("just some words"))
    }

    @Test
    fun `deleteLines removes the selected line`() {
        val editor = LyricsEditor(lrc)
        editor.deleteLines()
        assertFalse(editor.current.text.contains("First"))
        assertTrue(editor.current.text.contains("Second"))
    }
}
