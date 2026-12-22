package com.codex.admin.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PairedDeviceDao {

    @Query("SELECT * FROM paired_devices ORDER BY pairedAtEpochMs DESC")
    fun observeAll(): Flow<List<PairedDeviceEntity>>

    @Query("SELECT * FROM paired_devices ORDER BY pairedAtEpochMs DESC")
    suspend fun getAll(): List<PairedDeviceEntity>

    @Query("SELECT * FROM paired_devices WHERE deviceId = :deviceId LIMIT 1")
    suspend fun getById(deviceId: String): PairedDeviceEntity?

    @Upsert
    suspend fun upsert(device: PairedDeviceEntity)

    @Query("DELETE FROM paired_devices WHERE deviceId = :deviceId")
    suspend fun deleteById(deviceId: String)

    @Query("UPDATE paired_devices SET lastSeenEpochMs = :lastSeenEpochMs WHERE deviceId = :deviceId")
    suspend fun updateLastSeen(deviceId: String, lastSeenEpochMs: Long)

    @Query(
        "UPDATE paired_devices " +
            "SET lastScreenWidth = :screenWidth, lastScreenHeight = :screenHeight, " +
            "lastSeenEpochMs = :lastSeenEpochMs " +
            "WHERE deviceId = :deviceId",
    )
    suspend fun updateScreenResolution(
        deviceId: String,
        screenWidth: Int,
        screenHeight: Int,
        lastSeenEpochMs: Long,
    )
}
