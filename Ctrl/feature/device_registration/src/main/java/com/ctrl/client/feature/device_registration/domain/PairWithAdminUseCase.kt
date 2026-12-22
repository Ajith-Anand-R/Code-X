package com.ctrl.client.feature.device_registration.domain

import com.ctrl.client.core.model.PairedAdminInfo
import com.ctrl.client.feature.local_connection.CtrlSignalingClient
import javax.inject.Inject

/**
 * Parses a QR payload or pasted pairing code, opens a pinned WSS connection to CodeX,
 * sends `PairRequest`, encrypts the returned `deviceSecret`, and persists the pairing in Room.
 */
class PairWithAdminUseCase @Inject constructor(
    private val qrPayloadParser: QrPayloadParser,
    private val registrationRepository: RegistrationRepository,
    private val signalingClient: CtrlSignalingClient,
) {
    suspend operator fun invoke(rawInput: String): Result<PairedAdminInfo> {
        val payload = qrPayloadParser.parse(rawInput).getOrElse { error ->
            return Result.failure(error)
        }

        val deviceId = registrationRepository.getOrCreateDeviceId()
        val deviceName = registrationRepository.getDeviceName()
        val model = registrationRepository.getDeviceModel()

        val accepted = signalingClient.pairWithAdmin(
            payload = payload,
            deviceId = deviceId,
            deviceName = deviceName,
            model = model
        ).getOrElse { error ->
            return Result.failure(error)
        }

        val saved = runCatching {
            registrationRepository.savePairedAdmin(
                payload = payload,
                adminId = accepted.adminId,
                adminName = accepted.adminName,
                deviceSecret = accepted.deviceSecret
            )
        }
        return saved
    }
}
