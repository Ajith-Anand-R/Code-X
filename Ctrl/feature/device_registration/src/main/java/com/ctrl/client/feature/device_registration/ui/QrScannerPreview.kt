package com.ctrl.client.feature.device_registration.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

/**
 * Live CameraX preview + offline ZXing [QrScannerAnalyzer] with a minimal dark reticle overlay.
 */
@Composable
fun QrScannerPreview(
    isPaused: Boolean,
    onQrDetected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember(onQrDetected) {
        QrScannerAnalyzer(onQrDetected = onQrDetected)
    }

    LaunchedEffect(isPaused, analyzer) {
        analyzer.setPaused(isPaused)
    }

    DisposableEffect(lifecycleOwner, previewView, analyzer) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        var boundProvider: ProcessCameraProvider? = null

        cameraProviderFuture.addListener(
            {
                runCatching {
                    val provider = cameraProviderFuture.get()
                    boundProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val imageAnalysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { analysis ->
                            analysis.setAnalyzer(analyzerExecutor, analyzer)
                        }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageAnalysis
                    )
                }
            },
            mainExecutor
        )

        onDispose {
            runCatching { boundProvider?.unbindAll() }
            analyzerExecutor.shutdown()
        }
    }

    val accentColor = MaterialTheme.colorScheme.primary
    Box(modifier = modifier) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val boxSize = size.minDimension * 0.66f
            val left = (size.width - boxSize) / 2f
            val top = (size.height - boxSize) / 2f
            val cornerRadius = 24.dp.toPx()
            val cutPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(left, top, left + boxSize, top + boxSize),
                        cornerRadius = CornerRadius(cornerRadius, cornerRadius)
                    )
                )
            }
            clipPath(cutPath, clipOp = ClipOp.Difference) {
                drawRect(Color.Black.copy(alpha = 0.62f))
            }

            val strokeWidth = 3.5.dp.toPx()
            val bracketLen = 28.dp.toPx()
            val right = left + boxSize
            val bottom = top + boxSize

            // Top-left
            drawLine(accentColor, Offset(left, top + bracketLen), Offset(left, top), strokeWidth, StrokeCap.Round)
            drawLine(accentColor, Offset(left, top), Offset(left + bracketLen, top), strokeWidth, StrokeCap.Round)
            // Top-right
            drawLine(accentColor, Offset(right - bracketLen, top), Offset(right, top), strokeWidth, StrokeCap.Round)
            drawLine(accentColor, Offset(right, top), Offset(right, top + bracketLen), strokeWidth, StrokeCap.Round)
            // Bottom-left
            drawLine(accentColor, Offset(left, bottom - bracketLen), Offset(left, bottom), strokeWidth, StrokeCap.Round)
            drawLine(accentColor, Offset(left, bottom), Offset(left + bracketLen, bottom), strokeWidth, StrokeCap.Round)
            // Bottom-right
            drawLine(accentColor, Offset(right - bracketLen, bottom), Offset(right, bottom), strokeWidth, StrokeCap.Round)
            drawLine(accentColor, Offset(right, bottom), Offset(right, bottom - bracketLen), strokeWidth, StrokeCap.Round)

            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(boxSize, boxSize),
                cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                style = Stroke(width = 1.dp.toPx())
            )
        }
        Text(
            text = "Align CodeX QR inside the frame",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.9f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp)
        )
    }
}
