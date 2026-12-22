package com.codex.admin.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.codex.admin.feature.authentication.ui.AuthScreen
import com.codex.admin.feature.authentication.ui.AuthViewModel
import com.codex.admin.feature.dashboard.ui.DashboardScreen
import com.codex.admin.feature.device_management.ui.DeviceManagementScreen
import com.codex.admin.feature.webrtc_receiver.ui.ScreenViewerScreen

object CodeXRoutes {
    const val AUTH_BASE = "auth"
    const val AUTH_ROUTE = "$AUTH_BASE?${AuthViewModel.ARG_CHANGE_PIN}={${AuthViewModel.ARG_CHANGE_PIN}}"

    const val DASHBOARD = "dashboard"

    const val ARG_OPEN_QR = "openQr"
    const val DEVICE_MANAGEMENT_BASE = "device_management"
    const val DEVICE_MANAGEMENT_ROUTE = "$DEVICE_MANAGEMENT_BASE?$ARG_OPEN_QR={$ARG_OPEN_QR}"

    const val ARG_DEVICE_ID = "deviceId"
    const val SCREEN_VIEWER_ROUTE = "screen_viewer/{$ARG_DEVICE_ID}"

    fun authRoute(changePin: Boolean = false): String =
        "$AUTH_BASE?${AuthViewModel.ARG_CHANGE_PIN}=$changePin"

    fun deviceManagementRoute(openQr: Boolean = false): String =
        "$DEVICE_MANAGEMENT_BASE?$ARG_OPEN_QR=$openQr"

    fun screenViewerRoute(deviceId: String): String =
        "screen_viewer/${Uri.encode(deviceId)}"
}

@Composable
fun CodeXNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController()
) {
    NavHost(
        navController = navController,
        startDestination = CodeXRoutes.AUTH_ROUTE,
        modifier = modifier
    ) {
        composable(
            route = CodeXRoutes.AUTH_ROUTE,
            arguments = listOf(
                navArgument(AuthViewModel.ARG_CHANGE_PIN) {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val isChangePin = backStackEntry.arguments?.getBoolean(AuthViewModel.ARG_CHANGE_PIN) == true
            AuthScreen(
                onAuthSuccess = {
                    if (isChangePin) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(CodeXRoutes.DASHBOARD) {
                            popUpTo(CodeXRoutes.AUTH_ROUTE) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
                onCancelChangePin = if (isChangePin) {
                    { navController.popBackStack() }
                } else {
                    null
                }
            )
        }

        composable(route = CodeXRoutes.DASHBOARD) {
            DashboardScreen(
                onPairDeviceClick = {
                    navController.navigate(CodeXRoutes.deviceManagementRoute(openQr = true)) {
                        launchSingleTop = true
                    }
                },
                onManageDevicesClick = {
                    navController.navigate(CodeXRoutes.deviceManagementRoute(openQr = false)) {
                        launchSingleTop = true
                    }
                },
                onMirrorScreenClick = { deviceId ->
                    navController.navigate(CodeXRoutes.screenViewerRoute(deviceId)) {
                        launchSingleTop = true
                    }
                },
                onChangePinClick = {
                    navController.navigate(CodeXRoutes.authRoute(changePin = true)) {
                        launchSingleTop = true
                    }
                },
                onLockAppClick = {
                    navController.navigate(CodeXRoutes.authRoute(changePin = false)) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(
            route = CodeXRoutes.DEVICE_MANAGEMENT_ROUTE,
            arguments = listOf(
                navArgument(CodeXRoutes.ARG_OPEN_QR) {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val openQr = backStackEntry.arguments?.getBoolean(CodeXRoutes.ARG_OPEN_QR) == true
            DeviceManagementScreen(
                onNavigateBack = { navController.popBackStack() },
                openPairingInitially = openQr
            )
        }

        composable(
            route = CodeXRoutes.SCREEN_VIEWER_ROUTE,
            arguments = listOf(
                navArgument(CodeXRoutes.ARG_DEVICE_ID) {
                    type = NavType.StringType
                }
            )
        ) { backStackEntry ->
            val deviceId = backStackEntry.arguments?.getString(CodeXRoutes.ARG_DEVICE_ID).orEmpty()
            ScreenViewerScreen(
                deviceId = deviceId,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
