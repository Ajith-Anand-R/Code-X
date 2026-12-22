package com.codex.admin.feature.webrtc_receiver.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.admin.core.model.QualityTier
import com.codex.admin.core.model.StreamQualityMetrics
import com.codex.admin.feature.webrtc_receiver.domain.model.StreamViewerUiState
import com.codex.admin.feature.webrtc_receiver.domain.model.ViewerConnectionState
import org.webrtc.SurfaceViewRenderer
import java.util.Locale

/**
 * Full-bleed live screen viewer displaying the remote Ctrl device stream over LAN WebRTC.
 */
@Composable
fun ScreenViewerScreen(
    deviceId: String,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ScreenViewerViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val view = LocalView.current
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var showHudInFullscreen by remember { mutableStateOf(true) }

    LaunchedEffect(deviceId) {
        viewModel.startViewing(deviceId)
    }

    DisposableEffect(uiState.isFullscreen, activity, view) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            if (uiState.isFullscreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (window != null) {
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val isHudVisible = !uiState.isFullscreen || showHudInFullscreen

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (uiState.isFullscreen) {
                    showHudInFullscreen = !showHudInFullscreen
                }
            },
    ) {
        AndroidView(
            factory = { androidContext ->
                SurfaceViewRenderer(androidContext).also { renderer ->
                    viewModel.bindRenderer(renderer)
                }
            },
            onRelease = { renderer ->
                viewModel.unbindRenderer(renderer)
            },
            modifier = Modifier.fillMaxSize(),
        )

        StatusOverlay(
            uiState = uiState,
            onRetry = { viewModel.retryConnection() },
            onDisconnectAndBack = {
                viewModel.disconnect()
                onNavigateBack()
            },
            modifier = Modifier.align(Alignment.Center),
        )

        AnimatedVisibility(
            visible = isHudVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .then(
                    if (uiState.isFullscreen) {
                        Modifier.padding(16.dp)
                    } else {
                        Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    },
                ),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ViewerTopBar(
                    uiState = uiState,
                    onBack = {
                        viewModel.disconnect()
                        onNavigateBack()
                    },
                    onToggleStats = { viewModel.toggleStatsExpanded() },
                    onToggleFullscreen = {
                        viewModel.toggleFullscreen()
                        showHudInFullscreen = true
                    },
                    onDisconnect = {
                        viewModel.disconnect()
                        onNavigateBack()
                    },
                )

                AnimatedVisibility(visible = uiState.isStatsExpanded) {
                    StreamStatsCard(
                        metrics = uiState.metrics,
                        modifier = Modifier.widthIn(max = 360.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerTopBar(
    uiState: StreamViewerUiState,
    onBack: () -> Unit,
    onToggleStats: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Surface(
        color = Color(0xCC0F172A),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = uiState.deviceName.ifBlank { uiState.deviceId },
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusLabel(uiState.connectionState),
                    color = Color(0xFF94A3B8),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            QualityPill(
                metrics = uiState.metrics,
                expanded = uiState.isStatsExpanded,
                onClick = onToggleStats,
            )

            IconButton(onClick = onToggleFullscreen) {
                Icon(
                    imageVector = if (uiState.isFullscreen) {
                        Icons.Rounded.FullscreenExit
                    } else {
                        Icons.Rounded.Fullscreen
                    },
                    contentDescription = if (uiState.isFullscreen) "Exit Fullscreen" else "Fullscreen",
                    tint = Color.White,
                )
            }

            Button(
                onClick = onDisconnect,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFDC2626),
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = "Disconnect",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun QualityPill(
    metrics: StreamQualityMetrics,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val tierColor = when (metrics.tier) {
        QualityTier.GOOD -> Color(0xFF22C55E)
        QualityTier.FAIR -> Color(0xFFF59E0B)
        QualityTier.POOR -> Color(0xFFEF4444)
        QualityTier.UNKNOWN -> Color(0xFF94A3B8)
    }

    val summary = if (metrics.tier == QualityTier.UNKNOWN) {
        "Waiting"
    } else {
        "${metrics.tier.name} · ${metrics.fps}fps · ${metrics.rttMs}ms"
    }

    Surface(
        color = Color(0xFF1E293B),
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(tierColor),
            )
            Text(
                text = summary,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = "Toggle stream stats",
                tint = Color(0xFFCBD5E1),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun StreamStatsCard(
    metrics: StreamQualityMetrics,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = Color(0xD90F172A),
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 4.dp,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Stream Telemetry",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            StatRow(
                label = "Resolution",
                value = if (metrics.width > 0 && metrics.height > 0) {
                    "${metrics.width} × ${metrics.height}"
                } else {
                    "—"
                },
            )
            StatRow(label = "Frame Rate", value = "${metrics.fps} fps")
            StatRow(label = "Bitrate", value = "${metrics.bitrateKbps} kbps")
            StatRow(label = "RTT Latency", value = "${metrics.rttMs} ms")
            StatRow(
                label = "Packet Loss",
                value = String.format(Locale.US, "%.2f%%", metrics.packetLossPercent),
            )
            StatRow(
                label = "Jitter",
                value = String.format(Locale.US, "%.1f ms", metrics.jitterMs),
            )
            StatRow(label = "Health Tier", value = metrics.tier.name)
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            color = Color(0xFF94A3B8),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = value,
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun StatusOverlay(
    uiState: StreamViewerUiState,
    onRetry: () -> Unit,
    onDisconnectAndBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = uiState.connectionState
    val showLoading = state is ViewerConnectionState.WaitingForDevice ||
        state is ViewerConnectionState.Connecting ||
        (state is ViewerConnectionState.Streaming && !uiState.hasFirstFrame)

    when {
        showLoading -> {
            Surface(
                color = Color(0xCC0F172A),
                shape = RoundedCornerShape(20.dp),
                modifier = modifier.padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = Color(0xFF38BDF8))
                    Text(
                        text = when (state) {
                            is ViewerConnectionState.WaitingForDevice -> "Requesting screen from Ctrl..."
                            is ViewerConnectionState.Connecting -> "Connecting LAN WebRTC stream..."
                            else -> "Waiting for first video frame..."
                        },
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = uiState.deviceName.ifBlank { uiState.deviceId },
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = onDisconnectAndBack) {
                        Text("Cancel", color = Color.White)
                    }
                }
            }
        }
        state is ViewerConnectionState.Stopped || state is ViewerConnectionState.Error -> {
            val title = if (state is ViewerConnectionState.Error) {
                "Stream Error"
            } else {
                "Stream Stopped"
            }
            val detail = when (state) {
                is ViewerConnectionState.Error -> state.message
                is ViewerConnectionState.Stopped -> state.reason
                else -> ""
            }
            Surface(
                color = Color(0xE60F172A),
                shape = RoundedCornerShape(20.dp),
                modifier = modifier.padding(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (detail.isNotBlank()) {
                        Text(
                            text = detail,
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onDisconnectAndBack) {
                            Text("Back", color = Color.White)
                        }
                        Button(onClick = onRetry) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Reconnect")
                        }
                    }
                }
            }
        }
    }
}

private fun statusLabel(state: ViewerConnectionState): String = when (state) {
    is ViewerConnectionState.WaitingForDevice -> "Waiting for offer"
    is ViewerConnectionState.Connecting -> "Negotiating WebRTC"
    is ViewerConnectionState.Streaming -> "Live LAN Mirror"
    is ViewerConnectionState.Stopped -> "Stopped"
    is ViewerConnectionState.Error -> "Error"
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
