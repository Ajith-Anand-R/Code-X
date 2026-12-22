package com.codex.admin.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Audit log entry for each screen-viewing session started from CodeX.
 */
@Entity(
    tableName = "session_logs",
    indices = [
        Index(value = ["deviceId"]),
        Index(value = ["startedAtEpochMs"]),
    ],
)
data class SessionLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val deviceId: String,
    val deviceName: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long? = null,
    val endReason: String? = null,
    val avgBitrateKbps: Int = 0,
    val avgFps: Int = 0,
)
