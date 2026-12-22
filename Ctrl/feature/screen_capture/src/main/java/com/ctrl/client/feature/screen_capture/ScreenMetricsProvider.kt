package com.ctrl.client.feature.screen_capture

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * Resolves physical display width, height, and density DPI across Android 10–17 (API 29–36).
 */
internal object ScreenMetricsProvider {

    private const val FALLBACK_WIDTH = 1080
    private const val FALLBACK_HEIGHT = 1920
    private const val FALLBACK_DPI = 420

    fun getCurrentDimensions(context: Context): ScreenDimensions {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            ?: return ScreenDimensions(FALLBACK_WIDTH, FALLBACK_HEIGHT, FALLBACK_DPI)

        val densityDpi = context.resources.displayMetrics.densityDpi.takeIf { it > 0 } ?: FALLBACK_DPI

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            ScreenDimensions(
                width = bounds.width().takeIf { it > 0 } ?: FALLBACK_WIDTH,
                height = bounds.height().takeIf { it > 0 } ?: FALLBACK_HEIGHT,
                densityDpi = densityDpi,
            )
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay?.getRealMetrics(metrics)
            ScreenDimensions(
                width = metrics.widthPixels.takeIf { it > 0 } ?: FALLBACK_WIDTH,
                height = metrics.heightPixels.takeIf { it > 0 } ?: FALLBACK_HEIGHT,
                densityDpi = metrics.densityDpi.takeIf { it > 0 } ?: densityDpi,
            )
        }
    }
}
