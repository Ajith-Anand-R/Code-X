package com.codex.admin.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionLogDao {

    @Query("SELECT * FROM session_logs ORDER BY startedAtEpochMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<SessionLogEntity>>

    @Query(
        "SELECT * FROM session_logs WHERE deviceId = :deviceId " +
            "ORDER BY startedAtEpochMs DESC LIMIT :limit",
    )
    fun observeForDevice(deviceId: String, limit: Int = 20): Flow<List<SessionLogEntity>>

    @Insert
    suspend fun insert(log: SessionLogEntity): Long

    @Query(
        "UPDATE session_logs " +
            "SET endedAtEpochMs = :endedAtEpochMs, endReason = :endReason, " +
            "avgBitrateKbps = :avgBitrateKbps, avgFps = :avgFps " +
            "WHERE id = :sessionId",
    )
    suspend fun completeSession(
        sessionId: Long,
        endedAtEpochMs: Long,
        endReason: String?,
        avgBitrateKbps: Int,
        avgFps: Int,
    )

    @Query("DELETE FROM session_logs WHERE startedAtEpochMs < :beforeEpochMs")
    suspend fun pruneOlderThan(beforeEpochMs: Long)
}
