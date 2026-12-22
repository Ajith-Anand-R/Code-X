package com.codex.admin.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Stores the single local CodeX admin identity, hashed 4-digit PIN, and lockout state.
 */
@Entity(tableName = "admin_credentials")
data class AdminCredentialEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ROW_ID,
    val adminId: String,
    val adminName: String,
    val pinHashBase64: String,
    val pinSaltBase64: String,
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
) {
    companion object {
        const val SINGLETON_ROW_ID = 1
    }
}
