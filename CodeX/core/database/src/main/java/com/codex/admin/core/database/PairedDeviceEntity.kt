package com.codex.admin.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.codex.admin.core.model.PairedDevice

/**
 * Persists a paired Ctrl client device along with its Keystore-encrypted HMAC secret.
 */
@Entity(tableName = "paired_devices")
data class PairedDeviceEntity(
    @PrimaryKey
    val deviceId: String,
    val deviceName: String,
    val model: String,
    val encryptedDeviceSecret: String,
    val lastScreenWidth: Int = 0,
    val lastScreenHeight: Int = 0,
    val lastSeenEpochMs: Long,
    val pairedAtEpochMs: Long,
)

fun PairedDeviceEntity.toDomain(
    isOnline: Boolean = false,
    isSessionReady: Boolean = false,
    isStreaming: Boolean = false,
): PairedDevice = PairedDevice(
    deviceId = deviceId,
    deviceName = deviceName,
    model = model,
    isOnline = isOnline,
    isSessionReady = isSessionReady,
    isStreaming = isStreaming,
    screenWidth = lastScreenWidth,
    screenHeight = lastScreenHeight,
    lastSeenEpochMs = lastSeenEpochMs,
    pairedAtEpochMs = pairedAtEpochMs,
)
