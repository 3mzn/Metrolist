/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.viewmodels

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import com.metrolist.music.lyrics.AgentInfo
import com.metrolist.music.lyrics.LyricsEntry
import com.metrolist.music.lyrics.LyricsPriority
import com.metrolist.music.lyrics.LyricsTimingKind
import com.metrolist.music.lyrics.LyricsUtils
import com.metrolist.music.lyrics.LyricsWordTiming
import com.metrolist.music.ui.component.LyricsListItem
import com.metrolist.music.utils.dataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class LyricsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
) : ViewModel() {
    companion object {
        private val timestampRegex = Regex("\\[\\d{1,2}:\\d{2}")
        private const val OTHER_SONG = "other"
        private const val MIN_LINES_IN_COMMON = 0.4
        private const val RECHECK_SHIFT_MS = 7 * 86_400_000L
    }

    private var processJob: kotlinx.coroutines.Job? = null

    private val _lines = MutableStateFlow<List<LyricsEntry>>(emptyList())
    val lines: StateFlow<List<LyricsEntry>> = _lines.asStateFlow()

    private val _mergedLyricsList = MutableStateFlow<List<LyricsListItem>>(emptyList())
    val mergedLyricsList: StateFlow<List<LyricsListItem>> = _mergedLyricsList.asStateFlow()

    /** MLX singer/agent table for the current lyrics (empty for non-MLX sources). */
    private val _mlxAgents = MutableStateFlow<Map<String, AgentInfo>>(emptyMap())
    val mlxAgents: StateFlow<Map<String, AgentInfo>> = _mlxAgents.asStateFlow()

    fun processLyrics(
        lyrics: String?,
        enabledLanguages: List<String>,
        romanizeCyrillicByLine: Boolean,
        showIntervalIndicator: Boolean,
        songId: String? = null,
        providerName: String? = null,
    ) {
        processJob?.cancel()
        processJob = viewModelScope.launch {
            _mlxAgents.value =
                lyrics
                    ?.let { runCatching { LyricsUtils.parseMlxDocument(it) }.getOrNull() }
                    ?.agents.orEmpty()
            val processedLines = withContext(Dispatchers.Default) {
                if (lyrics == null || lyrics == LYRICS_NOT_FOUND) {
                    emptyList()
                } else {
                    val isLrc = timestampRegex.containsMatchIn(lyrics) || LyricsUtils.isMlxLyrics(lyrics)
                    val parsedLines = if (isLrc) LyricsUtils.parseLyrics(lyrics) else emptyList()
                    
                    if (parsedLines.isNotEmpty()) {
                        val aligned =
                            if (songId != null && providerName != null &&
                                providerName != "Embedded" && providerName != "Manual" &&
                                parsedLines.any { !it.words.isNullOrEmpty() }
                            ) {
                                alignWordTimings(parsedLines, songId, providerName)
                            } else {
                                parsedLines
                            }
                        listOf(LyricsEntry.HEAD_LYRICS_ENTRY) + aligned
                    } else {
                        // Fallback for unsynced or invalid LRC
                        val baseTime = 1000000L
                        lyrics.lines()
                            .filter { it.isNotBlank() && !timestampRegex.containsMatchIn(it) }
                            .mapIndexed { index, line ->
                                LyricsEntry(baseTime + index, line)
                            }
                    }
                }
            }
            
            _lines.value = processedLines
            updateMergedList(processedLines, showIntervalIndicator)

            // Romanize in the background after the UI has been updated
            if (lyrics != null && lyrics != LYRICS_NOT_FOUND && enabledLanguages.isNotEmpty()) {
                launch(Dispatchers.Default) {
                    processedLines.forEach { entry ->
                        if (entry == LyricsEntry.HEAD_LYRICS_ENTRY) return@forEach
                        entry.romanizedTextFlow.value = LyricsUtils.romanize(
                            text = lyrics,
                            line = entry.text,
                            enabledLanguages = enabledLanguages,
                            romanizeCyrillicByLine = romanizeCyrillicByLine
                        )
                    }
                }
            }
        }
    }

    /**
     * Lines word timings up with the song's saved line-timed lyrics when they disagree
     * by one steady amount, and remembers the result per song+source. Word lyrics
     * sharing almost nothing with a line-timed reference are another song's: shown
     * by their lines instead. Reference is a saved copy only — no network here.
     */
    private suspend fun alignWordTimings(
        lines: List<LyricsEntry>,
        songId: String,
        providerName: String,
    ): List<LyricsEntry> {
        fun demoted() = lines.map { if (it.words.isNullOrEmpty()) it else it.copy(words = null) }

        val key = stringPreferencesKey("wordShift_$songId|$providerName")
        val kept = runCatching { context.dataStore.data.first()[key] }.getOrNull()
        if (kept == OTHER_SONG) return demoted()
        kept?.toLongOrNull()?.let { shift ->
            return if (shift == 0L) lines else LyricsWordTiming.shifted(lines, -shift)
        }
        val asked = kept?.removePrefix("?")?.toLongOrNull()
        if (asked != null && System.currentTimeMillis() - asked < RECHECK_SHIFT_MS) return lines

        val referenceProviders = listOf("YouTube Music", "LrcLib")
        val storedRow = runCatching { database.lyricsOnce(songId) }.getOrNull()
        val referenceRow =
            storedRow?.takeIf {
                it.provider in referenceProviders && LyricsPriority.timingKind(it.lyrics) == LyricsTimingKind.LINE_SYNCED
            }
        if (referenceRow == null) {
            runCatching {
                context.dataStore.edit { it[key] = "?${System.currentTimeMillis()}" }
            }
            return lines
        }
        val reference = LyricsUtils.parseLyrics(referenceRow.lyrics)

        val share = LyricsWordTiming.linesInCommon(lines, reference)
        if (share != null && share < MIN_LINES_IN_COMMON) {
            runCatching { context.dataStore.edit { it[key] = OTHER_SONG } }
            return demoted()
        }
        val shift = LyricsWordTiming.offsetAgainst(lines, reference) ?: 0L
        runCatching { context.dataStore.edit { it[key] = shift.toString() } }
        return if (shift == 0L) lines else LyricsWordTiming.shifted(lines, -shift)
    }

    private fun updateMergedList(lines: List<LyricsEntry>, showIntervalIndicator: Boolean) {
        val result = mutableListOf<LyricsListItem>()
        if (lines.isEmpty()) {
            _mergedLyricsList.value = result
            return
        }
        lines.forEachIndexed { i, entry ->
            if (entry.text.isNotBlank()) {
                result.add(LyricsListItem.Line(i, entry))
            }
            if (showIntervalIndicator && i < lines.size - 1) {
                // The countdown runs to the next line's first sung word when it has
                // word timings (upstream word-timing alignment), else its line time.
                val nextEntry = lines[i + 1]
                val nextStart =
                    nextEntry.words.orEmpty().firstOrNull()?.let { (it.startTime * 1000).toLong() }
                        ?: nextEntry.time
                val currentEnd = if (!entry.words.isNullOrEmpty()) {
                    (entry.words.last().endTime * 1000).toLong()
                } else if (entry.text.isBlank()) {
                    entry.time
                } else {
                    null
                }

                if (currentEnd != null && currentEnd < nextStart) {
                    val gap = nextStart - currentEnd
                    if (gap > 4000L) {
                        result.add(LyricsListItem.Indicator(i, gap, currentEnd, nextStart, lines[i + 1].agent))
                    }
                }
            }
        }
        _mergedLyricsList.value = result
    }
}
