package com.ctrl.client.feature.device_registration.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Dialog allowing the user to enter or paste a CodeX pairing code / JSON payload
 * for camera-less pairing or quick setup.
 */
@Composable
fun PastePairingCodeDialog(
    isPairing: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var codeText by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isPairing) onDismiss() },
        title = {
            Text(
                text = "Enter Pairing Code",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Paste the pairing code or QR payload shown on your CodeX Admin device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = codeText,
                    onValueChange = { codeText = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isPairing,
                    label = { Text("Pairing code or JSON") },
                    placeholder = { Text("Paste CodeX pairing payload...") },
                    minLines = 3,
                    maxLines = 5,
                    isError = errorMessage != null
                )
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(codeText.trim()) },
                enabled = !isPairing && codeText.isNotBlank()
            ) {
                Text(if (isPairing) "Pairing..." else "Pair")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isPairing
            ) {
                Text("Cancel")
            }
        }
    )
}
