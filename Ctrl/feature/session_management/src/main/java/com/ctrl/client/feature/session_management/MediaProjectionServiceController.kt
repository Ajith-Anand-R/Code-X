package com.ctrl.client.feature.session_management

import android.content.Context
import android.content.Intent
import com.ctrl.client.feature.screen_capture.MediaProjectionForegroundService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abstraction over [MediaProjectionForegroundService] start/stop operations
 * so [SessionCoordinator] remains unit-testable on the JVM.
 */
interface MediaProjectionServiceController {
    fun startProjection(resultCode: Int, resultData: Intent)
    fun stopProjection()
}

@Singleton
class AndroidMediaProjectionServiceController @Inject constructor(
    @ApplicationContext private val context: Context,
) : MediaProjectionServiceController {

    override fun startProjection(resultCode: Int, resultData: Intent) {
        MediaProjectionForegroundService.start(context, resultCode, resultData)
    }

    override fun stopProjection() {
        MediaProjectionForegroundService.stop(context)
    }
}
