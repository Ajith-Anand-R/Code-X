package com.codex.admin.feature.device_management.domain

import com.codex.admin.core.model.QrPairingPayload
import com.codex.admin.core.model.SignalingJson
import java.nio.charset.StandardCharsets
import java.util.Base64

object PairingPayloadCodec {

    fun encodeJson(payload: QrPairingPayload): String =
        SignalingJson.json.encodeToString(QrPairingPayload.serializer(), payload)

    fun encodePairingCode(payload: QrPairingPayload): String {
        val jsonBytes = encodeJson(payload).toByteArray(StandardCharsets.UTF_8)
        val base64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(jsonBytes)
        return "CODEX:$base64Url"
    }

    fun decodePairingCode(code: String): QrPairingPayload {
        val trimmed = code.trim()
        val json = when {
            trimmed.startsWith("CODEX:", ignoreCase = true) -> {
                val encoded = trimmed.substringAfter(':').trim()
                val bytes = Base64.getUrlDecoder().decode(encoded)
                String(bytes, StandardCharsets.UTF_8)
            }
            trimmed.startsWith("{") -> trimmed
            else -> throw IllegalArgumentException("Unsupported pairing code format")
        }
        return SignalingJson.json.decodeFromString(QrPairingPayload.serializer(), json)
    }
}
