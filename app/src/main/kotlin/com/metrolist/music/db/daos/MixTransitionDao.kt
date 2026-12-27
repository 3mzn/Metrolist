/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db.daos

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.metrolist.music.db.entities.MixTransitionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MixTransitionDao {
    @Query("SELECT * FROM mix_transitions WHERE playlistId = :playlistId")
    fun observe(playlistId: String): Flow<List<MixTransitionEntity>>

    @Query("SELECT * FROM mix_transitions WHERE playlistId = :playlistId")
    suspend fun getByPlaylist(playlistId: String): List<MixTransitionEntity>

    @Upsert
    suspend fun upsert(entity: MixTransitionEntity)

    @Query("UPDATE mix_transitions SET usedAt = :usedAt WHERE playlistId = :playlistId AND fromId = :fromId AND toId = :toId")
    suspend fun touchUsed(playlistId: String, fromId: String, toId: String, usedAt: Long)

    @Query("DELETE FROM mix_transitions WHERE changedAt < :before AND usedAt < :before")
    suspend fun pruneBefore(before: Long): Int

    @Query("DELETE FROM mix_transitions WHERE playlistId = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Query("SELECT * FROM mix_transitions WHERE playlistId = :playlistId AND fromId = :fromId AND toId = :toId")
    suspend fun get(playlistId: String, fromId: String, toId: String): MixTransitionEntity?

    @Query("DELETE FROM mix_transitions WHERE playlistId = :playlistId AND fromId = :fromId AND toId = :toId")
    suspend fun delete(playlistId: String, fromId: String, toId: String)
}
