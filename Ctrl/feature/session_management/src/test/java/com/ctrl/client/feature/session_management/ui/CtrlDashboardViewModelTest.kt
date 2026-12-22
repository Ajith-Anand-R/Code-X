package com.ctrl.client.feature.session_management.ui

import android.app.Activity
import android.content.Intent
import com.ctrl.client.feature.session_management.SessionCoordinator
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Test

class CtrlDashboardViewModelTest {

    private val stateFlow = MutableStateFlow(SessionCoordinatorState())
    private val coordinator = mockk<SessionCoordinator>(relaxed = true) {
        every { state } returns stateFlow
        every { onBeforeRequestMediaProjection() } returns true
    }

    @Test
    fun `delegates actions to SessionCoordinator`() {
        val vm = CtrlDashboardViewModel(coordinator)
        val intent = mockk<Intent>()

        assertTrue(vm.onBeforeRequestMediaProjection())
        vm.onMediaProjectionResult(Activity.RESULT_OK, intent)
        vm.onStopScreenSharing()
        vm.onReconnect()
        vm.onUnpair()

        verify(exactly = 1) { coordinator.onBeforeRequestMediaProjection() }
        verify(exactly = 1) { coordinator.onMediaProjectionConsentResult(Activity.RESULT_OK, intent) }
        verify(exactly = 1) { coordinator.stopScreenSharing() }
        verify(exactly = 1) { coordinator.reconnectNow() }
        verify(exactly = 1) { coordinator.unpair() }
    }
}
