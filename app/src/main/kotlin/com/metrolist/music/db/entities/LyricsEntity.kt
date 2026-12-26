/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The one cached lyrics row for a song (upstream's model, DB v42+).
 *
 * [lyrics] holds the winning provider's text (LYRICS_NOT_FOUND for a cached
 * miss, with [missLookupKey]/[missExpiresAt] recording what was asked and
 * until when). [userLyrics] is the listener's own edit/import: when present
 * it is what displays, and automatic fetching never overwrites a row that is
 * [isUserSelected], [isLegacyProtected], or carries user lyrics. Draft/stash
 * fields back the editor's autosave and the "set aside my edit when I pick a
 * provider" flow. [offsetMs] is the per-song lyrics offset.
 */
@Entity(tableName = "lyrics")
data class LyricsEntity(
    @PrimaryKey val id: String,
    val lyrics: String,
    @ColumnInfo(defaultValue = "Unknown") val provider: String = "Unknown",
    @ColumnInfo(defaultValue = "") val translatedLyrics: String = "",
    @ColumnInfo(defaultValue = "") val translationLanguage: String = "",
    @ColumnInfo(defaultValue = "") val translationMode: String = "",
    @ColumnInfo(defaultValue = "") val translationSourceHash: String = "",
    @ColumnInfo(defaultValue = "") val translationConfigKey: String = "",
    @ColumnInfo(defaultValue = "0") val translationNotNeeded: Boolean = false,
    @ColumnInfo(defaultValue = "0") val offsetMs: Int = 0,
    @ColumnInfo(defaultValue = "0") val isUserSelected: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isLegacyProtected: Boolean = false,
    val userLyrics: String? = null,
    val userLyricsDraft: String? = null,
    // A user edit set aside by choosing a provider result, kept so it can be restored.
    val stashedUserLyrics: String? = null,
    val stashedUserLyricsDraft: String? = null,
    val missLookupKey: String? = null,
    val missExpiresAt: Long? = null,
) {
    companion object {
        const val LYRICS_NOT_FOUND = "LYRICS_NOT_FOUND"
        const val USER_PROVIDER = "User"
    }
}
