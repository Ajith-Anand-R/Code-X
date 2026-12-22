package com.codex.admin.feature.authentication.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.admin.feature.authentication.ui.components.NumericKeypad
import com.codex.admin.feature.authentication.ui.components.PinDotsIndicator

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    onAuthSuccess: () -> Unit,
    onCancelChangePin: (() -> Unit)? = null,
    viewModel: AuthViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                AuthEvent.Authenticated, AuthEvent.PinChanged -> onAuthSuccess()
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (uiState.isChangePinFlow && onCancelChangePin != null) {
                TopAppBar(
                    title = { Text("Change Admin PIN") },
                    navigationIcon = {
                        IconButton(onClick = onCancelChangePin) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        }
    ) { paddingValues ->
        if (uiState.step == AuthStep.LOADING) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (uiState.step == AuthStep.SETUP_CREATE || uiState.step == AuthStep.SETUP_CONFIRM) {
                            Icons.Rounded.Shield
                        } else {
                            Icons.Rounded.Lock
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = stepTitle(uiState.step),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stepSubtitle(uiState.step),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(32.dp))

                PinDotsIndicator(
                    enteredLength = uiState.enteredPin.length,
                    isError = uiState.errorMessage != null || uiState.isLockedOut,
                    errorTrigger = uiState.errorTrigger
                )

                Spacer(modifier = Modifier.height(20.dp))

                AnimatedVisibility(visible = uiState.isLockedOut) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Timer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Locked out. Try again in ${uiState.lockoutSecondsRemaining}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = !uiState.isLockedOut && uiState.errorMessage != null) {
                    Text(
                        text = uiState.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }

            NumericKeypad(
                enabled = uiState.isKeypadEnabled,
                onDigitClick = viewModel::onDigitPressed,
                onBackspaceClick = viewModel::onBackspacePressed,
                onClearClick = viewModel::onClearPressed,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }
    }
}

private fun stepTitle(step: AuthStep): String = when (step) {
    AuthStep.LOADING -> ""
    AuthStep.SETUP_CREATE -> "Set 4-Digit Admin PIN"
    AuthStep.SETUP_CONFIRM -> "Confirm 4-Digit Admin PIN"
    AuthStep.UNLOCK -> "Unlock CodeX Admin"
    AuthStep.CHANGE_VERIFY_CURRENT -> "Verify Current PIN"
    AuthStep.CHANGE_NEW_PIN -> "Enter New 4-Digit PIN"
    AuthStep.CHANGE_CONFIRM_PIN -> "Confirm New 4-Digit PIN"
}

private fun stepSubtitle(step: AuthStep): String = when (step) {
    AuthStep.LOADING -> ""
    AuthStep.SETUP_CREATE -> "Choose a 4-digit PIN to protect your local admin console"
    AuthStep.SETUP_CONFIRM -> "Re-enter your 4-digit PIN to confirm"
    AuthStep.UNLOCK -> "Enter your 4-digit PIN to access paired devices"
    AuthStep.CHANGE_VERIFY_CURRENT -> "Enter your existing 4-digit PIN to continue"
    AuthStep.CHANGE_NEW_PIN -> "Choose a new 4-digit admin PIN"
    AuthStep.CHANGE_CONFIRM_PIN -> "Re-enter your new 4-digit PIN"
}
