/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db.daos

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.metrolist.music.db.entities.MixAnalysisEntity

@Dao
interface MixAnalysisDao {
    @Query("SELECT * FROM mix_analysis")
    suspend fun getAll(): List<MixAnalysisEntity>

    @Query("SELECT * FROM mix_analysis WHERE songId = :songId")
    suspend fun get(songId: String): MixAnalysisEntity?

    @Upsert
    suspend fun upsert(entity: MixAnalysisEntity)

    @Query("DELETE FROM mix_analysis WHERE songId = :songId")
    suspend fun delete(songId: String)
}
