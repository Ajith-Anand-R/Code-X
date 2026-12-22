package com.codex.admin.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AdminAuthDao {

    @Query("SELECT * FROM admin_credentials WHERE id = 1 LIMIT 1")
    fun observeCredential(): Flow<AdminCredentialEntity?>

    @Query("SELECT * FROM admin_credentials WHERE id = 1 LIMIT 1")
    suspend fun getCredential(): AdminCredentialEntity?

    @Upsert
    suspend fun upsertCredential(credential: AdminCredentialEntity)

    @Query(
        "UPDATE admin_credentials " +
            "SET pinHashBase64 = :pinHashBase64, pinSaltBase64 = :pinSaltBase64, " +
            "failedAttempts = 0, lockoutUntilEpochMs = 0, updatedAtEpochMs = :updatedAtEpochMs " +
            "WHERE id = 1",
    )
    suspend fun updatePin(
        pinHashBase64: String,
        pinSaltBase64: String,
        updatedAtEpochMs: Long,
    )

    @Query(
        "UPDATE admin_credentials " +
            "SET failedAttempts = :failedAttempts, lockoutUntilEpochMs = :lockoutUntilEpochMs, " +
            "updatedAtEpochMs = :updatedAtEpochMs " +
            "WHERE id = 1",
    )
    suspend fun updateLockoutState(
        failedAttempts: Int,
        lockoutUntilEpochMs: Long,
        updatedAtEpochMs: Long,
    )

    @Query("DELETE FROM admin_credentials")
    suspend fun clear()
}
