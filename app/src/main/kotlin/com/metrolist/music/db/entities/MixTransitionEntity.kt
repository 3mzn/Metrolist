/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db.entities

import androidx.room.Entity

/**
 * A listener-saved transition (Prism's `transitions` table, verbatim columns):
 * rows survive their songs becoming non-adjacent; unused-for-a-year rows are pruned.
 */
@Entity(tableName = "mix_transitions", primaryKeys = ["playlistId", "fromId", "toId"])
data class MixTransitionEntity(
    val playlistId: String,
    val fromId: String,
    val toId: String,
    val outMs: Long,
    val inMs: Long,
    val lengthMs: Long,
    val style: String,
    val snap: Boolean,
    val changedAt: Long,
    val usedAt: Long = 0,
)
