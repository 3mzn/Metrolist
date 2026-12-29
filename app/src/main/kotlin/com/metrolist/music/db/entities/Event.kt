/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import java.time.LocalDateTime

@Immutable
@Entity(
    tableName = "event",
    foreignKeys = [
        ForeignKey(
            entity = SongEntity::class,
            parentColumns = ["id"],
            childColumns = ["songId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class Event(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(index = true) val songId: String,
    val timestamp: LocalDateTime,
    val playTime: Long,
    // Whether playTime was actually measured (local plays: yes; imported/YouTube-history plays: no).
    @ColumnInfo(defaultValue = "1")
    val playTimeKnown: Boolean = true,
    @ColumnInfo(defaultValue = "'LOCAL'")
    val source: String = "LOCAL",
    // Device UTC offset in minutes when the play was recorded; null for legacy/remote plays.
    val utcOffsetMinutes: Int? = null,
    // Date-group label for remote (YouTube history) plays, e.g. a week/month heading; null for precise local plays.
    val remoteDateLabel: String? = null,
    @ColumnInfo(defaultValue = "0")
    val remoteOrder: Int = 0,
    val remoteFeedbackToken: String? = null,
    @ColumnInfo(defaultValue = "0")
    val remoteSynced: Boolean = false,
    val remoteAccountKey: String? = null,
)
