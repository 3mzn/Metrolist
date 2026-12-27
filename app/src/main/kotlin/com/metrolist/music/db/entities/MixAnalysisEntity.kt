/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One song's Mix scan (tempo/edges, key, loudness, shape), ported from Prism's scan
 * stores. A row with tempoVersion 4 and null bpm means scanned with no clear beat —
 * terminal, do not rescan. Versions: tempo 4 (3 = possibly partly cached copies, rescanned
 * once; 2 = pre-edge scans), key 1, shape 1.
 */
@Entity(tableName = "mix_analysis")
data class MixAnalysisEntity(
    @PrimaryKey val songId: String,
    val tempoVersion: Int = 0,
    val bpm: Double? = null,
    val bpmConfidence: Double? = null,
    val firstSoundMs: Long? = null,
    val lastSoundMs: Long? = null,
    val firstBeatMs: Long? = null,
    val outroBeatMs: Long? = null,
    val fadeOutMs: Long = -1,
    val quietIntroMs: Long = -1,
    val keyVersion: Int = 0,
    val keyTonic: Int? = null,
    val keyMinor: Boolean = false,
    val keyConfidence: Float? = null,
    val lufs: Float? = null,
    val peakDb: Float? = null,
    val brightness: Double? = null,
    val energy: Float? = null,
    val quickBpm: Double? = null,
    val quickConfidence: Double? = null,
    val quickLufs: Float? = null,
    val whole: Boolean = false,
    val shape: ByteArray? = null,
    val shapeVersion: Int = 0,
    val wave: ByteArray? = null,
    val measuredAt: Long = 0,
)
