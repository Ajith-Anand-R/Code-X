package com.codex.admin.feature.device_management.domain.usecase

import android.graphics.Bitmap
import com.codex.admin.feature.device_management.domain.PairingPayloadCodec
import com.codex.admin.feature.device_management.domain.model.QrPairingSession
import com.codex.admin.feature.device_management.domain.repository.DeviceManagementRepository
import com.codex.admin.feature.device_management.ui.QrBitmapGenerator
import com.codex.admin.feature.device_management.ui.QrMatrix
import javax.inject.Inject

fun interface QrBitmapRenderer {
    fun render(matrix: QrMatrix): Bitmap?
}

class CreateQrPairingSessionUseCase @Inject constructor(
    private val repository: DeviceManagementRepository,
    private val bitmapRenderer: QrBitmapRenderer
) {
    suspend operator fun invoke(
        ttlMs: Long = DEFAULT_TTL_MS,
        qrSizePx: Int = DEFAULT_QR_SIZE_PX
    ): Result<QrPairingSession> = runCatching {
        val payload = repository.createQrPairingPayload(ttlMs)
        val qrJson = PairingPayloadCodec.encodeJson(payload)
        val pairingCode = PairingPayloadCodec.encodePairingCode(payload)
        val qrMatrix = QrBitmapGenerator.encodeMatrix(content = qrJson, sizePx = qrSizePx)
        val qrBitmap = bitmapRenderer.render(qrMatrix)

        QrPairingSession(
            payload = payload,
            qrJson = qrJson,
            pairingCode = pairingCode,
            qrMatrix = qrMatrix,
            qrBitmap = qrBitmap
        )
    }

    companion object {
        const val DEFAULT_TTL_MS = 5L * 60L * 1000L
        const val DEFAULT_QR_SIZE_PX = 640
    }
}
