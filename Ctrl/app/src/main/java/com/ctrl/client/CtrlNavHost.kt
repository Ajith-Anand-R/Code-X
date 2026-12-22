package com.ctrl.client

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ctrl.client.feature.device_registration.ui.RegistrationScreen
import com.ctrl.client.feature.session_management.ui.CtrlDashboardScreen

object CtrlRoutes {
    const val REGISTRATION = "registration"
    const val DASHBOARD = "dashboard"
}

@Composable
fun CtrlNavHost(
    onRequestCameraPermission: (onResult: (Boolean) -> Unit) -> Unit,
    onRequestScreenCapture: (onResult: (resultCode: Int, data: Intent?) -> Unit) -> Unit,
    onEnsureNotificationPermission: () -> Unit,
    modifier: Modifier = Modifier,
    entryViewModel: AppEntryViewModel = hiltViewModel(),
) {
    val startState by entryViewModel.startState.collectAsStateWithLifecycle()

    if (startState is AppStartState.Loading) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        return
    }

    val navController = rememberNavController()
    val startDestination = when (startState) {
        AppStartState.Paired -> CtrlRoutes.DASHBOARD
        AppStartState.NeedsPairing,
        AppStartState.Loading -> CtrlRoutes.REGISTRATION
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier.fillMaxSize()
    ) {
        composable(CtrlRoutes.REGISTRATION) {
            RegistrationScreen(
                onRequestCameraPermission = onRequestCameraPermission,
                onPairedSuccess = {
                    navController.navigate(CtrlRoutes.DASHBOARD) {
                        popUpTo(CtrlRoutes.REGISTRATION) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(CtrlRoutes.DASHBOARD) {
            LaunchedEffect(Unit) {
                onEnsureNotificationPermission()
            }
            CtrlDashboardScreen(
                onRequestScreenCapture = onRequestScreenCapture,
                onUnpaired = {
                    navController.navigate(CtrlRoutes.REGISTRATION) {
                        popUpTo(CtrlRoutes.DASHBOARD) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }
    }
}
