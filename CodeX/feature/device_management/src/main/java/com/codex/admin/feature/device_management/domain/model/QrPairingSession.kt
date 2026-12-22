package com.codex.admin.feature.device_management.domain.model

import android.graphics.Bitmap
import com.codex.admin.core.model.QrPairingPayload
import com.codex.admin.feature.device_management.ui.QrMatrix

data class QrPairingSession(
    val payload: QrPairingPayload,
    val qrJson: String,
    val pairingCode: String,
    val qrMatrix: QrMatrix,
    val qrBitmap: Bitmap? = null,
) {
    val expiresAtEpochMs: Long get() = payload.expiresAtEpochMs
}
