package com.ctrl.client.feature.device_registration.domain

import com.ctrl.client.core.model.QrPairingPayload
import com.ctrl.client.core.model.SignalingJson
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.inject.Inject

/**
 * Parses and validates QR code JSON payloads, Base64 pairing codes, or `codex://pair?...` URIs
 * into a [QrPairingPayload]. Pure Kotlin with zero Play Services or Android framework dependencies.
 */
class QrPayloadParser @Inject constructor() {

    fun parse(
        rawInput: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Result<QrPairingPayload> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pairing payload is empty"))
        }

        val payloadResult = when {
            trimmed.startsWith("{") -> decodeJson(trimmed)
            trimmed.startsWith("codex://", ignoreCase = true) ||
                trimmed.startsWith("ctrl://", ignoreCase = true) -> decodeUri(trimmed)
            trimmed.startsWith("CODEX:", ignoreCase = true) ->
                decodeBase64Json(trimmed.substringAfter(':').trim())
            else -> decodeJson(trimmed).recoverCatching { decodeBase64Json(trimmed).getOrThrow() }
        }

        return payloadResult.mapCatching { payload ->
            validate(payload, nowEpochMs)
            payload
        }
    }

    private fun decodeJson(json: String): Result<QrPairingPayload> = runCatching {
        SignalingJson.decodeFromString(QrPairingPayload.serializer(), json)
    }

    private fun decodeBase64Json(encoded: String): Result<QrPairingPayload> = runCatching {
        val cleaned = encoded.replace("\\s+".toRegex(), "")
        val bytes = runCatching { Base64.getUrlDecoder().decode(cleaned) }
            .getOrElse { Base64.getDecoder().decode(cleaned) }
        val json = String(bytes, StandardCharsets.UTF_8)
        SignalingJson.decodeFromString(QrPairingPayload.serializer(), json)
    }

    private fun decodeUri(rawUri: String): Result<QrPairingPayload> = runCatching {
        val uri = URI(rawUri)
        val query = uri.rawQuery ?: throw IllegalArgumentException("Missing pairing query parameters")
        val params = query.split("&")
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else {
                    val key = URLDecoder.decode(part.substring(0, idx), StandardCharsets.UTF_8.name())
                    val value = URLDecoder.decode(part.substring(idx + 1), StandardCharsets.UTF_8.name())
                    key to value
                }
            }
            .toMap()

        params["data"]?.let { encoded ->
            return decodeBase64Json(encoded)
        }

        QrPairingPayload(
            adminId = params["adminId"].orEmpty(),
            adminName = params["adminName"].orEmpty().ifBlank { "CodeX Admin" },
            host = params["host"].orEmpty(),
            port = params["port"]?.toIntOrNull() ?: -1,
            serviceName = params["serviceName"].orEmpty().ifBlank { "_codex-ctrl._tcp." },
            certFingerprint = params["certFingerprint"].orEmpty(),
            pairingToken = params["pairingToken"].orEmpty(),
            expiresAtEpochMs = params["expiresAtEpochMs"]?.toLongOrNull() ?: 0L
        )
    }

    private fun validate(payload: QrPairingPayload, nowEpochMs: Long) {
        require(payload.adminId.isNotBlank()) { "Missing adminId in pairing payload" }
        require(payload.host.isNotBlank()) { "Missing host IP in pairing payload" }
        require(payload.port in 1..65535) { "Invalid port ${payload.port} in pairing payload" }
        require(payload.certFingerprint.isNotBlank()) { "Missing certFingerprint in pairing payload" }
        require(payload.pairingToken.isNotBlank()) { "Missing pairingToken in pairing payload" }
        if (payload.isExpired(nowEpochMs)) {
            throw IllegalStateException("Pairing code has expired. Refresh QR on CodeX and try again.")
        }
    }
}
