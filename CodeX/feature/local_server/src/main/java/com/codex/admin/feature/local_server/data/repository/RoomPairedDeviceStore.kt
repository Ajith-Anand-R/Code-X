package com.codex.admin.feature.local_server.data.repository

import android.content.Context
import android.os.Build
import com.codex.admin.core.database.AdminAuthDao
import com.codex.admin.core.database.PairedDeviceDao
import com.codex.admin.core.database.PairedDeviceEntity
import com.codex.admin.feature.local_server.domain.repository.AdminIdentity
import com.codex.admin.feature.local_server.domain.repository.PairedDeviceStore
import com.codex.admin.feature.local_server.domain.repository.StoredPairedDevice
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed [PairedDeviceStore] delegating persistence to [PairedDeviceDao] and [AdminAuthDao].
 */
@Singleton
class RoomPairedDeviceStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pairedDeviceDao: PairedDeviceDao,
    private val adminAuthDao: AdminAuthDao,
) : PairedDeviceStore {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override suspend fun getById(deviceId: String): StoredPairedDevice? =
        pairedDeviceDao.getById(deviceId)?.toStored()

    override suspend fun savePairedDevice(device: StoredPairedDevice) {
        pairedDeviceDao.upsert(device.toEntity())
    }

    override suspend fun updateLastSeen(deviceId: String, lastSeenEpochMs: Long) {
        pairedDeviceDao.updateLastSeen(deviceId, lastSeenEpochMs)
    }

    override suspend fun updateScreenResolution(
        deviceId: String,
        screenWidth: Int,
        screenHeight: Int,
        lastSeenEpochMs: Long,
    ) {
        pairedDeviceDao.updateScreenResolution(
            deviceId = deviceId,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            lastSeenEpochMs = lastSeenEpochMs,
        )
    }

    override suspend fun deleteById(deviceId: String) {
        pairedDeviceDao.deleteById(deviceId)
    }

    override suspend fun getAdminIdentity(): AdminIdentity {
        val credential = adminAuthDao.getCredential()
        if (credential != null) {
            return AdminIdentity(
                adminId = credential.adminId,
                adminName = credential.adminName,
            )
        }
        val fallbackId = getOrCreateFallbackAdminId()
        val fallbackName = Build.MODEL?.takeIf { it.isNotBlank() } ?: DEFAULT_ADMIN_NAME
        return AdminIdentity(adminId = fallbackId, adminName = fallbackName)
    }

    @Synchronized
    private fun getOrCreateFallbackAdminId(): String {
        val existing = prefs.getString(KEY_FALLBACK_ADMIN_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_FALLBACK_ADMIN_ID, generated).apply()
        return generated
    }

    private fun PairedDeviceEntity.toStored(): StoredPairedDevice = StoredPairedDevice(
        deviceId = deviceId,
        deviceName = deviceName,
        model = model,
        encryptedDeviceSecret = encryptedDeviceSecret,
        lastScreenWidth = lastScreenWidth,
        lastScreenHeight = lastScreenHeight,
        lastSeenEpochMs = lastSeenEpochMs,
        pairedAtEpochMs = pairedAtEpochMs,
    )

    private fun StoredPairedDevice.toEntity(): PairedDeviceEntity = PairedDeviceEntity(
        deviceId = deviceId,
        deviceName = deviceName,
        model = model,
        encryptedDeviceSecret = encryptedDeviceSecret,
        lastScreenWidth = lastScreenWidth,
        lastScreenHeight = lastScreenHeight,
        lastSeenEpochMs = lastSeenEpochMs,
        pairedAtEpochMs = pairedAtEpochMs,
    )

    companion object {
        private const val PREFS_NAME = "codex_local_server_prefs"
        private const val KEY_FALLBACK_ADMIN_ID = "fallback_admin_id"
        private const val DEFAULT_ADMIN_NAME = "CodeX Admin"
    }
}
