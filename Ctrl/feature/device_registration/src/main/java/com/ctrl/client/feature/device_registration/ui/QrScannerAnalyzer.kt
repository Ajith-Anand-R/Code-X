package com.ctrl.client.feature.device_registration.ui

import android.graphics.ImageFormat
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline CameraX [ImageAnalysis.Analyzer] powered by ZXing [QRCodeReader].
 * Uses zero Google Play Services dependencies and extracts luminance directly from YUV_420_888.
 */
class QrScannerAnalyzer(
    private val onQrDetected: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val reader = QRCodeReader()
    private val hints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true
    )
    private val paused = AtomicBoolean(false)

    fun setPaused(isPaused: Boolean) {
        paused.set(isPaused)
    }

    override fun analyze(imageProxy: ImageProxy) {
        try {
            if (paused.get()) return
            if (imageProxy.format != ImageFormat.YUV_420_888 &&
                imageProxy.format != ImageFormat.YUV_422_888 &&
                imageProxy.format != ImageFormat.YUV_444_888
            ) {
                return
            }
            val yPlane = imageProxy.planes.firstOrNull() ?: return
            val buffer = yPlane.buffer
            val data = ByteArray(buffer.remaining())
            buffer.get(data)

            val width = imageProxy.width
            val height = imageProxy.height
            val rowStride = yPlane.rowStride

            val source = PlanarYUVLuminanceSource(
                data,
                rowStride,
                height,
                0,
                0,
                width,
                height,
                false
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val result = reader.decode(bitmap, hints)
            val text = result.text?.trim()
            if (!text.isNullOrEmpty() && paused.compareAndSet(false, true)) {
                onQrDetected(text)
            }
        } catch (_: ReaderException) {
            // Normal frame without a readable QR code
        } finally {
            reader.reset()
            imageProxy.close()
        }
    }
}
