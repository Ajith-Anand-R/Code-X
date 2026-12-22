package com.codex.admin.feature.local_server.domain.repository

/**
 * Persisted paired-device record used by the signaling protocol handler.
 * Abstracted from Room so pairing and HMAC verification can be tested in pure JVM tests.
 */
data class StoredPairedDevice(
    val deviceId: String,
    val deviceName: String,
    val model: String,
    val encryptedDeviceSecret: String,
    val lastScreenWidth: Int = 0,
    val lastScreenHeight: Int = 0,
    val lastSeenEpochMs: Long = 0L,
    val pairedAtEpochMs: Long = 0L,
)

/**
 * Local CodeX admin identity included in PairAccepted and AuthOk replies.
 */
data class AdminIdentity(
    val adminId: String,
    val adminName: String,
)

/**
 * Persistence boundary for paired device credentials and local admin identity.
 */
interface PairedDeviceStore {
    suspend fun getById(deviceId: String): StoredPairedDevice?
    suspend fun savePairedDevice(device: StoredPairedDevice)
    suspend fun updateLastSeen(deviceId: String, lastSeenEpochMs: Long)
    suspend fun updateScreenResolution(
        deviceId: String,
        screenWidth: Int,
        screenHeight: Int,
        lastSeenEpochMs: Long,
    )
    suspend fun deleteById(deviceId: String)
    suspend fun getAdminIdentity(): AdminIdentity
}
