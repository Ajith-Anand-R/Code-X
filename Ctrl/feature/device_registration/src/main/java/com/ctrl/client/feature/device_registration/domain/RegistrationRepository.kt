package com.ctrl.client.feature.device_registration.domain

import com.ctrl.client.core.model.PairedAdminInfo
import com.ctrl.client.core.model.QrPairingPayload
import kotlinx.coroutines.flow.Flow

/**
 * Decrypted pairing credentials needed to authenticate a WSS session with the paired CodeX admin.
 */
data class StoredPairingCredentials(
    val adminInfo: PairedAdminInfo,
    val deviceSecret: String,
)

/**
 * Manages local device identity and paired CodeX Admin credentials.
 */
interface RegistrationRepository {
    val pairedAdminFlow: Flow<PairedAdminInfo?>

    suspend fun getOrCreateDeviceId(): String
    fun getDeviceName(): String
    fun getDeviceModel(): String

    suspend fun savePairedAdmin(
        payload: QrPairingPayload,
        adminId: String,
        adminName: String,
        deviceSecret: String,
    ): PairedAdminInfo

    suspend fun getStoredCredentials(): StoredPairingCredentials?
    suspend fun updateEndpoint(host: String, port: Int)
    suspend fun clearPairing()
}
