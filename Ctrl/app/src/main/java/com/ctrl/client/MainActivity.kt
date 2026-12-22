package com.ctrl.client

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.ctrl.client.ui.theme.CtrlDarkTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var pendingCameraCallback: ((Boolean) -> Unit)? = null
    private var pendingScreenCaptureCallback: ((Int, Intent?) -> Unit)? = null

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val callback = pendingCameraCallback
            pendingCameraCallback = null
            callback?.invoke(granted)
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            // Foreground service starts regardless; notification shows if granted.
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = pendingScreenCaptureCallback
            pendingScreenCaptureCallback = null
            callback?.invoke(result.resultCode, result.data)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )
        super.onCreate(savedInstanceState)

        setContent {
            CtrlDarkTheme {
                CtrlNavHost(
                    onRequestCameraPermission = ::requestCameraPermissionIfNeeded,
                    onRequestScreenCapture = ::launchScreenCaptureConsent,
                    onEnsureNotificationPermission = ::requestNotificationPermissionIfNeeded
                )
            }
        }
    }

    private fun requestCameraPermissionIfNeeded(onResult: (Boolean) -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            onResult(true)
        } else {
            pendingCameraCallback = onResult
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun launchScreenCaptureConsent(onResult: (Int, Intent?) -> Unit) {
        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (projectionManager == null) {
            onResult(RESULT_CANCELED, null)
            return
        }
        pendingScreenCaptureCallback = onResult
        screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
    }
}
