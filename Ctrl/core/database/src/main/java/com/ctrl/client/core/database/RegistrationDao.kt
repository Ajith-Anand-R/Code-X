package com.ctrl.client.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Dao
interface RegistrationDao {

    @Query("SELECT * FROM admin_pairing LIMIT 1")
    fun observePairing(): Flow<AdminPairingEntity?>

    @Query("SELECT * FROM admin_pairing LIMIT 1")
    suspend fun getPairing(): AdminPairingEntity?

    @Query("SELECT * FROM local_device WHERE id = 1 LIMIT 1")
    suspend fun getLocalDevice(): LocalDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLocalDevice(entity: LocalDeviceEntity): Long

    @Transaction
    suspend fun getOrCreateDeviceId(): String {
        val existing = getLocalDevice()
        if (existing != null) return existing.deviceId
        val generated = UUID.randomUUID().toString()
        insertLocalDevice(
            LocalDeviceEntity(
                deviceId = generated,
                createdAtEpochMs = System.currentTimeMillis(),
            )
        )
        return getLocalDevice()?.deviceId ?: generated
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPairing(pairing: AdminPairingEntity)

    @Transaction
    suspend fun savePairing(pairing: AdminPairingEntity) {
        clearPairing()
        upsertPairing(pairing)
    }

    @Query("DELETE FROM admin_pairing")
    suspend fun clearPairing()

    @Query("UPDATE admin_pairing SET lastHost = :host")
    suspend fun updateHost(host: String)

    @Query("UPDATE admin_pairing SET lastHost = :host, port = :port")
    suspend fun updateEndpoint(host: String, port: Int)
}
