package com.ctrl.client.feature.device_registration.data

import com.ctrl.client.core.database.AdminPairingEntity
import com.ctrl.client.core.database.RegistrationDao
import com.ctrl.client.core.model.PairedAdminInfo
import com.ctrl.client.core.model.QrPairingPayload
import com.ctrl.client.core.security.PinnedTlsSocketFactory
import com.ctrl.client.core.security.SecretCryptoManager
import com.ctrl.client.feature.device_registration.domain.DeviceInfoProvider
import com.ctrl.client.feature.device_registration.domain.RegistrationRepository
import com.ctrl.client.feature.device_registration.domain.StoredPairingCredentials
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomRegistrationRepository @Inject constructor(
    private val registrationDao: RegistrationDao,
    private val secretCryptoManager: SecretCryptoManager,
    private val deviceInfoProvider: DeviceInfoProvider,
) : RegistrationRepository {

    override val pairedAdminFlow: Flow<PairedAdminInfo?> =
        registrationDao.observePairing().map { entity ->
            if (entity == null) null
            else {
                val deviceId = registrationDao.getOrCreateDeviceId()
                entity.toDomain(deviceId)
            }
        }

    override suspend fun getOrCreateDeviceId(): String =
        registrationDao.getOrCreateDeviceId()

    override fun getDeviceName(): String = deviceInfoProvider.getDeviceName()

    override fun getDeviceModel(): String = deviceInfoProvider.getDeviceModel()

    override suspend fun savePairedAdmin(
        payload: QrPairingPayload,
        adminId: String,
        adminName: String,
        deviceSecret: String,
    ): PairedAdminInfo {
        val deviceId = registrationDao.getOrCreateDeviceId()
        val now = System.currentTimeMillis()
        val normalizedFingerprint = PinnedTlsSocketFactory.normalizeFingerprint(payload.certFingerprint)
        val encryptedSecret = secretCryptoManager.encrypt(deviceSecret)
        val entity = AdminPairingEntity(
            adminId = adminId,
            adminName = adminName.ifBlank { payload.adminName },
            lastHost = payload.host,
            port = payload.port,
            serviceName = payload.serviceName,
            certFingerprint = normalizedFingerprint,
            encryptedDeviceSecret = encryptedSecret,
            pairedAtEpochMs = now,
        )
        registrationDao.savePairing(entity)
        return entity.toDomain(deviceId)
    }

    override suspend fun getStoredCredentials(): StoredPairingCredentials? {
        val entity = registrationDao.getPairing() ?: return null
        val deviceId = registrationDao.getOrCreateDeviceId()
        val decryptedSecret = runCatching {
            secretCryptoManager.decrypt(entity.encryptedDeviceSecret)
        }.getOrNull() ?: return null
        return StoredPairingCredentials(
            adminInfo = entity.toDomain(deviceId),
            deviceSecret = decryptedSecret
        )
    }

    override suspend fun updateEndpoint(host: String, port: Int) {
        registrationDao.updateEndpoint(host = host, port = port)
    }

    override suspend fun clearPairing() {
        registrationDao.clearPairing()
    }

    private fun AdminPairingEntity.toDomain(deviceId: String): PairedAdminInfo =
        PairedAdminInfo(
            deviceId = deviceId,
            adminId = adminId,
            adminName = adminName,
            host = lastHost,
            port = port,
            serviceName = serviceName,
            certFingerprint = certFingerprint,
            pairedAtEpochMs = pairedAtEpochMs,
        )
}
