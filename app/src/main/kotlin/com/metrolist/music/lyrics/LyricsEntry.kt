/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

import kotlinx.coroutines.flow.MutableStateFlow

data class WordTimestamp(
    val text: String,
    val startTime: Double,
    val endTime: Double,
    val hasTrailingSpace: Boolean = true,
    /** Background-vocal word (MLX inline bg / separate bg lines). */
    val isBackground: Boolean = false,
    /** The word carries whole-line timing rather than sung timing (MLX JSON). */
    val isLineTimed: Boolean = false,
)

data class LyricsEntry(
    val time: Long,
    val text: String,
    val words: List<WordTimestamp>? = null,
    val romanizedTextFlow: MutableStateFlow<String?> = MutableStateFlow(null),
    val translatedTextFlow: MutableStateFlow<String?> = MutableStateFlow(null),
    val agent: String? = null,
    val isBackground: Boolean = false,
    // Rich-format (MLX) fields, additive since the v42 lyrics port. Plain fields
    // beside the StateFlows above: parsers fill these, and the animation/editor
    // phases consume them. `translatedText`/`romanizedText` mirror the flows for
    // round-tripping through MLX documents.
    val endTime: Long? = null,
    val translatedText: String? = null,
    val romanizedText: String? = null,
    val romanizedWords: List<WordTimestamp>? = null,
    val songPart: String? = null,
    val backgroundText: String? = null,
    val backgroundTranslatedText: String? = null,
    val translationLanguage: String? = null,
    val translationMode: String = "Literal",
    val isAiTranslation: Boolean = false,
) : Comparable<LyricsEntry> {
    val hasTranslation: Boolean get() = !translatedText.isNullOrBlank() || !backgroundTranslatedText.isNullOrBlank()
    override fun compareTo(other: LyricsEntry): Int = (time - other.time).toInt()

    companion object {
        val HEAD_LYRICS_ENTRY = LyricsEntry(0L, "")
    }
}
