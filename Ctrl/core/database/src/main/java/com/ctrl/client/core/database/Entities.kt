package com.ctrl.client.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persists the unique device identifier generated once on this client device.
 */
@Entity(tableName = "local_device")
data class LocalDeviceEntity(
    val deviceId: String,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    @PrimaryKey
    val id: Int = SINGLETON_ROW_ID,
) {
    companion object {
        const val SINGLETON_ROW_ID = 1
    }
}

/**
 * Persists the single paired CodeX admin workstation and encrypted device secret.
 */
@Entity(tableName = "admin_pairing")
data class AdminPairingEntity(
    val adminId: String,
    val adminName: String,
    val lastHost: String,
    val port: Int,
    val serviceName: String,
    val certFingerprint: String,
    val encryptedDeviceSecret: String,
    val pairedAtEpochMs: Long,
    @PrimaryKey
    val id: Int = SINGLETON_ROW_ID,
) {
    companion object {
        const val SINGLETON_ROW_ID = 1
    }
}
